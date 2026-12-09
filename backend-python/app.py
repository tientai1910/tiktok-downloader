import asyncio
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse
import uuid
import zipfile
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional

import httpx
import yt_dlp
from fastapi import FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

# ==============================================================================
# CẤU HÌNH ĐƯỜNG DẪN & HẰNG SỐ
# ==============================================================================
BASE_DIR = Path(os.environ.get("APP_BASE_DIR", Path(__file__).resolve().parent.parent)).resolve()
BIN_DIR = BASE_DIR / "bin"
DOWNLOAD_DIR = BASE_DIR / "downloads"
ARCHIVE_FILE = DOWNLOAD_DIR / "archive.txt"
FRONTEND_DIST = BASE_DIR / "frontend" / "dist" / "frontend" / "browser"
STATIC_FALLBACK = BASE_DIR / "backend" / "src" / "main" / "resources" / "static"

DOWNLOAD_DIR.mkdir(parents=True, exist_ok=True)
BIN_DIR.mkdir(parents=True, exist_ok=True)

MAX_CONCURRENT_DOWNLOADS = int(os.environ.get("MAX_CONCURRENT_DOWNLOADS", "3"))
TIME_PATTERN = re.compile(r"time=(\d{2}):(\d{2}):(\d{2}(?:\.\d+)?)")


def get_exe(name: str) -> str:
    for candidate in (
        BIN_DIR / (f"{name}.exe" if os.name == "nt" else name),
        BIN_DIR / name,
        Path("/opt/homebrew/bin") / name,
        Path("/usr/local/bin") / name,
    ):
        if candidate.exists():
            return str(candidate)
    found = shutil.which(name)
    return found or name


FFMPEG_EXE = get_exe("ffmpeg")
FFPROBE_EXE = get_exe("ffprobe")

# ==============================================================================
# PYDANTIC MODELS (Khớp 100% với Frontend Angular)
# ==============================================================================
class BatchDownloadRequest(BaseModel):
    urls: List[str]
    forceH264: bool = True
    preferHd: bool = False
    skipExisting: bool = False
    cookiesText: Optional[str] = None
    subFolder: Optional[str] = None


class ChannelScanRequest(BaseModel):
    channelUrl: str
    maxVideos: int = 30
    cookiesText: Optional[str] = None


# ==============================================================================
# STATE & QUẢN LÝ HÀNG ĐỢI + SSE
# ==============================================================================
app = FastAPI(title="TikTok Bulk & Channel Downloader (Python FastAPI)")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

executor = ThreadPoolExecutor(max_workers=MAX_CONCURRENT_DOWNLOADS)
tasks: Dict[str, Dict[str, Any]] = {}
task_order: List[str] = []
cancel_flags: Dict[str, threading.Event] = {}
active_procs: Dict[str, Optional[subprocess.Popen]] = {}
state_lock = threading.Lock()

# Cache quét kênh 5 phút (key -> (timestamp, response_dict))
scan_cache: Dict[str, tuple[float, Dict[str, Any]]] = {}

# Rate limit TikWM (1.8s giữa các request metadata)
tikwm_lock = threading.Lock()
last_tikwm_call = 0.0

# Reusable HTTP/2 client (nhanh hơn tạo connection mới mỗi video)
http_client = httpx.Client(
    http2=True,
    follow_redirects=True,
    timeout=httpx.Timeout(connect=20.0, read=120.0, write=30.0, pool=20.0),
    headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"},
)

# SSE subscribers (asyncio.Queue cho mỗi trình duyệt đang mở)
main_loop: Optional[asyncio.AbstractEventLoop] = None
sse_clients: List[asyncio.Queue] = []


@app.on_event("startup")
async def on_startup():
    global main_loop
    main_loop = asyncio.get_running_loop()


@app.on_event("shutdown")
def on_shutdown():
    http_client.close()
    executor.shutdown(wait=False, cancel_futures=True)


