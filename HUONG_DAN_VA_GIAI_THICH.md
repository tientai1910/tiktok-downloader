# TÀI LIỆU HƯỚNG DẪN SỬ DỤNG & GIẢI THÍCH KỸ THUẬT
## Tool Tải Video TikTok Hàng Loạt & Theo Kênh (Fix Lỗi Video Gắn Giỏ Hàng)

> **Vị trí cài đặt:** `D:\tiktok-downloader`  
> **Công nghệ chính:** Java 21 (Spring Boot 3.3) + Angular 17 + yt-dlp + FFmpeg + Cloudflare Tunnel

---

# PHẦN 1: HƯỚNG DẪN SỬ DỤNG (DỄ HIỂU)

## 1. Trong thư mục `D:\tiktok-downloader` có gì?

| File / Thư mục | Công dụng |
|---|---|
| `start-public-link.bat` | **Bấm đúp để chạy và tạo link công khai (HTTPS)** gửi cho bạn bè test từ xa |
| `start-local.bat` | **Bấm đúp để chạy riêng trên máy bạn** (tự mở `http://localhost:8088`) |
| `rebuild.bat` | Chạy file này mỗi khi bạn sửa code Java/Angular để build lại file `.jar` |
| `app\tiktok-downloader.jar` | File chạy duy nhất (đã gộp sẵn cả Backend Java và giao diện Angular) |
| `bin\` | Chứa sẵn 4 công cụ lõi: `yt-dlp.exe`, `ffmpeg.exe`, `ffprobe.exe`, `cloudflared.exe` |
| `downloads\` | Thư mục lưu toàn bộ video tải về trên máy tính của bạn |
| `backend\` | Mã nguồn Backend (Java 21 + Spring Boot) |
| `frontend\` | Mã nguồn Frontend (Angular 17) |

---

## 2. Cách chạy Tool

### Cách A: Tạo link gửi cho bạn bè test từ xa (Khuyên dùng)
1. Mở thư mục `D:\tiktok-downloader` và bấm đúp vào **`start-public-link.bat`**.
2. Sẽ có **2 cửa sổ màu đen** mở lên:
   - Cửa sổ 1: Server Java đang chạy tại `http://localhost:8088`.
   - Cửa sổ 2: Cloudflare Tunnel đang tạo đường link công khai.
3. Chờ khoảng 5–10 giây, nhìn trong cửa sổ 2 sẽ thấy một đường link dạng:
   ```text
   https://mot-ten-ngau-nhien.trycloudflare.com
   ```
4. **Copy đường link đó gửi cho bạn của bạn.** Bạn ấy chỉ cần mở bằng trình duyệt (Chrome, Edge, Safari trên máy tính hoặc điện thoại đều được) là dùng được ngay.
5. **Lưu ý:** Giữ cả 2 cửa sổ đen mở trong suốt lúc bạn bè đang test. Khi nào không dùng nữa thì đóng 2 cửa sổ là tắt hoàn toàn.

### Cách B: Chạy riêng trên máy tính của bạn (Local)
1. Bấm đúp vào **`start-local.bat`**.
2. Trình duyệt tự mở địa chỉ `http://localhost:8088`.
3. Video tải xong vừa tải được trên web, vừa lưu sẵn tại `D:\tiktok-downloader\downloads`.

---

## 3. Hướng dẫn dùng từng tính năng trên giao diện Web

### Tính năng 1: Tải nhiều link cùng lúc
1. Chọn tab **Tải nhiều link**.
2. Dán các đường link TikTok vào ô lớn (**mỗi dòng 1 link**). Hỗ trợ đủ mọi loại link:
   - Link đầy đủ: `https://www.tiktok.com/@user/video/7123456789...`
   - Link rút gọn copy từ điện thoại: `https://vt.tiktok.com/...` hoặc `https://vm.tiktok.com/...`
   - Video có gắn giỏ hàng (TikTok Shop).
3. *(Tùy chọn)* Nhập tên thư mục con (ví dụ: `shop_review`) để gom file gọn gàng trên ổ đĩa.
4. Bấm **Bắt đầu tải tất cả**.

