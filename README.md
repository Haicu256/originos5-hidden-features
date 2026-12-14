# OriginOS 5 Hidden Features Unlock (v3.0.0 Hybrid)

Module **All-in-One Hybrid (KernelSU / SukiSU / APatch + Companion LSPosed APK)** mở khóa **52 tính năng ẩn & tối ưu chuyên sâu cho OriginOS 5 (Android 15)** trên máy **vivo / iQOO** — kèm **WebUI 2 tầng theo phong cách Cài đặt gốc OriginOS 5**, hoàn toàn offline, không chạy daemon nền.

> **An toàn cho máy khóa Bootloader (Temp Root) & giữ 3 xanh Play Integrity:**
> - **Mặc định TẮT toàn bộ 52 tính năng** khi cài mới — bạn mở WebUI để chủ động bật đúng những gì cần (khi nâng cấp từ bản cũ sẽ tự giữ nguyên cấu hình đã chọn).
> - Không mount `/system` hay `/vendor`, không chạy daemon nền.
> - Phạm vi đề xuất LSPosed chỉ gồm **8 ứng dụng hệ thống**, **KHÔNG tự tích `com.google.android.gms`** để giữ `com.google.android.gms.unstable` sạch 100% (bảo toàn 3 xanh Play Integrity).
> - Tự động khóa/đồng bộ 2 mục Game Space khi phát hiện đang cài [`gamecube_z9_cn`](https://github.com/Haicu256/gamecube_z9_cn).

---

## 6 danh mục tính năng trong WebUI (52 công tắc + 5 danh sách chọn app)

1. **Thông báo & Chạy nền (13 mục)**
   - **FCM Fix cốt lõi cho OriginOS 5** *(chạy 100% ở `system_server`, không đụng GMS)*: bơm FCM vào `UNFILTER_ACTION_MAP` (như ROM TW), gắn `FLAG_INCLUDE_STOPPED_PACKAGES`, bỏ chặn Bringup GMS, tự rã băng QuickFrozen.
   - **Nhận tin nhắn/cuộc gọi sau khi Buộc dừng (Force Stop)**: giết tiến trình sạch RAM nhưng giữ `FLAG_STOPPED=false` cho app nhắn tin.
   - **Giữ thông báo chưa đọc khi vuốt Đa nhiệm** & **Tiết kiệm pin sau khi nhận push (20s)**.
   - **Nhịp tim kết nối FCM (2 cách riêng biệt)**: Cách 1 khóa `<= 4.5 phút` ngay tại `AlarmManagerService#setImpl` *(sạch GMS giữ 3 xanh)*; Cách 2 hook trực tiếp GMS *(tùy chọn riêng kèm cảnh báo 3 xanh)*.
   - **Gỡ giới hạn GMS nội địa (`cn.google.services`)** trong `SystemConfig`.
   - **Giữ nền tàng hình khi vuốt Đa nhiệm** *(chọn từng app — thay thế AppRetention toàn cục)*, **Huy hiệu Badge mọi app**, **Mở khóa tắt thông báo app hệ thống bị khóa xám**, **Sửa lỗi Bong bóng chat ẩn Heads-Up**, **Chặn thông báo thả xuống theo app**, **Gỡ giới hạn mạng nền**.
2. **Đảo Origin & Giao diện (9 mục)**
   - **Đảo Origin cho mọi ứng dụng**, **Đảo Nhạc Origin Player** *(YouTube, YT Music, Spotify, Zing MP3, NCT, Apple Music, SoundCloud, ReVanced...)*, **Hiệu ứng lò xo Đảo OS7**.
   - **Mở giới hạn cửa sổ nổi (>2 → 12 cửa sổ)**, **Ép chia đôi mọi app & giữ khi xoay**, **Hiệu ứng chuyển cảnh chia đôi**, **Clipboard Overlay Android 15**, **Lưu lượng Wi-Fi**, **Ẩn thanh đỏ Chế độ nhà phát triển**.
3. **Màn hình & Pin sạc (9 mục)**
   - **144Hz & gỡ giới hạn 60FPS game**, **Tùy chỉnh Hz từng app**, **Full / Integration AOD**, **Điều khiển nhạc trên AOD**, **Full DC Dimming**, **5 mức thu phóng màn hình**.
   - **Giới hạn % sạc pin (80–100%)**, **Sạc nhánh toàn cục (Bypass Charge)**, **Ngắt sạc thủ công**.
4. **Camera, Game & Âm thanh (9 mục)**
   - **Camera ZEISS** *(màu ZEISS, watermark & viền ZEISS)*, **Camera Pro RAW**, **Thu âm micro Bluetooth TWS**, **Ảnh dải màu rộng Display P3**.
   - **Cảm ứng Game chuyên sâu** & **Ổn định hình ảnh game** *(tự đồng bộ với `gamecube_z9_cn`)*, **Extreme Performance Mode**, **Âm thanh độ trễ thấp**, **Hỗ trợ AirPods gốc**.
5. **Hệ thống & Cài đặt app (8 mục)**
   - **Chặn cập nhật OTA Vivo** (`.999` + Updater), **Chặn thông báo rác/cảnh báo từ Updater**, **Chặn tự khởi động lại ngầm (Silent Reboot)**.
   - **Trình cài đặt APK**: bỏ quét bảo mật/virus đám mây (cài tức thì), bỏ kiểm tra tương thích & phiên bản cục bộ.
   - **Chặn nhắc nội địa**: bỏ đếm ngược 10s cài ADB & ưu tiên Play Store cho liên kết `market://`.
   - **App Share (chia sẻ 1 ứng dụng)** & **Circle to Search** *(Android 15 ContextualSearch + cử chỉ UpSlide + tự mở nền Google App khi bật)*.
6. **Bảo mật & Riêng tư (4 mục)**
   - **Kéo dài hạn nhập mật khẩu lên 30 ngày (StrongAuth)**, **Gỡ chặn chụp/quay màn hình (`FLAG_SECURE` + ẩn phát hiện quay màn hình Android 15)**.
   - **Chặn dịch vụ theo dõi Vivo có hoàn tác** (`LogSystem`, `DeviceReg`, `AntiPhoneFraudService`), **Mở khóa Launcher bên thứ 3**.

---

## Cài đặt & Sử dụng

1. Tải `OriginOS5_Hidden_Features_v3.0.0.zip` tại mục **[Releases](../../releases/latest)**.
2. Mở **SukiSU / KernelSU / APatch → Module → Cài đặt từ bộ nhớ** và chọn file `.zip` (installer tự cài luôn `OriginOS 5 Companion` APK đi kèm).
3. Mở **LSPosed → OriginOS 5 Companion** → bật module và chọn **Phạm vi đề xuất** (đủ 8 ứng dụng hệ thống, **không có GMS**). Nếu dùng HMA, thêm `OriginOS 5 Companion` vào danh sách ẩn.
4. **Soft Reboot** (Temp Root) hoặc **Khởi động lại máy**.
5. Mở **WebUI** ngay trong SukiSU / KernelSU / APatch / MMRL và chủ động bật các tính năng bạn muốn (mặc định khi cài mới tất cả đều đang **TẮT**).

### Gỡ cài đặt
Gỡ module trong trình quản lý root → `uninstall.sh` tự hoàn tác toàn bộ thuộc tính, bật lại dịch vụ đã tắt, dọn sạch cấu hình `Settings.Global` và gỡ `OriginOS 5 Companion` APK.

---

## Tự build & Kiểm thử

```bash
bash lsp_src/build_apk.sh
sh tests/test_module.sh
bash build.sh
```

## License
MIT License — xem tệp [LICENSE](LICENSE).