def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def broadcast_event(event_name: str, payload: Any):
    if main_loop is None:
        return
    msg = f"event: {event_name}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n"
    for q in list(sse_clients):
        main_loop.call_soon_threadsafe(q.put_nowait, msg)


def broadcast_task(task: Dict[str, Any]):
    task["updatedAt"] = now_iso()
    broadcast_event("task", task)


def get_all_tasks() -> List[Dict[str, Any]]:
    with state_lock:
        return [tasks[tid] for tid in task_order if tid in tasks]


# ==============================================================================
# HELPER FUNCTIONS (ARCHIVE, CODEC, FFMPEG)
# ==============================================================================
def load_archived_ids() -> set[str]:
    ids: set[str] = set()
    if not ARCHIVE_FILE.exists():
        return ids
    try:
        for line in ARCHIVE_FILE.read_text(encoding="utf-8").splitlines():
            parts = line.strip().split()
            if len(parts) >= 2:
                ids.add(parts[1])
    except Exception:
        pass
    return ids


def append_archive_if_missing(video_id: str):
    if not video_id:
        return
    with state_lock:
        if video_id not in load_archived_ids():
            with ARCHIVE_FILE.open("a", encoding="utf-8") as f:
                f.write(f"tiktok {video_id}\n")


def sanitize_name(name: str) -> str:
    return re.sub(r"[^a-zA-Z0-9._@-]", "_", (name or "").strip())


def extract_video_id(url: str) -> Optional[str]:
    m = re.search(r"/video/(\d+)", url or "")
    return m.group(1) if m else None


def normalize_channel_url(raw: str) -> str:
    s = (raw or "").strip()
    if s.startswith(("http://", "https://")):
        return s
    return f"https://www.tiktok.com/{s}" if s.startswith("@") else f"https://www.tiktok.com/@{s}"


def extract_handle(url: str) -> str:
    m = re.search(r"(@[^/?#]+)", url or "")
    return m.group(1) if m else "channel"


def write_temp_cookie(cookies_text: Optional[str]) -> Optional[Path]:
    if not cookies_text or not cookies_text.strip():
        return None
    fd, path = tempfile.mkstemp(prefix="tt_cookies_", suffix=".txt")
    os.close(fd)
    p = Path(path)
    p.write_text(cookies_text, encoding="utf-8")
    return p


def probe_video_codec(file_path: Path) -> Optional[str]:
    try:
        out = subprocess.check_output(
            [
                FFPROBE_EXE, "-v", "error",
                "-select_streams", "v:0",
                "-show_entries", "stream=codec_name",
                "-of", "default=noprint_wrappers=1:nokey=1",
                str(file_path),
            ],
            stderr=subprocess.STDOUT,
            timeout=15,
            text=True,
        ).strip()
        return out.splitlines()[0].strip() if out else None
    except Exception:
        return None


def probe_duration(file_path: Path) -> float:
    try:
        out = subprocess.check_output(
            [
                FFPROBE_EXE, "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                str(file_path),
            ],
            stderr=subprocess.STDOUT,
            timeout=15,
            text=True,
        ).strip()
        return float(out) if out else 0.0
    except Exception:
        return 0.0


