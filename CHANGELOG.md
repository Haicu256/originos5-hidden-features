# Nhật ký thay đổi

## v3.2.1 (versionCode 321) — Kích sáng ngoài trời HBM trên thanh sáng gốc, Phạm vi giữ đa nhiệm & Vá lỗi OriginOS 5
- **Kích sáng ngoài trời (`force_hbm_boost` · tới `15412` / ~1.157 nits) tích hợp thanh sáng gốc:**
  - Mặc định kiểu 2B (`hbm_mode=slider_85_100`): kéo `< 85%` giữ sáng SDR gốc, kéo vùng `85–100%` tăng mượt qua các nấc HBM `1..opt_hbm_level` (tối đa nấc `6`) qua `VivoLcmSre` (`vivo_max_hbm_limit=-1`, bỏ giới hạn 15 phút, tự nhả bảo vệ OLED khi tắt màn hình hoặc nhiệt pin `>= 45°C`). Tắt công tắc là trả thanh sáng gốc 100%.
  - Tô nổi **vùng cam-hổ phách 85–100% + vạch ranh giới** trực tiếp trên thanh sáng Trung tâm điều khiển (`VivoQsSeekBar` dọc/ngang/mirror, loại trừ thanh âm lượng) và thanh sáng cổ điển (`ToggleSeekBar`), đồng bộ tức thì qua `ContentObserver`.
  - Bổ sung 3 chế độ điều khiển (`slider_85_100` / `slider_max` `>= 98%` / `always_on`) và chọn trần nấc HBM `1–6` trong **Tùy chỉnh chi tiết** (đủ 5 ngôn ngữ).
- **Phạm vi bảo vệ cho Giữ đa nhiệm nền (`opt_bg_retention_mode`):**
  - Thêm 3 chế độ: `Tất cả app người dùng` (mặc định), `Chỉ app đang có trong tab Đa nhiệm`, và `App trong tab Đa nhiệm + App chỉ định` — đọc trực tiếp snapshot `RecentTasks.mTasks` không khóa trong `system_server`.
- **Vá triệt để Giữ nền tàng hình (`recents_stealth`) trên OriginOS 5:**
  - Chặn đầy đủ đường kill khi vuốt Đa nhiệm trên OriginOS 5 (`ActivityTaskSupervisor#removeTask` & `cleanUpRemovedTask`, `ATMS#removeTaskIfKillNeeded`, `AMS#killBackgroundProcesses`, `forceStopPackage*` từ UpSlide/RMS và `VivoRmsKillHook` `single-cleaner`) trong khi vẫn cho phép Buộc dừng thủ công từ Cài đặt và gỡ/cài lại app.
- **Vá tương thích Android 14/15 & Soft Reboot:**
  - `disable_flag_secure`: bổ sung hook `SensitiveContentPackages#shouldBlockScreenCaptureForApp` và `WindowManagerService#notifyScreenshotListeners` (trả `Collections.emptyList()`).
  - `strongauth_72h`: bổ sung hook `LockSettingsStrongAuth#handleScheduleNonStrongBiometricIdleTimeout`.
  - Thêm heartbeat xác thực PID `/data/system/o5hf_active` giúp WebUI nhận diện chính xác trạng thái LSPosed ngay cả khi `logd` lỗi sau Soft Reboot.
- **73 tính năng · 12 danh sách app · 16 tùy chọn chi tiết** (giữ nguyên toàn bộ cấu hình cũ khi nâng cấp).

## v3.2.0 (versionCode 320) — Gói nâng cấp OriginOS 5 toàn diện & WebUI 5 ngôn ngữ (VI / EN / RU / ZH-CN / ZH-TW)
- **WebUI đa ngôn ngữ (Tiếng Việt / English / Русский / 简体中文 / 繁體中文)**:
  - Thêm nút chọn ngôn ngữ ngay trên thanh tiêu đề (`Tự động theo ngôn ngữ máy` hoặc chọn cố định 1 trong 5 ngôn ngữ).
  - Tự động nhận diện ngôn ngữ hệ thống từ `persist.sys.locale` / `ro.product.locale` + `navigator.language`, lưu bền vững trong cấu hình và đồng bộ qua Sao lưu / Khôi phục.