### Tính năng 2: Tải theo kênh (`@username`)
1. Chọn tab **Tải theo kênh (@username)**.
2. Nhập tên kênh dạng `@ten_kenh` hoặc dán nguyên link kênh `https://www.tiktok.com/@ten_kenh`.
3. Chọn số lượng video tối đa muốn quét (mặc định `30`, có thể tăng lên `100`–`500`).
4. Bấm **Quét video kênh** → chờ vài giây danh sách video của kênh sẽ hiện ra.
5. Tick chọn các video muốn tải (hoặc bấm **Chọn tất cả**), rồi bấm **Tải X video đã chọn**.

### Các tùy chọn quan trọng
- **Auto Fix Giỏ Hàng (Ép chuẩn H.264 + AAC)** *(mặc định BẬT)*:
  - Luôn nên bật! Tool sẽ tự kiểm tra video tải về; nếu là video gắn giỏ hàng dùng chuẩn nén H.265/ByteVC1 gây mất hình, tool tự chuyển sang **H.264 + AAC** và gắn nhãn `FIXED HEVC → H.264`.
- **Bỏ qua video đã từng tải**:
  - Nếu bật, những video đã có ID trong file `downloads\archive.txt` sẽ được tự động bỏ qua, tránh tải trùng khi quét lại kênh.
- **+ Cookie (tùy chọn)**:
  - Bình thường **không cần nhập**. Chỉ dùng khi bạn quét kênh rất lớn hoặc gặp video bị TikTok yêu cầu đăng nhập (dán nội dung file cookie định dạng Netscape xuất từ tiện ích trình duyệt *Get cookies.txt LOCALLY*).

### Lấy video về máy sau khi tải xong
- Bấm **Xem thử**: Phát video trực tiếp ngay trên web để kiểm tra có đủ cả hình lẫn tiếng chưa.
- Bấm **Tải MP4**: Tải từng video về máy của người đang mở web.
- Bấm **Tải tất cả về máy (.ZIP)**: Gom toàn bộ video đã tải xong thành 1 file `.zip` để tải 1 lần cho nhanh.

---

## 4. Xử lý nhanh khi gặp sự cố