def transcode_to_h264(file_path: Path, task: Dict[str, Any], cancel_ev: threading.Event) -> Path:
    total_dur = probe_duration(file_path)
    tmp_out = file_path.with_name(file_path.name + ".h264.mp4")

    # Ưu tiên GPU phần cứng (macOS: VideoToolbox, Windows: AMD AMF) -> fallback CPU ultrafast
    encoder_cmds = []
    if sys.platform == "darwin":
        encoder_cmds.append((
            "Mac GPU",
            [
                FFMPEG_EXE, "-y", "-i", str(file_path),
                "-c:v", "h264_videotoolbox", "-q:v", "65",
                "-pix_fmt", "yuv420p", "-c:a", "copy",
                "-movflags", "+faststart", str(tmp_out),
            ],
        ))
    elif os.name == "nt":
        encoder_cmds.append((
            "GPU",
            [
                FFMPEG_EXE, "-y", "-i", str(file_path),
                "-c:v", "h264_amf", "-quality", "speed",
                "-rc", "cqp", "-qp_i", "24", "-qp_p", "24",
                "-pix_fmt", "yuv420p", "-c:a", "copy",
                "-movflags", "+faststart", str(tmp_out),
            ],
        ))

    encoder_cmds.append((
        "CPU",
        [
            FFMPEG_EXE, "-y", "-i", str(file_path),
            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "23",
            "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k",
            "-movflags", "+faststart", str(tmp_out),
        ],
    ))

    last_code = -1
    for label, cmd in encoder_cmds:
        proc = subprocess.Popen(
            cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, encoding="utf-8", errors="replace",
        )
        active_procs[task["id"]] = proc
        assert proc.stdout is not None
        for line in proc.stdout:
            if cancel_ev.is_set():
                proc.kill()
                break
            if total_dur > 0:
                m = TIME_PATTERN.search(line)
                if m:
                    sec = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3))
                    pct = min(99.0, (sec / total_dur) * 100.0)
                    task["progress"] = round(pct, 1)
                    task["statusDetail"] = f"Đang convert H.264 [{label}] ({pct:.0f}%)"
                    broadcast_task(task)
        last_code = proc.wait()
        active_procs[task["id"]] = None

        if cancel_ev.is_set():
            tmp_out.unlink(missing_ok=True)
            return file_path
        if last_code == 0 and tmp_out.exists() and tmp_out.stat().st_size > 10_000:
            shutil.move(str(tmp_out), str(file_path))
            return file_path
        tmp_out.unlink(missing_ok=True)

    raise RuntimeError(f"FFmpeg convert sang H.264 thất bại (exit code {last_code})")


