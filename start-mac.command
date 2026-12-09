#!/bin/bash
set -e
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
BASE_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$BASE_DIR/backend-python"

if ! command -v python3 >/dev/null 2>&1; then
  echo "[LOI] May Mac chua co python3!"
  echo "Cai nhanh bang Homebrew:  brew install python ffmpeg"
  echo "Hoac tai tai: https://www.python.org/downloads/macos/"
  read -p "Bam Enter de dong..."
  exit 1
fi

if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "[CANH BAO] Chua thay ffmpeg. Dang thu cai qua Homebrew..."
  if command -v brew >/dev/null 2>&1; then
    brew install ffmpeg
  else
    echo "Vui long cai Homebrew (https://brew.sh) roi chay: brew install ffmpeg"
    echo "(Van co the chay che do Sieu nhanh H.264 goc, nhung can ffmpeg neu convert HD 1080p)"
  fi
fi

if [ ! -x ".venv/bin/python3" ]; then
  echo "[1/2] Dang tao moi truong ao Python (.venv) lan dau..."
  python3 -m venv .venv
  echo "[2/2] Dang cai thu vien (FastAPI, yt-dlp, httpx, curl-cffi)..."
  .venv/bin/pip install --upgrade pip -q
  .venv/bin/pip install -r requirements.txt
fi

echo ""
echo "========================================================"
echo "  TIKTOK BULK & CHANNEL DOWNLOADER (macOS - PYTHON)"
echo "  Giao dien web : http://localhost:8088"
echo "  Thu muc video : $BASE_DIR/downloads"
echo "  (Giu cua so Terminal nay mo trong luc su dung!)"
echo "========================================================"
echo ""

(sleep 2 && open "http://localhost:8088") &
export APP_BASE_DIR="$BASE_DIR"
.venv/bin/python3 app.py