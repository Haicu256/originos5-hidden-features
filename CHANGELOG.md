# Nhật ký thay đổi

## v3.1.0 (versionCode 310) — Bộ Fix Thông báo Toàn diện, Đa âm thanh, Giữ thông báo khóa, Flash, Đảo nâng cấp & Sao lưu
- **Gỡ bỏ hoàn toàn hook trực tiếp vào tiến trình GMS (`fcm_gms_direct_hook`)**: toàn bộ xử lý FCM & nhịp tim chạy ở `system_server`.
- **4 lớp fix thông báo mới (0 daemon nền)**:
  - **Chặn Vivo cắt báo thức GMS khi ngủ (`fcm_block_vivo_gms_intercept`)**: hook `VivoAlarmMgrServiceImpl#checkAllowInterceptGmsAlarms` & `getInterceptGMS` trong `system_server`, chặn Vivo PEM vứt bỏ alarm GMS khi cắt mạng đêm.
  - **Chống đóng băng QuickFrozen & Doze cho app socket riêng (`notif_unfreeze_socket` + `notif_socket_pkgs`)**: bảo vệ Telegram/Zalo/ngân hàng khỏi `FreezeStateHelperImpl#requestFrozen` + miễn Doze + `RUN_ANY_IN_BACKGROUND allow` + bucket `active` (tự động tránh xung đột với `fcm_low_battery_standby`).
  - **Tắt Tối ưu chờ khi ngủ (`disable_sleep_standby`)** & **Mở icon thông báo mọi app trên AOD (`aod_notif_all_apps` + `aod_notif_pkgs`)**: gỡ giới hạn 4 app mặc định của `allow_notification_applist_v3`.
  - **Kiểm tra & Kích nhịp tim FCM tức thì (`fcm_diag` / `fcm_kick`)**: nằm ngay trong mục **Thông báo & Chạy nền › Nhịp tim kết nối & GMS**, xem trạng thái `mtalk.google.com:5228`, chu kỳ `Heartbeat`, mở dừng `cmd package unstop` và bắn 3 broadcast nhịp tim tức thì.
- **Phát nhiều âm thanh cùng lúc (`multi_audio_focus` + `multi_audio_no_duck` + chọn app)**: chặn mất AudioFocus giữa các ứng dụng khác nhau (`FocusRequester#handleFocusLossFromGain`) và chặn lệnh tự gửi phím Pause của Vivo (`VivoAudioFocusPolicy#checkStopForPreMusicApp`). Vẫn tự dừng an toàn khi có cuộc gọi, chuông báo thức hoặc chuyển bài trong cùng app.
- **Giữ thông báo trên màn hình khóa (`keep_lockscreen_notif`)**: không tự ẩn thông báo chưa đọc sau khi mở khóa rồi khóa máy lại (`VivoKeyguardNotificationVisibilityProviderImpl` + `KeyguardCoordinator$unseenNotifFilter$1`), vẫn tôn trọng chế độ Không làm phiền & tắt thông báo theo từng app.
- **Nháy đèn Flash camera khi có thông báo (`flash_notif` + `flash_notif_screen_on` + chọn app)**: chạy ngay trong `system_server` qua `NotificationAttentionHelper#buzzBeepBlinkLocked` (chuẩn Android 15 — chỉ nháy khi thông báo thật sự báo chuông/rung), mặc định chỉ nháy khi tắt màn hình, tự tránh camera/đèn pin đang bật và DND.
- **Nâng cấp Đảo Origin cho mọi ứng dụng (`island_all_apps`)**: bổ sung cầu nối `ClassLoader` cho `SystemUIPlugin` chạy trong `com.android.systemui`, tự đóng gói thông báo ứng dụng thường thành gói SuperX (`islandType=1`, `newNode` tăng dần) để bật nổi rõ cả khi đang phát YouTube/nhạc và tự trả lại Đảo Nhạc sau 6 giây.
- **Sao lưu & Khôi phục cấu hình**: thêm nút Sao lưu / Khôi phục ngay trên WebUI (lưu ra `/sdcard/Download/OriginOS5_Hidden_Features_backup.conf`), tự kiểm tra an toàn khóa và tôn trọng đồng bộ `gamecube_z9(CN)`.
- **60 tính năng · 9 danh sách app**: tất cả mặc định **TẮT (`0`)** khi cài mới.