# ==============================================================================
# ENGINE TẢI 2 TẦNG: TIKWM (CHÍNH) + YT-DLP PYTHON LIB (DỰ PHÒNG)
# ==============================================================================
def download_via_tikwm(
    task: Dict[str, Any],
    target_dir: Path,
    prefer_hd: bool,
    skip_existing: bool,
    cancel_ev: threading.Event,
) -> Optional[Path]:
    global last_tikwm_call
    data = None
    last_err: Optional[Exception] = None

    for attempt in range(1, 5):
        if cancel_ev.is_set():
            task["status"] = "CANCELLED"
            task["statusDetail"] = "Đã hủy"
            broadcast_task(task)
            return None
        try:
            with tikwm_lock:
                wait_s = 1.8 - (time.monotonic() - last_tikwm_call)
                if wait_s > 0:
                    time.sleep(wait_s)
                api_url = (
                    "https://www.tikwm.com/api/?url="
                    + urllib.parse.quote(task["url"].strip(), safe="")
                    + ("&hd=1" if prefer_hd else "")
                )
                resp = http_client.get(api_url, timeout=25.0)
                last_tikwm_call = time.monotonic()

            resp.raise_for_status()
            root = resp.json()
            if root.get("code") != 0 or not root.get("data"):
                msg = str(root.get("msg") or "Không lấy được dữ liệu")
                if "limit" in msg.lower() and attempt < 4:
                    task["statusDetail"] = f"Đang chờ giãn cách tải ({attempt}/4)..."
                    broadcast_task(task)
                    time.sleep(2.2 * attempt)
                    continue
                raise RuntimeError(f"TikWM: {msg}")
            data = root["data"]
            break
        except Exception as e:
            last_err = e
            if attempt < 4 and not cancel_ev.is_set():
                task["statusDetail"] = f"Kết nối lại lần {attempt + 1}/4..."
                broadcast_task(task)
                time.sleep(1.8 * attempt)

    if data is None:
        raise last_err or RuntimeError("Không lấy được dữ liệu từ TikWM")

    vid_id = str(data.get("id") or "")
    title = str(data.get("title") or "").strip()
    author = data.get("author") or {}
    uploader = str(author.get("unique_id") or author.get("nickname") or "tiktok")

    if vid_id:
        task["videoId"] = vid_id
    task["uploader"] = uploader
    if title:
        task["title"] = title
    broadcast_task(task)

    if skip_existing and vid_id and vid_id in load_archived_ids():
        task["status"] = "SKIPPED"
        task["progress"] = 100.0
        task["statusDetail"] = "Đã tải trước đó (bỏ qua)"
        broadcast_task(task)
        return None

    if data.get("images"):
        raise RuntimeError("Bài đăng này là dạng slideshow ảnh (không phải video MP4).")

    hd_play = data.get("hdplay")
    std_play = data.get("play")
    candidates: List[str] = []
    if prefer_hd:
        if hd_play:
            candidates.append(hd_play)
        if std_play and std_play != hd_play:
            candidates.append(std_play)
    else:
        if std_play:
            candidates.append(std_play)
        if hd_play and hd_play != std_play:
            candidates.append(hd_play)

    if not candidates:
        raise RuntimeError("Không tìm thấy link video MP4 từ TikWM.")

    safe_uploader = sanitize_name(uploader)[:40] or "tiktok"
    safe_id = vid_id or task["id"]
    out_file = target_dir / f"{safe_uploader}_{safe_id}.mp4"

    last_dl_err: Optional[Exception] = None
    for attempt in range(3):
        url_dl = candidates[min(attempt, len(candidates) - 1)]
        try:
            task["statusDetail"] = "Đang tải video..." if attempt == 0 else f"Thử tải lại ({attempt + 1}/3)..."
            broadcast_task(task)

            with http_client.stream("GET", url_dl, timeout=180.0) as r:
                r.raise_for_status()
                total = int(r.headers.get("Content-Length", "0") or 0)
                downloaded = 0
                last_emit = 0.0
                with out_file.open("wb") as f:
                    for chunk in r.iter_bytes(chunk_size=32768):
                        if cancel_ev.is_set():
                            f.close()
                            out_file.unlink(missing_ok=True)
                            task["status"] = "CANCELLED"
                            task["statusDetail"] = "Đã hủy"
                            broadcast_task(task)
                            return None
                        f.write(chunk)
                        downloaded += len(chunk)
                        now = time.monotonic()
                        if total > 0 and (now - last_emit > 0.2):
                            pct = min(99.0, downloaded * 100.0 / total)
                            task["progress"] = round(pct, 1)
                            task["statusDetail"] = f"Đang tải {pct:.1f}%"
                            broadcast_task(task)
                            last_emit = now

            if out_file.stat().st_size < 10_000:
                out_file.unlink(missing_ok=True)
                raise RuntimeError("File tải về quá nhỏ hoặc không hợp lệ.")
            return out_file
        except Exception as e:
            last_dl_err = e
            out_file.unlink(missing_ok=True)
            if cancel_ev.is_set():
                return None
            if attempt < 2:
                time.sleep(1.5)

    raise last_dl_err or RuntimeError("Tải file MP4 thất bại")