| Tình huống | Cách xử lý |
|---|---|
| TikTok mới đổi thuật toán nên báo lỗi tải | Bấm nút **Cập nhật yt-dlp** ở góc trên bên phải giao diện, chờ báo thành công rồi tải lại. |
| Quét kênh lớn bị báo lỗi / không ra đủ video | Giảm số lượng quét hoặc thêm **Cookie** trình duyệt đang đăng nhập TikTok. |
| Muốn chỉnh sửa code Java / Angular | Sửa code trong `backend\` hoặc `frontend\`, sau đó bấm đúp **`rebuild.bat`** để tự động build lại file `app\tiktok-downloader.jar`. |

---

# PHẦN 2: GIẢI THÍCH CÁCH LÀM & TẠI SAO LẠI LÀM NHƯ VẬY

## 1. Tại sao tool cũ của bạn cậu tải video gắn giỏ hàng lại bị "chỉ có tiếng, không có hình"?

Có 2 lý do kỹ thuật phổ biến:
1. **Codec H.265 / HEVC (`bytevc1`) — Nguyên nhân chính (90%):**
   - Với các video bán hàng / gắn giỏ hàng (TikTok Shop), hệ thống TikTok ưu tiên trả về luồng video nén bằng **HEVC / H.265 (`bytevc1`)** để giữ hình ảnh sắc nét mà tiết kiệm băng thông.
   - Trình phát mặc định trên Windows (Windows Media Player / Movies & TV) **không tích hợp sẵn bộ giải mã H.265** (Microsoft bán gói HEVC Video Extensions riêng), đồng thời một số trình duyệt/app edit đời cũ cũng không đọc được `bytevc1` 10-bit. Kết quả là khi mở file `.mp4`, phần âm thanh (AAC) vẫn chạy bình thường nhưng phần hình ảnh bị đen hoàn toàn.
2. **Tách stream / Sai trường JSON:**
   - Các tool tự viết bằng cách cào HTML hoặc gọi API không chính thức thường dễ lấy nhầm luồng hoặc không ghép (mux) đúng stream hình + tiếng đối với các bài đăng có gắn thẻ sản phẩm.

### Cách Tool này xử lý triệt để (Cơ chế bảo vệ 2 lớp)
Trong file `YtDlpService.java`, mỗi video tải về đều đi qua **2 lớp xử lý**:
- **Lớp 1 — Ưu tiên tải thẳng bản H.264 từ TikTok (Nhanh, không tốn CPU):**
  Tool truyền tham số `-S "vcodec:h264,ext:mp4" -f "b[ext=mp4]/bv*[vcodec^=avc1]+ba[ext=m4a]/bv*+ba/b"` cho `yt-dlp`. Nếu TikTok có sẵn bản H.264, tool lấy luôn bản này — vừa nhanh vừa có sẵn hình + tiếng chuẩn.
- **Lớp 2 — Soi codec bằng `ffprobe` & tự convert bằng `ffmpeg` (Đảm bảo 100%):**
  Sau khi tải xong, tool dùng `ffprobe.exe` đọc codec thực tế của luồng hình (`v:0`):
  - Nếu file không có luồng hình (ví dụ bài đăng slideshow ảnh), tool báo lỗi rõ ràng thay vì trả file lỗi.
  - Nếu codec **không phải `h264`** (ví dụ `hevc`, `av1`, `vp9`) và tùy chọn `Auto Fix` đang bật, tool tự động chạy `ffmpeg.exe` với cờ:
    ```text
    -c:v libx264 -preset fast -crf 22 -pix_fmt yuv420p -c:a aac -b:a 128k -movflags +faststart
    ```
  - Cờ `-pix_fmt yuv420p` cực kỳ quan trọng vì nó chuẩn hóa màu 8-bit tương thích tuyệt đối với mọi thiết bị (Windows, iPhone, Android, trình duyệt Web, CapCut, Premiere).

---

## 2. Kiến trúc hệ thống & Luồng chạy

```text
[Trình duyệt bạn / bạn bè]
        │  (HTTPS qua Cloudflare Tunnel hoặc http://localhost:8088)
        ▼
[Angular 17 UI]  <──(SSE real-time tiến độ %)──┐
        │  (REST API /api/*)                   │
        ▼                                      │
[Spring Boot 3.3 Backend] ─────────────────────┘
        │
        ├── DownloadManagerService (Hàng đợi ThreadPool 2 luồng)
        │       └── Quản lý trạng thái, hủy task, nén ZIP stream trực tiếp
        │
        └── YtDlpService (ProcessBuilder gọi CLI)
                ├── yt-dlp.exe   → Quét kênh & tải video không logo
                ├── ffprobe.exe  → Kiểm tra codec hình ảnh & thời lượng
                └── ffmpeg.exe   → Ghép luồng & convert H.265 → H.264
```

---

## 3. Tại sao lại chọn các quyết định thiết kế này?

1. **Tại sao dùng `yt-dlp` làm lõi thay vì tự code HTTP client bằng Java cào TikTok?**
   - TikTok đổi chữ ký API (`X-Bogus`, `msToken`, chống bot) rất thường xuyên. Nếu tự viết scraper bằng Java, vài tuần sau sẽ gãy.
   - `yt-dlp` là dự án mã nguồn mở lớn nhất thế giới về tải video, có hàng trăm contributor cập nhật liên tục. Java chỉ đóng vai trò **điều phối (orchestrator)** gọi `yt-dlp` qua `ProcessBuilder`, và bạn có sẵn nút **Cập nhật yt-dlp** trên web để nâng cấp trong 1 click.
2. **Tại sao dùng ThreadPool giới hạn 2 luồng song song (`maxConcurrentDownloads = 2`)?**
   - Nếu tải 20 video cùng lúc, TikTok sẽ lập tức chặn IP tạm thời hoặc bắt giải Captcha. Xếp hàng đợi chạy 2 luồng song song vừa đủ nhanh, vừa an toàn IP, lại không làm quá tải CPU khi `ffmpeg` convert video.
3. **Tại sao dùng SSE (Server-Sent Events) thay vì Polling hay WebSocket?**
   - Tiến độ tải chỉ cần đẩy **1 chiều từ Server → Browser**. Spring Boot hỗ trợ `SseEmitter` có sẵn trong `spring-boot-starter-web` (không cần cài thêm thư viện WebSocket/STOMP phức tạp), hoạt động mượt qua cả Cloudflare Tunnel mà không cần cấu hình thêm.
4. **Tại sao gộp Angular build vào trong Spring Boot JAR?**
   - Khi copy bản build production của Angular vào `backend/src/main/resources/static/`, cả Frontend lẫn Backend chạy chung **1 port duy nhất (`8088`)**.
   - Lợi ích: Không gặp lỗi CORS, chỉ cần chạy **1 file `tiktok-downloader.jar` duy nhất**, và chỉ cần mở **1 đường tunnel** là bạn của bạn dùng được trọn vẹn cả giao diện lẫn API.
5. **Tại sao dùng Cloudflare Quick Tunnel (`cloudflared`) để chia sẻ link?**
   - Hoàn toàn miễn phí, không cần tạo tài khoản, không cần cấu hình mở port modem/router, tự cấp chứng chỉ **HTTPS** chuẩn và không có trang cảnh báo khó chịu như bản miễn phí của ngrok.
6. **Tại sao để sẵn tất cả file `.exe` trong `D:\tiktok-downloader\bin\`?**
   - Giúp tool **tự chủ 100% (portable)**, không phụ thuộc biến môi trường Windows `PATH`. Sau này bạn chỉ cần copy nguyên thư mục `D:\tiktok-downloader` sang máy khác có cài Java 21 là chạy được ngay.

---

# PHẦN 3: CÔNG NGHỆ & MÃ NGUỒN SỬ DỤNG

## 1. Bảng công nghệ

| Thành phần | Công nghệ / Phiên bản | Vai trò |
|---|---|---|
| **Backend** | Java 21 + Spring Boot 3.3.5 | REST API, quản lý hàng đợi tải đa luồng, đẩy tiến độ SSE, stream file MP4 & ZIP |
| **Frontend** | Angular 17 (Standalone Components) | Giao diện web hiện đại, 2 tab tải link/kênh, xem tiến độ live, modal xem thử video |
| **Build Tool** | Apache Maven 3.9.8 + Angular CLI 17 | Biên dịch Angular và đóng gói thành 1 Fat JAR duy nhất |
| **Lõi tải video** | `yt-dlp` (2026.12.06) | Quét kênh, lấy metadata, tải video TikTok không watermark |
| **Xử lý video** | `FFmpeg` + `FFprobe` | Kiểm tra codec video và chuyển đổi H.265/ByteVC1 → H.264 + AAC |
| **Chia sẻ Internet** | `cloudflared` (Cloudflare Tunnel) | Tạo link HTTPS công khai tạm thời trỏ về `localhost:8088` |

## 2. Bản đồ mã nguồn (Để bạn dễ đọc & tự phát triển thêm)

- **Backend (`D:\tiktok-downloader\backend\src\main\java\com\tiktokdownloader\`):**
  - `config\AppProperties.java` — Đọc cấu hình thư mục `bin/`, `downloads/`, số luồng tải song song.
  - `service\YtDlpService.java` — Trái tim xử lý: gọi `yt-dlp`, parse tiến độ `%`, quét kênh, soi codec bằng `ffprobe`, convert H.264 bằng `ffmpeg`.
  - `service\DownloadManagerService.java` — Hàng đợi `ExecutorService`, phát sự kiện SSE (`SseEmitter`), hủy tác vụ, tạo file `.zip` on-the-fly.
  - `controller\ApiController.java` — Toàn bộ các API `/api/status`, `/api/channel/scan`, `/api/downloads/batch`, `/api/downloads/stream`, `/api/files/{id}`, `/api/files/all/zip`.
- **Frontend (`D:\tiktok-downloader\frontend\src\app\`):**
  - `api.service.ts` — Gọi REST API bằng `HttpClient` và lắng nghe luồng tiến độ bằng `EventSource` (SSE).
  - `app.component.ts` / `.html` / `.css` — Toàn bộ giao diện 2 tab, bảng tiến độ, modal xem trước video.
