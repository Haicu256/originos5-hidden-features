# Nhật ký thay đổi

## v3.0.0 (versionCode 300) — Hybrid (KernelSU + Companion LSPosed APK)
- **Kiến trúc Hybrid All-in-One**: gộp 19 prop phần cứng `v2.2.0` cùng Companion LSPosed APK (`OriginOS 5 Companion`, `33 KB`) dùng chung 1 cấu hình & 1 WebUI duy nhất, không chạy daemon nền.
- **52 tính năng chia thành 6 danh mục gọn gàng theo ngôn ngữ Cài đặt OriginOS 5** (2 tầng Trang chủ → Danh mục → Cụm con + Bottom Sheet chi tiết + bộ chọn danh sách app):
  - **Thông báo & Chạy nền**: FCM Fix chuẩn OriginOS chạy 100% ở `system_server` (UNFILTER_ACTION_MAP, `broadcastIntentLocked`, đánh thức sau Force Stop, giữ thông báo khi vuốt, tiết kiệm pin sau 20s), khóa nhịp tim `<= 4.5 phút` ở `AlarmManagerService` **không hook GMS giữ nguyên 3 xanh** (và tùy chọn riêng hook trực tiếp GMS kèm cảnh báo), gỡ giới hạn GMS nội địa (`cn.google.services`), giữ nền tàng hình chọn app, huy hiệu Badge mọi app, mở khóa tắt thông báo app hệ thống, sửa lỗi Bong bóng chat, chặn Heads-Up theo app, gỡ giới hạn mạng nền.
  - **Đảo Origin & Giao diện**: Đảo Origin mọi app, Đảo Nhạc Origin Player (YouTube, YT Music, Spotify, Zing MP3, NCT, ReVanced...), lò xo OS7, đa cửa sổ nổi (`12` cửa sổ), chia đôi mọi app, Clipboard Overlay Android 15, lưu lượng Wi-Fi, ẩn thanh đỏ Dev Mode.
  - **Màn hình & Pin sạc**: 144Hz, Hz từng app, Full AOD, Nhạc AOD, Full DC Dimming, 5 mức thu phóng, giới hạn % sạc, sạc nhánh Bypass, ngắt sạc thủ công.
  - **Camera, Game & Âm thanh**: Camera ZEISS (màu + watermark + viền), Camera Pro RAW, mic Bluetooth TWS, màu P3, Cảm ứng Game chuyên sâu & Ổn định ảnh Game (tự khóa/đồng bộ khi cài `gamecube_z9(CN)`), Extreme Performance, âm thanh độ trễ thấp, AirPods.
  - **Hệ thống & Cài đặt app**: Chặn OTA Vivo (`.999` + Updater), chặn thông báo rác Updater, chặn Silent Reboot, Trình cài đặt APK bỏ quét bảo mật/virus & bỏ kiểm tra tương thích, chặn nhắc nội địa (bỏ đếm ngược ADB 10s & ưu tiên Play Store), App Share, Circle to Search.
  - **Bảo mật & Riêng tư**: Kéo dài StrongAuth 30 ngày, gỡ `FLAG_SECURE` + ẩn phát hiện quay màn hình Android 15, chặn dịch vụ theo dõi Vivo có hoàn tác (`LogSystem`, `DeviceReg`, `AntiPhoneFraudService`), mở khóa Launcher bên thứ 3.
- **Mặc định an toàn**: tất cả 52 tính năng mặc định **TẮT (`0`)** khi cài mới để người dùng chủ động bật đúng thứ cần; tự giữ nguyên cấu hình cũ khi nâng cấp.
- **Sạch 3 xanh Play Integrity**: phạm vi đề xuất LSPosed chỉ gồm 8 ứng dụng hệ thống, **không tự tích `com.google.android.gms`**.
- **Tối ưu tốc độ**: đọc cấu hình 1 lượt trong bộ nhớ (`feature_ctl.sh status` chỉ ~0.5s trên thiết bị thật).

## v2.2.0 (versionCode 220)
- Thêm `updateJson` để SukiSU / KernelSU tự hiện nút **Cập nhật** khi có bản mới.

Các bản cũ hơn: xem mục [Releases](https://github.com/Haicu256/originos5-hidden-features/releases).