def download_via_ytdlp_lib(
    task: Dict[str, Any],
    target_dir: Path,
    skip_existing: bool,
    cookies_text: Optional[str],
    cancel_ev: threading.Event,
) -> Optional[Path]:
    """Gọi trực tiếp thư viện yt_dlp trong cùng process Python (không cần spawn yt-dlp.exe!)."""
    cookie_file = write_temp_cookie(cookies_text)
    final_path: Dict[str, Optional[str]] = {"path": None}

    def progress_hook(d: Dict[str, Any]):
        if cancel_ev.is_set():
            raise yt_dlp.utils.DownloadCancelled("User cancelled")
        if d.get("status") == "downloading":
            total = d.get("total_bytes") or d.get("total_bytes_estimate") or 0
            done = d.get("downloaded_bytes") or 0
            if total > 0:
                pct = min(99.0, done * 100.0 / total)
                task["progress"] = round(pct, 1)
                task["statusDetail"] = f"Đang tải {pct:.1f}%"
                broadcast_task(task)
        elif d.get("status") == "finished":
            final_path["path"] = d.get("filename")

    try:
        ydl_opts: Dict[str, Any] = {
            "outtmpl": str(target_dir / "%(uploader,creator)s_%(id)s.%(ext)s"),
            "format": "b[ext=mp4]/bv*[vcodec^=avc1]+ba[ext=m4a]/bv*+ba/b",
            "format_sort": ["vcodec:h264", "ext:mp4"],
            "merge_output_format": "mp4",
            "ffmpeg_location": str(BIN_DIR),
            "noplaylist": True,
            "quiet": True,
            "no_warnings": True,
            "restrictfilenames": True,
            "retries": 5,
            "extractor_retries": 5,
            "fragment_retries": 5,
            "source_address": "0.0.0.0",  # Force IPv4
            "progress_hooks": [progress_hook],
        }
        if skip_existing:
            ydl_opts["download_archive"] = str(ARCHIVE_FILE)
        if cookie_file:
            ydl_opts["cookiefile"] = str(cookie_file)

        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info = ydl.extract_info(task["url"].strip(), download=True)
            if not info:
                return None
            task["videoId"] = str(info.get("id") or "")
            task["uploader"] = str(info.get("uploader") or info.get("creator") or "")
            task["title"] = str(info.get("title") or "")
            broadcast_task(task)

            prepared = ydl.prepare_filename(info)
            p = Path(final_path["path"] or prepared)
            if not p.exists():
                mp4_p = p.with_suffix(".mp4")
                if mp4_p.exists():
                    p = mp4_p
            return p if p.exists() else None
    finally:
        if cookie_file:
            cookie_file.unlink(missing_ok=True)


def run_download_task(
    task: Dict[str, Any],
    force_h264: bool,
    prefer_hd: bool,
    skip_existing: bool,
    cookies_text: Optional[str],
    sub_folder: Optional[str],
    cancel_ev: threading.Event,
):
    try:
        if cancel_ev.is_set():
            task["status"] = "CANCELLED"
            task["statusDetail"] = "Đã hủy"
            broadcast_task(task)
            return

        task["status"] = "DOWNLOADING"
        task["progress"] = 0.0
        task["statusDetail"] = "Đang lấy thông tin video..."
        broadcast_task(task)

        target_dir = DOWNLOAD_DIR
        if sub_folder and sub_folder.strip():
            safe_sub = sanitize_name(sub_folder)
            if safe_sub:
                target_dir = DOWNLOAD_DIR / safe_sub
        target_dir.mkdir(parents=True, exist_ok=True)

        pre_id = extract_video_id(task["url"])
        if skip_existing and pre_id and pre_id in load_archived_ids():
            task["videoId"] = pre_id
            task["status"] = "SKIPPED"
            task["progress"] = 100.0
            task["statusDetail"] = "Đã tải trước đó (bỏ qua)"
            broadcast_task(task)
            return

        downloaded: Optional[Path] = None
        primary_err: Optional[str] = None

        try:
            downloaded = download_via_tikwm(task, target_dir, prefer_hd, skip_existing, cancel_ev)
            if task["status"] in ("SKIPPED", "CANCELLED"):
                return
        except Exception as e:
            primary_err = str(e)

        if downloaded is None and not cancel_ev.is_set():
            task["statusDetail"] = "Đang chuyển sang dự phòng yt-dlp..."
            task["progress"] = 0.0
            broadcast_task(task)
            downloaded = download_via_ytdlp_lib(task, target_dir, skip_existing, cookies_text, cancel_ev)
            if task["status"] in ("SKIPPED", "CANCELLED"):
                return

        if cancel_ev.is_set():
            task["status"] = "CANCELLED"
            task["statusDetail"] = "Đã hủy"
            broadcast_task(task)
            return

        if not downloaded or not downloaded.exists():
            task["status"] = "FAILED"
            task["errorMessage"] = primary_err or "Không thể tải video."
            task["statusDetail"] = "Lỗi tải video"
            broadcast_task(task)
            return

        codec = probe_video_codec(downloaded)
        task["codecBefore"] = codec or "unknown"
        task["codecAfter"] = task["codecBefore"]

        if not codec:
            task["status"] = "FAILED"
            task["errorMessage"] = "File tải về không có luồng hình ảnh (chỉ có âm thanh hoặc slideshow ảnh)."
            task["statusDetail"] = "Không có hình ảnh"
            broadcast_task(task)
            return

        if force_h264 and codec.lower() != "h264":
            task["status"] = "CONVERTING"
            task["progress"] = 0.0
            task["statusDetail"] = f"Đang chuyển đổi {codec.upper()} → H.264..."
            broadcast_task(task)
            downloaded = transcode_to_h264(downloaded, task, cancel_ev)
            if cancel_ev.is_set():
                task["status"] = "CANCELLED"
                task["statusDetail"] = "Đã hủy khi convert"
                broadcast_task(task)
                return
            task["convertedToH264"] = True
            task["codecAfter"] = "h264"

        if task.get("videoId"):
            append_archive_if_missing(task["videoId"])

        task["fileName"] = downloaded.name
        task["relativePath"] = downloaded.relative_to(DOWNLOAD_DIR).as_posix()
        task["fileSize"] = downloaded.stat().st_size
        task["progress"] = 100.0
        task["status"] = "COMPLETED"
        task["statusDetail"] = (
            f"Hoàn tất (đã convert {task['codecBefore'].upper()} → H.264)"
            if task["convertedToH264"]
            else f"Hoàn tất ({task['codecAfter'].upper()})"
        )
        broadcast_task(task)
    except Exception as e:
        task["status"] = "FAILED"
        task["errorMessage"] = str(e)
        task["statusDetail"] = "Lỗi xử lý"
        broadcast_task(task)