## v3.0.0 (versionCode 300) — Hybrid (KernelSU + Companion LSPosed APK)
- **Kiến trúc Hybrid All-in-One**: gộp 19 prop phần cứng `v2.2.0` cùng Companion LSPosed APK (`OriginOS 5 Companion`) dùng chung 1 cấu hình & 1 WebUI duy nhất, không chạy daemon nền.
- **52 tính năng chia thành 6 danh mục gọn gàng theo ngôn ngữ Cài đặt OriginOS 5** (2 tầng Trang chủ → Danh mục → Cụm con + Bottom Sheet chi tiết + bộ chọn danh sách app):
  - **Thông báo & Chạy nền**: FCM Fix chuẩn OriginOS chạy ở `system_server` (UNFILTER_ACTION_MAP, `broadcastIntentLocked`, đánh thức sau Force Stop, giữ thông báo khi vuốt, tiết kiệm pin sau 20s), khóa nhịp tim `<= 4.5 phút` ở `AlarmManagerService`, gỡ giới hạn GMS nội địa (`cn.google.services`), giữ nền tàng hình chọn app, huy hiệu Badge mọi app, mở khóa tắt thông báo app hệ thống, sửa lỗi Bong bóng chat, chặn Heads-Up theo app, gỡ giới hạn mạng nền.
  - **Đảo Origin & Giao diện**: Đảo Origin mọi app, Đảo Nhạc Origin Player (YouTube, YT Music, Spotify, Zing MP3, NCT, ReVanced...), lò xo OS7, đa cửa sổ nổi (`12` cửa sổ), chia đôi mọi app, Clipboard Overlay Android 15, lưu lượng Wi-Fi, ẩn thanh đỏ Dev Mode.
  - **Màn hình & Pin sạc**: 144Hz, Hz từng app, Full AOD, Nhạc AOD, Full DC Dimming, 5 mức thu phóng, giới hạn % sạc, sạc nhánh Bypass, ngắt sạc thủ công.
  - **Camera, Game & Âm thanh**: Camera ZEISS (màu + watermark + viền), Camera Pro RAW, mic Bluetooth TWS, màu P3, Cảm ứng Game chuyên sâu & Ổn định ảnh Game (tự khóa/đồng bộ khi cài `gamecube_z9(CN)`), Extreme Performance, âm thanh độ trễ thấp, AirPods.
  - **Hệ thống & Cài đặt app**: Chặn OTA Vivo (`.999` + Updater), chặn thông báo rác Updater, chặn Silent Reboot, Trình cài đặt APK bỏ quét bảo mật/virus & bỏ kiểm tra tương thích, chặn nhắc nội địa (bỏ đếm ngược ADB 10s & ưu tiên Play Store), App Share, Circle to Search.
  - **Bảo mật & Riêng tư**: Kéo dài StrongAuth 30 ngày, gỡ `FLAG_SECURE` + ẩn phát hiện quay màn hình Android 15, chặn dịch vụ theo dõi Vivo có hoàn tác (`LogSystem`, `DeviceReg`, `AntiPhoneFraudService`), mở khóa Launcher bên thứ 3.
- **Mặc định an toàn**: tất cả tính năng mặc định **TẮT (`0`)** khi cài mới để người dùng chủ động bật đúng thứ cần; tự giữ nguyên cấu hình cũ khi nâng cấp.
- **Tối ưu tốc độ**: đọc cấu hình 1 lượt trong bộ nhớ (`feature_ctl.sh status` chỉ ~0.5s trên thiết bị thật).

## v2.2.0 (versionCode 220)
- Thêm `updateJson` để SukiSU / KernelSU tự hiện nút **Cập nhật** khi có bản mới.

Các bản cũ hơn: xem mục [Releases](https://github.com/Haicu256/originos5-hidden-features/releases).
