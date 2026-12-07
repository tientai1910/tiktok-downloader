# TikTok Bulk & Channel Downloader (Java Spring Boot + Angular)

Tool tải video TikTok hàng loạt theo **nhiều link** hoặc **theo kênh (`@username`)**, tích hợp **Auto Fix H.264 + AAC** chống lỗi video gắn giỏ hàng (TikTok Shop / ByteVC1 / H.265) bị mất hình chỉ có tiếng.

## Cấu trúc thư mục (`D:\tiktok-downloader`)
- `app\tiktok-downloader.jar` — File chạy duy nhất (đã đóng gói sẵn Backend Java Spring Boot + Frontend Angular).
- `bin\` — Bộ công cụ lõi đi kèm (`yt-dlp.exe`, `ffmpeg.exe`, `ffprobe.exe`, `cloudflared.exe`).
- `downloads\` — Nơi lưu các video đã tải trên máy của bạn.
- `backend\` — Mã nguồn Java 21 / Spring Boot 3.3.
- `frontend\` — Mã nguồn Angular 17.

## Cách chạy

### Cách 1: Chạy trên máy bạn (Local)
- Bấm đúp vào **`start-local.bat`**
- Trình duyệt sẽ tự mở tại: `http://localhost:8088`

### Cách 2: Gửi link công khai cho bạn bè test từ xa (Không cần mở port, miễn phí)
- Bấm đúp vào **`start-public-link.bat`**
- Đợi vài giây, cửa sổ thứ 2 sẽ in ra một đường link HTTPS có dạng:
  `https://ten-ngau-nhien.trycloudflare.com`
- Copy link đó gửi cho bạn của bạn mở trực tiếp trên trình duyệt (điện thoại hoặc máy tính đều được).
- Bạn của bạn có thể:
  - Dán nhiều link hoặc quét kênh `@username`.
  - Xem thử video ngay trên web (`Xem thử`).
  - Bấm **`Tải MP4`** từng video hoặc **`Tải tất cả về máy (.ZIP)`**.
- *(Lưu ý: Giữ 2 cửa sổ đen mở trong suốt thời gian bạn bè test; đóng cửa sổ là tắt link).*

## Mẹo xử lý khi TikTok cập nhật
- Bấm nút **`Cập nhật yt-dlp`** ở góc phải phía trên giao diện để tự động nâng cấp lõi tải mới nhất.
- Nếu quét kênh rất lớn hoặc gặp video yêu cầu đăng nhập, bấm **`+ Cookie (tùy chọn)`** và dán nội dung file cookie Netscape xuất từ trình duyệt (extension *Get cookies.txt LOCALLY*).