# ==============================================================================
# REST API & SSE ENDPOINTS (Tương thích 100% với Frontend Angular)
# ==============================================================================
@app.get("/api/status")
def api_status():
    all_t = get_all_tasks()
    active = sum(1 for t in all_t if t["status"] in ("QUEUED", "DOWNLOADING", "CONVERTING"))
    return {
        "ytDlpVersion": f"py-{yt_dlp.version.__version__}",
        "ytDlpAvailable": True,
        "ffmpegAvailable": Path(FFMPEG_EXE).exists() or shutil.which("ffmpeg") is not None,
        "ffprobeAvailable": Path(FFPROBE_EXE).exists() or shutil.which("ffprobe") is not None,
        "downloadDir": str(DOWNLOAD_DIR),
        "activeTasks": active,
        "totalTasks": len(all_t),
    }


@app.post("/api/tools/update-ytdlp")
def api_update_ytdlp():
    try:
        out = subprocess.check_output(
            [sys.executable, "-m", "pip", "install", "-U", "yt-dlp"],
            stderr=subprocess.STDOUT, text=True, timeout=120,
        )
        return {"message": out.strip().splitlines()[-1] if out.strip() else "Đã cập nhật yt-dlp"}
    except Exception as e:
        return JSONResponse(status_code=500, content={"error": str(e)})


