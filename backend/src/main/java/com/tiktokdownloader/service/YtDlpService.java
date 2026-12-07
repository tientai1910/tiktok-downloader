package com.tiktokdownloader.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tiktokdownloader.config.AppProperties;
import com.tiktokdownloader.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class YtDlpService {

    private static final Logger log = LoggerFactory.getLogger(YtDlpService.class);
    private static final Pattern PROGRESS_PATTERN = Pattern.compile("\\[download\\]\\s+(\\d+(?:\\.\\d+)?)%");
    private static final Pattern TIME_PATTERN = Pattern.compile("time=(\\d{2}):(\\d{2}):(\\d{2}(?:\\.\\d+)?)");

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Object tikWmRateLock = new Object();
    private long lastTikWmCallMs = 0L;
    private final Map<String, CachedScan> scanCache = new java.util.concurrent.ConcurrentHashMap<>();

    private record CachedScan(ChannelScanResponse response, long cachedAtMs) {}

    public YtDlpService(AppProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    public ToolStatusResponse getToolStatus(int activeTasks, int totalTasks) {
        ToolStatusResponse resp = new ToolStatusResponse();
        resp.setDownloadDir(props.getDownloadPath().toString());
        resp.setActiveTasks(activeTasks);
        resp.setTotalTasks(totalTasks);

        String ytVer = runQuickVersion(props.getYtDlpExecutable().toString(), "--version");
        resp.setYtDlpAvailable(ytVer != null && !ytVer.isBlank());
        resp.setYtDlpVersion(ytVer != null ? ytVer.trim() : "Không tìm thấy");

        String ffVer = runQuickVersion(props.getFfmpegExecutable().toString(), "-version");
        resp.setFfmpegAvailable(ffVer != null && !ffVer.isBlank());

        String fpVer = runQuickVersion(props.getFfprobeExecutable().toString(), "-version");
        resp.setFfprobeAvailable(fpVer != null && !fpVer.isBlank());

        return resp;
    }

    public String updateYtDlp() throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(props.getYtDlpExecutable().toString(), "-U");
        pb.redirectErrorStream(true);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");
        Process proc = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
        }
        proc.waitFor(120, TimeUnit.SECONDS);
        return sb.toString().trim();
    }

    public ChannelScanResponse scanChannel(ChannelScanRequest req) throws IOException, InterruptedException {
        String normalizedUrl = normalizeChannelUrl(req.getChannelUrl());
        String cacheKey = normalizedUrl.toLowerCase() + "|" + req.getMaxVideos();
        CachedScan cached = scanCache.get(cacheKey);
        if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs()) < 300_000L) {
            Set<String> latestArchived = loadArchivedVideoIds();
            cached.response().getVideos().forEach(v -> v.setAlreadyDownloaded(v.getId() != null && latestArchived.contains(v.getId())));
            return cached.response();
        }
        Path cookieFile = writeTempCookieFile(req.getCookiesText());
        Set<String> archivedIds = loadArchivedVideoIds();

        try {
            List<String> cmd = new ArrayList<>();
            cmd.add(props.getYtDlpExecutable().toString());
            cmd.add("--force-ipv4");
            cmd.add("--impersonate");
            cmd.add("Chrome-136");
            cmd.add("--retries");
            cmd.add("5");
            cmd.add("--extractor-retries");
            cmd.add("5");
            cmd.add("--flat-playlist");
            cmd.add("--dump-json");
            cmd.add("--no-warnings");
            cmd.add("--ignore-errors");
            if (req.getMaxVideos() > 0) {
                cmd.add("--playlist-end");
                cmd.add(String.valueOf(req.getMaxVideos()));
            }
            if (cookieFile != null) {
                cmd.add("--cookies");
                cmd.add(cookieFile.toString());
            }
            cmd.add(normalizedUrl);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(false);
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            pb.environment().put("PYTHONUTF8", "1");
            Process proc = pb.start();

            List<ChannelVideoItem> items = new ArrayList<>();
            String detectedUploader = null;

            StringBuilder stderrBuf = new StringBuilder();
            Thread errThread = new Thread(() -> {
                try (BufferedReader er = new BufferedReader(new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                    String l;
                    while ((l = er.readLine()) != null) {
                        stderrBuf.append(l).append("\n");
                    }
                } catch (IOException ignored) {}
            });
            errThread.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!line.startsWith("{")) continue;
                    try {
                        JsonNode node = objectMapper.readTree(line);
                        ChannelVideoItem item = new ChannelVideoItem();
                        String id = textOrNull(node, "id");
                        String url = textOrNull(node, "webpage_url");
                        if (url == null || url.isBlank()) {
                            url = textOrNull(node, "url");
                        }
                        if (url != null && !url.startsWith("http") && id != null) {
                            String uploader = textOrNull(node, "uploader");
                            if (uploader != null && !uploader.isBlank()) {
                                url = "https://www.tiktok.com/@" + uploader + "/video/" + id;
                            }
                        }
                        String title = textOrNull(node, "title");
                        if (title == null || title.isBlank()) {
                            title = textOrNull(node, "description");
                        }
                        String uploader = textOrNull(node, "uploader");
                        if (uploader == null || uploader.isBlank()) {
                            uploader = textOrNull(node, "channel");
                        }
                        if (detectedUploader == null && uploader != null && !uploader.isBlank()) {
                            detectedUploader = uploader;
                        }

                        item.setId(id);
                        item.setUrl(url);
                        item.setTitle(title != null ? title : ("Video " + id));
                        item.setUploader(uploader);
                        if (node.has("duration") && node.get("duration").isNumber()) {
                            item.setDuration(node.get("duration").asDouble());
                        }
                        if (node.has("view_count") && node.get("view_count").isNumber()) {
                            item.setViewCount(node.get("view_count").asLong());
                        }
                        String thumb = textOrNull(node, "thumbnail");
                        if (thumb == null && node.has("thumbnails") && node.get("thumbnails").isArray() && !node.get("thumbnails").isEmpty()) {
                            thumb = textOrNull(node.get("thumbnails").get(0), "url");
                        }
                        item.setThumbnail(thumb);
                        item.setAlreadyDownloaded(id != null && archivedIds.contains(id));

                        if (item.getUrl() != null && !item.getUrl().isBlank()) {
                            items.add(item);
                        }
                    } catch (Exception ex) {
                        log.debug("Skip unparseable JSON line: {}", ex.getMessage());
                    }
                }
            }

            int timeoutSec = req.getMaxVideos() <= 0 ? 300 : 180;
            boolean finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS);
            errThread.join(2000);
            if (!finished) {
                proc.destroyForcibly();
                throw new IOException("Quá thời gian quét kênh (timeout " + timeoutSec + "s). Thử giảm số lượng video hoặc thêm Cookie.");
            }
            if (items.isEmpty() && proc.exitValue() != 0) {
                String err = stderrBuf.toString().trim();
                throw new IOException("Không quét được kênh: " + (err.isBlank() ? "TikTok không trả về video nào (có thể cần Cookie hoặc sai tên kênh)." : err));
            }

            ChannelScanResponse resp = new ChannelScanResponse();
            resp.setChannelUrl(normalizedUrl);
            resp.setUploader(detectedUploader != null ? detectedUploader : extractHandle(normalizedUrl));
            resp.setTotalFound(items.size());
            resp.setVideos(items);
            if (!items.isEmpty()) {
                scanCache.put(cacheKey, new CachedScan(resp, System.currentTimeMillis()));
            }
            return resp;
        } finally {
            deleteQuietly(cookieFile);
        }
    }

    public void downloadVideo(
            DownloadTask task,
            boolean forceH264,
            boolean preferHd,
            boolean skipExisting,
            String cookiesText,
            String subFolder,
            AtomicBoolean cancelled,
            AtomicReference<Process> activeProcessRef,
            Consumer<DownloadTask> onUpdate
    ) {
        try {
            if (cancelled.get()) {
                task.setStatus(TaskStatus.CANCELLED);
                task.setStatusDetail("Đã hủy");
                onUpdate.accept(task);
                return;
            }

            task.setStatus(TaskStatus.DOWNLOADING);
            task.setProgress(0);
            task.setStatusDetail("Đang lấy thông tin video...");
            onUpdate.accept(task);

            Path targetDir = props.getDownloadPath();
            if (subFolder != null && !subFolder.isBlank()) {
                String safeSub = sanitizeFolderName(subFolder);
                if (!safeSub.isBlank()) {
                    targetDir = targetDir.resolve(safeSub);
                }
            }
            Files.createDirectories(targetDir);

            // Check archive before downloading if skipExisting is enabled
            String preExtractedId = extractVideoIdFromUrl(task.getUrl());
            if (skipExisting && preExtractedId != null && loadArchivedVideoIds().contains(preExtractedId)) {
                task.setVideoId(preExtractedId);
                task.setStatus(TaskStatus.SKIPPED);
                task.setProgress(100);
                task.setStatusDetail("Đã tải trước đó (bỏ qua)");
                onUpdate.accept(task);
                return;
            }

            Path downloadedFile = null;
            String primaryErr = null;

            // ENGINE 1 (Primary): TikWM API — works reliably for TikTok Shop / shopping-cart videos
            // where web HTML only exposes audio-only, keeps clean UTF-8 Vietnamese titles, and avoids curl:35 resets!
            try {
                downloadedFile = downloadViaTikWm(task, targetDir, preferHd, skipExisting, cancelled, onUpdate);
                if (task.getStatus() == TaskStatus.SKIPPED || task.getStatus() == TaskStatus.CANCELLED) {
                    return;
                }
            } catch (Exception e) {
                primaryErr = e.getMessage();
                log.warn("TikWM failed for {}, falling back to yt-dlp: {}", task.getUrl(), primaryErr);
            }

            // ENGINE 2 (Fallback): yt-dlp with --force-ipv4 + Chrome-136 impersonation
            if (downloadedFile == null && !cancelled.get()) {
                task.setStatusDetail("Đang chuyển sang dự phòng yt-dlp...");
                task.setProgress(0);
                onUpdate.accept(task);
                downloadedFile = downloadViaYtDlp(task, targetDir, skipExisting, cookiesText, cancelled, activeProcessRef, onUpdate);
                if (task.getStatus() == TaskStatus.SKIPPED || task.getStatus() == TaskStatus.CANCELLED) {
                    return;
                }
            }

            if (cancelled.get()) {
                task.setStatus(TaskStatus.CANCELLED);
                task.setStatusDetail("Đã hủy");
                onUpdate.accept(task);
                return;
            }

            if (downloadedFile == null || !Files.exists(downloadedFile)) {
                task.setStatus(TaskStatus.FAILED);
                task.setErrorMessage(primaryErr != null ? primaryErr : "Không thể tải video.");
                task.setStatusDetail("Lỗi tải video");
                onUpdate.accept(task);
                return;
            }

            // Probe video codec (detect ByteVC1 / HEVC / H.265 shopping-cart videos)
            String codec = probeVideoCodec(downloadedFile);
            task.setCodecBefore(codec != null ? codec : "unknown");
            task.setCodecAfter(task.getCodecBefore());

            if (codec == null || codec.isBlank()) {
                task.setStatus(TaskStatus.FAILED);
                task.setErrorMessage("File tải về không có luồng hình ảnh (chỉ có âm thanh hoặc bài đăng slideshow ảnh).");
                task.setStatusDetail("Không có hình ảnh");
                onUpdate.accept(task);
                return;
            }

            // Convert to H.264 + AAC (yuv420p) if forceH264 is enabled and codec is not h264
            if (forceH264 && !"h264".equalsIgnoreCase(codec)) {
                task.setStatus(TaskStatus.CONVERTING);
                task.setProgress(0);
                task.setStatusDetail("Đang chuyển đổi " + codec.toUpperCase() + " → H.264 (fix mất hình)...");
                onUpdate.accept(task);

                downloadedFile = transcodeToH264(downloadedFile, task, cancelled, activeProcessRef, onUpdate);
                if (cancelled.get()) {
                    task.setStatus(TaskStatus.CANCELLED);
                    task.setStatusDetail("Đã hủy khi convert");
                    onUpdate.accept(task);
                    return;
                }
                task.setConvertedToH264(true);
                task.setCodecAfter("h264");
            }

            if (task.getVideoId() != null && !task.getVideoId().isBlank()) {
                appendArchiveIfMissing(task.getVideoId());
            }

            task.setFileName(downloadedFile.getFileName().toString());
            task.setRelativePath(props.getDownloadPath().relativize(downloadedFile).toString().replace('\\', '/'));
            task.setFileSize(Files.size(downloadedFile));
            task.setProgress(100);
            task.setStatus(TaskStatus.COMPLETED);
            task.setStatusDetail(task.isConvertedToH264()
                    ? "Hoàn tất (đã convert " + task.getCodecBefore().toUpperCase() + " → H.264)"
                    : "Hoàn tất (" + task.getCodecAfter().toUpperCase() + ")");
            onUpdate.accept(task);

        } catch (Exception e) {
            log.error("Download failed for {}: {}", task.getUrl(), e.getMessage());
            task.setStatus(TaskStatus.FAILED);
            task.setErrorMessage(e.getMessage());
            task.setStatusDetail("Lỗi xử lý");
            onUpdate.accept(task);
        } finally {
            activeProcessRef.set(null);
        }
    }

    private Path downloadViaTikWm(
            DownloadTask task,
            Path targetDir,
            boolean preferHd,
            boolean skipExisting,
            AtomicBoolean cancelled,
            Consumer<DownloadTask> onUpdate
    ) throws Exception {
        JsonNode data = null;
        Exception lastEx = null;
        for (int attempt = 1; attempt <= 4; attempt++) {
            if (cancelled.get()) {
                task.setStatus(TaskStatus.CANCELLED);
                task.setStatusDetail("Đã hủy");
                onUpdate.accept(task);
                return null;
            }
            try {
                HttpResponse<String> resp;
                synchronized (tikWmRateLock) {
                    long now = System.currentTimeMillis();
                    long waitMs = 1800L - (now - lastTikWmCallMs);
                    if (waitMs > 0) {
                        Thread.sleep(waitMs);
                    }
                    String apiUrl = "https://www.tikwm.com/api/?url="
                            + URLEncoder.encode(task.getUrl().trim(), StandardCharsets.UTF_8)
                            + (preferHd ? "&hd=1" : "");
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create(apiUrl))
                            .timeout(Duration.ofSeconds(25))
                            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                            .GET()
                            .build();
                    resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    lastTikWmCallMs = System.currentTimeMillis();
                }

                if (resp.statusCode() != 200) {
                    throw new IOException("TikWM HTTP " + resp.statusCode());
                }

                JsonNode root = objectMapper.readTree(resp.body());
                if (root.path("code").asInt(-1) != 0 || !root.has("data") || root.get("data").isNull()) {
                    String msg = root.path("msg").asText("Không lấy được dữ liệu");
                    if (msg.toLowerCase().contains("limit") && attempt < 4) {
                        task.setStatusDetail("Đang chờ giãn cách tải (" + attempt + "/4)...");
                        onUpdate.accept(task);
                        Thread.sleep(2200L * attempt);
                        continue;
                    }
                    throw new IOException("TikWM: " + msg);
                }
                data = root.get("data");
                break;
            } catch (Exception ex) {
                lastEx = ex;
                if (attempt < 4 && !cancelled.get()) {
                    task.setStatusDetail("Kết nối lại lần " + (attempt + 1) + "/4...");
                    onUpdate.accept(task);
                    Thread.sleep(1800L * attempt);
                }
            }
        }
        if (data == null) {
            throw (lastEx != null ? lastEx : new IOException("Không lấy được thông tin từ TikWM"));
        }
        String videoId = textOrNull(data, "id");
        String title = textOrNull(data, "title");
        String uploader = data.path("author").path("unique_id").asText(null);
        if (uploader == null || uploader.isBlank()) {
            uploader = data.path("author").path("nickname").asText("tiktok");
        }

        if (videoId != null && !videoId.isBlank()) task.setVideoId(videoId);
        if (uploader != null && !uploader.isBlank()) task.setUploader(uploader);
        if (title != null && !title.isBlank()) task.setTitle(title.trim());
        onUpdate.accept(task);

        if (skipExisting && videoId != null && loadArchivedVideoIds().contains(videoId)) {
            task.setStatus(TaskStatus.SKIPPED);
            task.setProgress(100);
            task.setStatusDetail("Đã tải trước đó (bỏ qua)");
            onUpdate.accept(task);
            return null;
        }

        // Check if this is a photo slideshow (no video)
        if (data.has("images") && data.get("images").isArray() && !data.get("images").isEmpty()) {
            throw new IOException("Bài đăng này là dạng slideshow ảnh (không phải video MP4).");
        }

        List<String> candidateUrls = new ArrayList<>();
        String hdPlay = textOrNull(data, "hdplay");
        String stdPlay = textOrNull(data, "play");
        if (preferHd) {
            if (hdPlay != null && !hdPlay.isBlank()) candidateUrls.add(hdPlay);
            if (stdPlay != null && !stdPlay.isBlank() && !stdPlay.equals(hdPlay)) candidateUrls.add(stdPlay);
        } else {
            // Fast mode: prefer standard 'play' which is natively H.264 (no FFmpeg conversion needed!)
            if (stdPlay != null && !stdPlay.isBlank()) candidateUrls.add(stdPlay);
            if (hdPlay != null && !hdPlay.isBlank() && !hdPlay.equals(stdPlay)) candidateUrls.add(hdPlay);
        }
        if (candidateUrls.isEmpty()) {
            throw new IOException("Không tìm thấy link video MP4 từ TikWM.");
        }

        String safeUploader = sanitizeFolderName(uploader != null ? uploader : "tiktok");
        if (safeUploader.length() > 40) safeUploader = safeUploader.substring(0, 40);
        String safeId = (videoId != null && !videoId.isBlank()) ? videoId : task.getId();
        Path outFile = targetDir.resolve(safeUploader + "_" + safeId + ".mp4");

        // Download MP4 stream with live progress updates + retry across candidate URLs
        Exception lastDlErr = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            String videoUrl = candidateUrls.get(Math.min(attempt, candidateUrls.size() - 1));
            try {
                task.setStatusDetail(attempt == 0 ? "Đang tải video HD..." : "Đang thử tải lại video (" + (attempt + 1) + "/3)...");
                onUpdate.accept(task);

                HttpRequest dlReq = HttpRequest.newBuilder()
                        .uri(URI.create(videoUrl))
                        .timeout(Duration.ofMinutes(3))
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                        .GET()
                        .build();

                HttpResponse<InputStream> dlResp = httpClient.send(dlReq, HttpResponse.BodyHandlers.ofInputStream());
                if (dlResp.statusCode() < 200 || dlResp.statusCode() >= 300) {
                    throw new IOException("Tải file MP4 thất bại (HTTP " + dlResp.statusCode() + ")");
                }

                long contentLength = dlResp.headers().firstValueAsLong("Content-Length").orElse(-1L);
                long downloaded = 0L;
                long lastEmit = 0L;

                try (InputStream in = dlResp.body(); OutputStream out = Files.newOutputStream(outFile)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelled.get()) {
                            deleteQuietly(outFile);
                            task.setStatus(TaskStatus.CANCELLED);
                            task.setStatusDetail("Đã hủy");
                            onUpdate.accept(task);
                            return null;
                        }
                        out.write(buf, 0, n);
                        downloaded += n;

                        long now = System.currentTimeMillis();
                        if (contentLength > 0 && (now - lastEmit > 250)) {
                            double pct = Math.min(99.0, (downloaded * 100.0) / contentLength);
                            task.setProgress(pct);
                            task.setStatusDetail(String.format("Đang tải %.1f%%", pct));
                            onUpdate.accept(task);
                            lastEmit = now;
                        }
                    }
                }

                if (Files.size(outFile) < 10_000) {
                    deleteQuietly(outFile);
                    throw new IOException("File tải về quá nhỏ hoặc không hợp lệ.");
                }
                return outFile;
            } catch (Exception ex) {
                lastDlErr = ex;
                deleteQuietly(outFile);
                if (cancelled.get()) return null;
                if (attempt < 2) {
                    Thread.sleep(1500L);
                }
            }
        }
        throw (lastDlErr != null ? lastDlErr : new IOException("Tải file MP4 thất bại"));
    }

    private Path downloadViaYtDlp(
            DownloadTask task,
            Path targetDir,
            boolean skipExisting,
            String cookiesText,
            AtomicBoolean cancelled,
            AtomicReference<Process> activeProcessRef,
            Consumer<DownloadTask> onUpdate
    ) throws Exception {
        Path cookieFile = writeTempCookieFile(cookiesText);
        try {
            String outputTemplate = targetDir.toAbsolutePath().toString()
                    + java.io.File.separator
                    + "%(uploader,creator)s_%(id)s.%(ext)s";

            String[] impersonates = {"Chrome-136", "Firefox-153"};
            List<String> recentLines = new ArrayList<>();

            for (int attempt = 0; attempt < impersonates.length; attempt++) {
                if (cancelled.get()) return null;

                List<String> cmd = new ArrayList<>();
                cmd.add(props.getYtDlpExecutable().toString());
                cmd.add("--force-ipv4");
                cmd.add("--impersonate");
                cmd.add(impersonates[attempt]);
                cmd.add("--retries");
                cmd.add("5");
                cmd.add("--extractor-retries");
                cmd.add("5");
                cmd.add("--fragment-retries");
                cmd.add("5");
                cmd.add("--ffmpeg-location");
                cmd.add(props.getBinPath().toString());
                cmd.add("--no-warnings");
                cmd.add("--newline");
                cmd.add("--progress");
                cmd.add("--no-playlist");
                cmd.add("--restrict-filenames");
                cmd.add("-S");
                cmd.add("vcodec:h264,ext:mp4");
                cmd.add("-f");
                cmd.add("b[ext=mp4]/bv*[vcodec^=avc1]+ba[ext=m4a]/bv*+ba/b");
                cmd.add("--merge-output-format");
                cmd.add("mp4");
                cmd.add("-o");
                cmd.add(outputTemplate);
                cmd.add("--print");
                cmd.add("before_dl:META_ID:%(id)s");
                cmd.add("--print");
                cmd.add("before_dl:META_UPLOADER:%(uploader)s");
                cmd.add("--print");
                cmd.add("before_dl:META_TITLE:%(title)s");
                cmd.add("--print");
                cmd.add("after_move:FINAL_PATH:%(filepath)s");

                if (skipExisting) {
                    cmd.add("--download-archive");
                    cmd.add(props.getArchiveFile().toString());
                }
                if (cookieFile != null) {
                    cmd.add("--cookies");
                    cmd.add(cookieFile.toString());
                }
                cmd.add(task.getUrl().trim());

                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.redirectErrorStream(true);
                pb.environment().put("PYTHONIOENCODING", "utf-8");
                pb.environment().put("PYTHONUTF8", "1");

                Process proc = pb.start();
                activeProcessRef.set(proc);

                String finalPathStr = null;
                boolean alreadyArchived = false;
                recentLines.clear();

                try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (cancelled.get()) {
                            proc.destroyForcibly();
                            break;
                        }
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) continue;

                        if (trimmed.startsWith("META_ID:")) {
                            task.setVideoId(trimmed.substring("META_ID:".length()).trim());
                        } else if (trimmed.startsWith("META_UPLOADER:")) {
                            task.setUploader(trimmed.substring("META_UPLOADER:".length()).trim());
                        } else if (trimmed.startsWith("META_TITLE:")) {
                            task.setTitle(trimmed.substring("META_TITLE:".length()).trim());
                            onUpdate.accept(task);
                        } else if (trimmed.startsWith("FINAL_PATH:")) {
                            finalPathStr = trimmed.substring("FINAL_PATH:".length()).trim();
                        } else if (trimmed.contains("has already been recorded in the archive")) {
                            alreadyArchived = true;
                        } else {
                            Matcher m = PROGRESS_PATTERN.matcher(trimmed);
                            if (m.find()) {
                                double pct = Double.parseDouble(m.group(1));
                                task.setProgress(Math.min(99.0, pct));
                                task.setStatusDetail(String.format("Đang tải %.1f%%", pct));
                                onUpdate.accept(task);
                            } else {
                                if (recentLines.size() > 12) recentLines.remove(0);
                                recentLines.add(trimmed);
                            }
                        }
                    }
                }

                int exitCode = proc.waitFor();
                activeProcessRef.set(null);

                if (cancelled.get()) return null;

                if (alreadyArchived) {
                    task.setStatus(TaskStatus.SKIPPED);
                    task.setProgress(100);
                    task.setStatusDetail("Đã tải trước đó (bỏ qua)");
                    onUpdate.accept(task);
                    return null;
                }

                if (exitCode == 0 && finalPathStr != null && Files.exists(Path.of(finalPathStr))) {
                    return Path.of(finalPathStr).toAbsolutePath().normalize();
                }

                String err = extractFriendlyError(recentLines);
                if (attempt + 1 < impersonates.length && (err.contains("curl: (35)") || err.contains("Connection was reset"))) {
                    task.setStatusDetail("Kết nối bị ngắt, đang thử lại...");
                    onUpdate.accept(task);
                    Thread.sleep(1500);
                    continue;
                }
                throw new IOException(err);
            }
            return null;
        } finally {
            deleteQuietly(cookieFile);
        }
    }

    private Path transcodeToH264(
            Path inputFile,
            DownloadTask task,
            AtomicBoolean cancelled,
            AtomicReference<Process> activeProcessRef,
            Consumer<DownloadTask> onUpdate
    ) throws IOException, InterruptedException {
        double totalDuration = probeDurationSeconds(inputFile);
        Path tmpOut = inputFile.resolveSibling(inputFile.getFileName().toString() + ".h264.mp4");

        // Try fast AMD GPU hardware encoder (h264_amf) first, then fallback to CPU ultrafast
        List<List<String>> encoderCmds = List.of(
                List.of(
                        props.getFfmpegExecutable().toString(),
                        "-y",
                        "-i", inputFile.toString(),
                        "-c:v", "h264_amf",
                        "-quality", "speed",
                        "-rc", "cqp",
                        "-qp_i", "24",
                        "-qp_p", "24",
                        "-pix_fmt", "yuv420p",
                        "-c:a", "copy",
                        "-movflags", "+faststart",
                        tmpOut.toString()
                ),
                List.of(
                        props.getFfmpegExecutable().toString(),
                        "-y",
                        "-i", inputFile.toString(),
                        "-c:v", "libx264",
                        "-preset", "ultrafast",
                        "-crf", "23",
                        "-pix_fmt", "yuv420p",
                        "-c:a", "aac",
                        "-b:a", "128k",
                        "-movflags", "+faststart",
                        tmpOut.toString()
                )
        );

        int lastExit = -1;
        for (int idx = 0; idx < encoderCmds.size(); idx++) {
            List<String> cmd = encoderCmds.get(idx);
            String label = idx == 0 ? "GPU" : "CPU";
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            activeProcessRef.set(proc);

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (cancelled.get()) {
                        proc.destroyForcibly();
                        break;
                    }
                    if (totalDuration > 0) {
                        Matcher m = TIME_PATTERN.matcher(line);
                        if (m.find()) {
                            double sec = Integer.parseInt(m.group(1)) * 3600.0
                                    + Integer.parseInt(m.group(2)) * 60.0
                                    + Double.parseDouble(m.group(3));
                            double pct = Math.min(99.0, (sec / totalDuration) * 100.0);
                            task.setProgress(pct);
                            task.setStatusDetail(String.format("Đang convert H.264 [%s] (%.0f%%)", label, pct));
                            onUpdate.accept(task);
                        }
                    }
                }
            }

            lastExit = proc.waitFor();
            activeProcessRef.set(null);

            if (cancelled.get()) {
                deleteQuietly(tmpOut);
                return inputFile;
            }
            if (lastExit == 0 && Files.exists(tmpOut) && Files.size(tmpOut) > 10_000) {
                Files.move(tmpOut, inputFile, StandardCopyOption.REPLACE_EXISTING);
                return inputFile;
            }
            deleteQuietly(tmpOut);
        }

        throw new IOException("FFmpeg convert sang H.264 thất bại (exit code " + lastExit + ")");
    }

    private String probeVideoCodec(Path file) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    props.getFfprobeExecutable().toString(),
                    "-v", "error",
                    "-select_streams", "v:0",
                    "-show_entries", "stream=codec_name",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    file.toString()
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                proc.waitFor(15, TimeUnit.SECONDS);
                return line != null ? line.trim() : null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private double probeDurationSeconds(Path file) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    props.getFfprobeExecutable().toString(),
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    file.toString()
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                proc.waitFor(15, TimeUnit.SECONDS);
                return line != null ? Double.parseDouble(line.trim()) : 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private String runQuickVersion(String exe, String arg) {
        try {
            ProcessBuilder pb = new ProcessBuilder(exe, arg);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String first = reader.readLine();
                proc.waitFor(10, TimeUnit.SECONDS);
                return first;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private String extractVideoIdFromUrl(String url) {
        if (url == null) return null;
        Matcher m = Pattern.compile("/video/(\\d+)").matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private String normalizeChannelUrl(String input) {
        if (input == null) return "";
        String s = input.trim();
        if (s.startsWith("http://") || s.startsWith("https://")) {
            return s;
        }
        if (s.startsWith("@")) {
            return "https://www.tiktok.com/" + s;
        }
        return "https://www.tiktok.com/@" + s;
    }

    private String extractHandle(String url) {
        int idx = url.indexOf("@");
        if (idx >= 0) {
            String rest = url.substring(idx);
            int slash = rest.indexOf('/');
            int q = rest.indexOf('?');
            int end = rest.length();
            if (slash > 0) end = Math.min(end, slash);
            if (q > 0) end = Math.min(end, q);
            return rest.substring(0, end);
        }
        return "channel";
    }

    private Path writeTempCookieFile(String cookiesText) throws IOException {
        if (cookiesText == null || cookiesText.isBlank()) return null;
        Path tmp = Files.createTempFile("tt_cookies_", ".txt");
        Files.writeString(tmp, cookiesText, StandardCharsets.UTF_8);
        return tmp;
    }

    private Set<String> loadArchivedVideoIds() {
        Set<String> ids = new HashSet<>();
        Path archive = props.getArchiveFile();
        if (!Files.exists(archive)) return ids;
        try {
            for (String line : Files.readAllLines(archive, StandardCharsets.UTF_8)) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 2) {
                    ids.add(parts[1]);
                }
            }
        } catch (IOException ignored) {}
        return ids;
    }

    private synchronized void appendArchiveIfMissing(String videoId) {
        try {
            Set<String> ids = loadArchivedVideoIds();
            if (!ids.contains(videoId)) {
                Files.writeString(
                        props.getArchiveFile(),
                        "tiktok " + videoId + System.lineSeparator(),
                        StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND
                );
            }
        } catch (IOException ignored) {}
    }

    private String sanitizeFolderName(String name) {
        return name.trim().replaceAll("[^a-zA-Z0-9._@-]", "_");
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return (child != null && !child.isNull()) ? child.asText() : null;
    }

    private String extractFriendlyError(List<String> lines) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            String l = lines.get(i);
            if (l.contains("ERROR:")) {
                return l.substring(l.indexOf("ERROR:") + 6).trim();
            }
        }
        return lines.isEmpty() ? "Không thể tải video (kiểm tra lại link hoặc thêm Cookie)." : lines.get(lines.size() - 1);
    }

    private void deleteQuietly(Path p) {
        if (p != null) {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        }
    }
}