- **4 bản vá / nâng cấp chuyên sâu cho OriginOS 5**:
  - **Huy hiệu thông báo Badge OS5 (`universal_badge`)**: đếm trực tiếp từ `NotificationManagerService`, tự bật quyền trên `content://com.android.systemui.desktopiconprovider/desktopIcon`, gửi broadcast về `BBKLauncher2` và gỡ whitelist `NotificationOpsManager` trong `SystemUI`.
  - **Đảo Origin OS5 (`island_all_apps`)**: bổ sung hook trực tiếp `NotificationListenerWithPlugins` (`onPluginConnected` / `onPluginNotificationPosted` / `onPluginNotificationRemoved`) và lọc thẻ nhạc trùng trong `MediaCoordinator`.
  - **Đa cửa sổ nổi OS5 (`multi_freeform` + `multi_freeform_mini_grid` + `force_freeform_all`)**: nâng cấp đầy đủ engine Android 15 (`notSupportMultiVisibleFreeform`, `minimizeCurrentVisibleFreeformTaskIfNeed`), thêm lưới 3 cột cửa sổ thu nhỏ & chống nhảy vị trí, và mở khóa cửa sổ nhỏ cho mọi ứng dụng/game.
  - **Dọn sạch Trình cài đặt gói gốc (`installer_clean_aosp`)**: chuyển thẳng `com.android.packageinstaller` sang luồng AOSP sạch có sẵn bên trong APK + tự đóng `SuperGuardActivity`.
- **7 tính năng mới (tất cả mặc định TẮT `0`, giữ nguyên 8 phạm vi LSPosed)**:
  - **Chạm đúp Thanh trạng thái (`status_bar_double_tap`)**: chia 2 vùng Trái/Phải độc lập (Khóa máy, Chụp màn hình, Quay màn hình, Đèn pin, mở App), chạy mượt cả khi Đảo Origin đang hiện.
  - **Đổi nút AI Trung tâm thông báo (`ai_button_custom`)**: mở Lịch sử thông báo, Cài đặt, Wi-Fi, Bluetooth, Ứng dụng, Tùy chọn nhà phát triển, Pin hoặc App tùy chỉnh (`VivoAILauncherView#startAI`).
  - **Thu gọn thông báo cuộc gọi nổi (`compact_call_banner`)**: hiển thị cuộc gọi VoIP (Zalo, Messenger, Telegram, WhatsApp...) dạng biểu ngữ gọn trên cùng khi đang mở máy.
  - **Giữ quyền Trợ năng vĩnh viễn (`keep_accessibility` + `keep_a11y_pkgs`)**: chặn hệ thống tắt Trợ năng khi vuốt Đa nhiệm / Buộc dừng, tự kết nối lại và tự phục hồi sau khởi động lại TempRoot.
  - **Tắt tự động tăng sáng HDR / XDR (`disable_hdr_boost`)**: chặn màn hình chói gắt khi lướt ảnh/video HDR (`SurfaceControlHdrLayerInfoListener` + `AppHdrController`).
  - **Cấp nguồn trực tiếp tự động (`auto_bypass_charge`)**: chạy ngay trong `BatteryService` (0 daemon), tùy chỉnh mức dừng `20–100%`, mức sạc lại `1–10%` và 2 chế độ phần cứng (`disable_charge` / `keep_chg_soc`).
  - **Trộn bàn phím PIN màn hình khóa (`random_pin_pad`)**: đảo ngẫu nhiên `0–9` trên `VivoPinView` / `VivoPinViewComplex` / AOSP, tùy chọn trộn lại khi nhập sai và tự đổi định kỳ `1–3s`.
- **70 tính năng · 10 danh sách app · 12 tùy chọn chi tiết**: giữ nguyên 100% cấu hình cũ khi nâng cấp, toàn bộ mục mới mặc định **TẮT (`0`)**.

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