@app.post("/api/channel/scan")
def api_scan_channel(req: ChannelScanRequest):
    if not req.channelUrl or not req.channelUrl.strip():
        raise HTTPException(status_code=400, detail="Vui lòng nhập link kênh hoặc @username")

    normalized = normalize_channel_url(req.channelUrl)
    cache_key = f"{normalized.lower()}|{req.maxVideos}"
    cached = scan_cache.get(cache_key)
    if cached and (time.monotonic() - cached[0]) < 300.0:
        archived = load_archived_ids()
        for v in cached[1]["videos"]:
            v["alreadyDownloaded"] = bool(v.get("id") and v["id"] in archived)
        return cached[1]

    cookie_file = write_temp_cookie(req.cookiesText)
    archived = load_archived_ids()
    try:
        ydl_opts: Dict[str, Any] = {
            "extract_flat": True,
            "quiet": True,
            "no_warnings": True,
            "ignoreerrors": True,
            "retries": 5,
            "extractor_retries": 5,
            "source_address": "0.0.0.0",
        }
        if req.maxVideos > 0:
            ydl_opts["playlistend"] = req.maxVideos
        if cookie_file:
            ydl_opts["cookiefile"] = str(cookie_file)

        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info = ydl.extract_info(normalized, download=False)

        entries = (info or {}).get("entries") or []
        videos = []
        detected_uploader = None

        for entry in entries:
            if not entry:
                continue
            vid_id = str(entry.get("id") or "")
            uploader = entry.get("uploader") or entry.get("channel") or extract_handle(normalized).lstrip("@")
            if not detected_uploader and uploader:
                detected_uploader = uploader
            url = entry.get("webpage_url") or entry.get("url")
            if url and not str(url).startswith("http") and vid_id:
                url = f"https://www.tiktok.com/@{uploader}/video/{vid_id}"
            if not url:
                continue
            videos.append({
                "id": vid_id,
                "url": url,
                "title": entry.get("title") or entry.get("description") or f"Video {vid_id}",
                "uploader": uploader,
                "duration": entry.get("duration"),
                "viewCount": entry.get("view_count"),
                "thumbnail": entry.get("thumbnail"),
                "alreadyDownloaded": vid_id in archived,
            })

        if not videos:
            return JSONResponse(status_code=400, content={"error": "Không tìm thấy video nào (kiểm tra tên kênh hoặc thêm Cookie)."})

        resp = {
            "channelUrl": normalized,
            "uploader": detected_uploader or extract_handle(normalized),
            "totalFound": len(videos),
            "videos": videos,
        }
        scan_cache[cache_key] = (time.monotonic(), resp)
        return resp
    except Exception as e:
        return JSONResponse(status_code=400, content={"error": str(e)})
    finally:
        if cookie_file:
            cookie_file.unlink(missing_ok=True)


@app.post("/api/downloads/batch")
def api_submit_batch(req: BatchDownloadRequest):
    unique_urls = list(dict.fromkeys(
        u.strip() for u in (req.urls or []) if u and u.strip().startswith(("http://", "https://"))
    ))
    if not unique_urls:
        return JSONResponse(status_code=400, content={"error": "Danh sách link trống"})

    batch_id = uuid.uuid4().hex[:8]
    created = []
    for url in unique_urls:
        tid = uuid.uuid4().hex[:12]
        task = {
            "id": tid,
            "batchId": batch_id,
            "url": url,
            "videoId": None,
            "title": None,
            "uploader": None,
            "status": "QUEUED",
            "progress": 0.0,
            "statusDetail": "Đang chờ trong hàng đợi...",
            "codecBefore": None,
            "codecAfter": None,
            "convertedToH264": False,
            "fileName": None,
            "relativePath": None,
            "fileSize": 0,
            "errorMessage": None,
            "createdAt": now_iso(),
            "updatedAt": now_iso(),
        }
        cancel_ev = threading.Event()
        with state_lock:
            tasks[tid] = task
            task_order.insert(0, tid)
            cancel_flags[tid] = cancel_ev
        created.append(task)
        broadcast_task(task)
        executor.submit(
            run_download_task,
            task, req.forceH264, req.preferHd, req.skipExisting,
            req.cookiesText, req.subFolder, cancel_ev,
        )

    return {"batchId": batch_id, "count": len(created), "tasks": created}


@app.get("/api/downloads")
def api_list_downloads():
    return get_all_tasks()


@app.get("/api/downloads/stream")
async def api_stream_downloads(request: Request):
    q: asyncio.Queue = asyncio.Queue()
    sse_clients.append(q)

    async def event_gen():
        try:
            yield f"event: init\ndata: {json.dumps(get_all_tasks(), ensure_ascii=False)}\n\n"
            while True:
                if await request.is_disconnected():
                    break
                try:
                    msg = await asyncio.wait_for(q.get(), timeout=20.0)
                    yield msg
                except asyncio.TimeoutError:
                    yield ": keepalive\n\n"
        finally:
            if q in sse_clients:
                sse_clients.remove(q)

    return StreamingResponse(event_gen(), media_type="text/event-stream")


@app.delete("/api/downloads/clear")
def api_clear_finished():
    with state_lock:
        for tid in list(task_order):
            t = tasks.get(tid)
            if t and t["status"] in ("COMPLETED", "FAILED", "SKIPPED", "CANCELLED"):
                tasks.pop(tid, None)
                task_order.remove(tid)
                cancel_flags.pop(tid, None)
                active_procs.pop(tid, None)
    broadcast_event("init", get_all_tasks())
    return {"cleared": True}


@app.delete("/api/downloads/{task_id}")
def api_cancel_or_remove(task_id: str):
    with state_lock:
        t = tasks.get(task_id)
        if not t:
            raise HTTPException(status_code=404, detail="Not found")
        ev = cancel_flags.get(task_id)
        if ev:
            ev.set()
        proc = active_procs.get(task_id)
        if proc and proc.poll() is None:
            proc.kill()
        if t["status"] in ("QUEUED", "DOWNLOADING", "CONVERTING"):
            t["status"] = "CANCELLED"
            t["statusDetail"] = "Đã hủy"
            broadcast_task(t)
        else:
            tasks.pop(task_id, None)
            if task_id in task_order:
                task_order.remove(task_id)
            cancel_flags.pop(task_id, None)
            active_procs.pop(task_id, None)
            broadcast_event("init", get_all_tasks())
    return {"removed": True}


def resolve_task_file(task_id: str) -> Path:
    t = tasks.get(task_id)
    if not t or not t.get("relativePath"):
        raise HTTPException(status_code=404, detail="File not found")
    p = (DOWNLOAD_DIR / t["relativePath"]).resolve()
    if not str(p).startswith(str(DOWNLOAD_DIR)) or not p.exists():
        raise HTTPException(status_code=404, detail="File not found")
    return p


@app.get("/api/files/all/zip")
def api_download_all_zip():
    completed_ids = [t["id"] for t in get_all_tasks() if t["status"] == "COMPLETED"]
    buf = io.BytesIO()
    used = set()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        for tid in completed_ids:
            try:
                p = resolve_task_file(tid)
            except HTTPException:
                continue
            name = p.name
            i = 1
            while name in used:
                name = f"{i}_{p.name}"
                i += 1
            used.add(name)
            zf.write(p, arcname=name)
    buf.seek(0)
    return StreamingResponse(
        buf,
        media_type="application/zip",
        headers={"Content-Disposition": 'attachment; filename="tiktok_all_videos.zip"'},
    )


@app.get("/api/files/{task_id}")
def api_download_file(task_id: str):
    p = resolve_task_file(task_id)
    return FileResponse(p, media_type="video/mp4", filename=p.name)


@app.get("/api/files/{task_id}/preview")
def api_preview_file(task_id: str):
    p = resolve_task_file(task_id)
    return FileResponse(p, media_type="video/mp4")


# Phục vụ giao diện Angular đã build sẵn
static_dir = FRONTEND_DIST if FRONTEND_DIST.exists() else STATIC_FALLBACK
if static_dir.exists():
    app.mount("/", StaticFiles(directory=str(static_dir), html=True), name="static")

if __name__ == "__main__":
    import uvicorn

    port = int(os.environ.get("PORT", "8088"))
    print(f"=== TikTok Downloader (Python FastAPI) running at http://localhost:{port} ===")
    print(f"=== Downloads folder: {DOWNLOAD_DIR} ===")
    uvicorn.run(app, host="0.0.0.0", port=port)
