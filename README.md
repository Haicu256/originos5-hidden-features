# OriginOS 5 Hidden Features Unlock (v3.2.1 Hybrid)

Module **All-in-One Hybrid (KernelSU / SukiSU / APatch + Companion LSPosed APK)** mở khóa **73 tính năng ẩn & tối ưu chuyên sâu cho OriginOS 5 (Android 15)** trên máy **vivo / iQOO** — kèm **WebUI 2 tầng theo phong cách Cài đặt gốc OriginOS 5 hỗ trợ 5 ngôn ngữ (Tiếng Việt / English / Русский / 简体中文 / 繁體中文, tự nhận diện theo ngôn ngữ máy)**, hoàn toàn offline, không chạy daemon nền.

> **An toàn cho máy khóa Bootloader (Temp Root):**
> - **Mặc định TẮT toàn bộ 73 tính năng** khi cài mới — bạn mở WebUI để chủ động bật đúng những gì cần (khi nâng cấp từ bản cũ sẽ tự giữ nguyên cấu hình đã chọn).
> - Không mount `/system` hay `/vendor`, không chạy daemon nền.
> - Phạm vi đề xuất LSPosed giữ nguyên **8 ứng dụng hệ thống**.
> - Tự động khóa/đồng bộ 2 mục Game Space khi phát hiện đang cài [`gamecube_z9_cn`](https://github.com/Haicu256/gamecube_z9_cn).

---

## 10 danh mục tính năng trong WebUI (73 công tắc + 12 danh sách app + 16 tùy chọn)

1. **Thông báo, Chạy nền & Đảo Origin (25 mục)**
   - **FCM Fix cốt lõi cho OriginOS 5**, **Nhận tin nhắn sau khi Buộc dừng**, **Giữ thông báo khi vuốt Đa nhiệm**, **Tiết kiệm pin 20s**, **Khóa nhịp tim FCM `<= 4.5 phút`**, **Chặn Vivo cắt báo thức GMS khi ngủ**, **Gỡ giới hạn GMS nội địa**, kèm nút **Kiểm tra & Kích nhịp tim FCM**.
   - **Giữ đa nhiệm nền (3 phạm vi: Tất cả / Chỉ app trong tab Đa nhiệm / Đa nhiệm + App chỉ định; chống RMS/PEM + `CUR_TRIM >= 32` + `lmkd_native`)**, **Mở khóa Cơ chế Bia mộ gốc (AOSP Cached Freezer)**, **Giữ nền tàng hình khi vuốt Đa nhiệm**, **Chống đóng băng QuickFrozen & Doze**, **Tắt Sleep Standby**, **Giữ quyền Trợ năng vĩnh viễn**.
   - **Ẩn biểu ngữ thả xuống (3 chế độ: Chỉ hiện ở Đảo / Theo app / Cả hai, luôn miễn trừ cuộc gọi & báo thức)**, **Thu gọn cuộc gọi nổi VoIP**, **Sửa lỗi Bong bóng chat (vẫn giữ bong bóng khi bật trong Cài đặt)**, **Huy hiệu Badge OS5**, **Mở khóa tắt thông báo app hệ thống**, **Gỡ giới hạn mạng nền**, **Giữ thông báo màn hình khóa**, **Nháy đèn Flash** (+ lúc màn sáng).
   - **Đảo Origin cho mọi ứng dụng (Nâng cấp OS 5)**, **Đảo Nhạc Origin Player**, **Hiệu ứng lò xo Đảo OS7**.
2. **Giao diện (10 mục)**
   - **Chạm đúp Thanh trạng thái (Trái / Phải)**, **Đổi nút AI Trung tâm thông báo**, **Mở giới hạn cửa sổ nổi (>2 → 12)**, **Lưới 3 cột cửa sổ thu nhỏ & chống nhảy vị trí**, **Mở cửa sổ nhỏ cho mọi app & game**, **Ép chia đôi mọi app & giữ khi xoay**, **Hiệu ứng chuyển cảnh chia đôi**, **Clipboard Overlay Android 15**, **Lưu lượng Wi-Fi**, **Ẩn thanh đỏ Chế độ nhà phát triển**.
3. **Màn hình (9 mục)**
   - **144Hz & gỡ giới hạn 60FPS game**, **Tùy chỉnh Hz từng app**, **Full / Integration AOD**, **Điều khiển nhạc trên AOD**, **Hiện icon thông báo mọi app trên AOD**, **Full DC Dimming**, **5 mức thu phóng màn hình**, **Tắt tự động tăng sáng HDR / XDR**, **Kích sáng ngoài trời (Force HBM · 1.157 nits, điều khiển mượt vùng 85–100% tô màu cam trên thanh sáng gốc)**.
4. **Pin sạc (4 mục)**
   - **Giới hạn % sạc pin (80–100%)**, **Sạc nhánh toàn cục & Game Space (kèm cầu nối phần cứng `persist.vivo.game_bypass_charge_flag` → `disable_charge`)**, **Ngắt sạc thủ công**, **Cấp nguồn trực tiếp tự động trong `BatteryService`** (`20–100%`, Direct Drive / Input Suspend).
5. **Camera (4 mục)**
   - **Camera ZEISS**, **Camera Pro RAW**, **Thu âm micro Bluetooth TWS**, **Ảnh dải màu rộng Display P3**.
6. **Game Space (3 mục)**
   - **Cảm ứng Game chuyên sâu** & **Ổn định hình ảnh game (`*#*#669#*#*`)** *(tự đồng bộ với `gamecube_z9_cn`)*, **Extreme Performance Mode**.
7. **Âm thanh (4 mục)**
   - **Âm thanh độ trễ thấp**, **Hỗ trợ AirPods gốc**, **Phát nhiều âm thanh cùng lúc** + **Giữ 100% âm lượng nền (Không giảm âm)**.
8. **Cài đặt ứng dụng (4 mục)**
   - **Dọn sạch Trình cài đặt gói (Luồng AOSP gốc + chặn SuperGuard)**, **Cài APK tức thì (bỏ quét bảo mật)**, **Bỏ kiểm tra tương thích & phiên bản**, **Chặn nhắc nội địa (bỏ đếm ngược 10s ADB & ưu tiên Play Store)**.
9. **Hệ thống (5 mục)**
   - **Chặn cập nhật OTA Vivo** (`.999` + Updater), **Chặn thông báo rác từ Updater**, **Chặn tự khởi động lại ngầm (Silent Reboot)**, **App Share**, **Circle to Search**.
10. **Bảo mật & Riêng tư (5 mục)**
    - **Kéo dài hạn nhập mật khẩu lên 30 ngày (StrongAuth)**, **Trộn bàn phím PIN màn hình khóa** *(trộn khi nhập sai + đổi định kỳ `1–3s`)*, **Gỡ chặn chụp/quay màn hình (`FLAG_SECURE` + ẩn phát hiện quay màn hình Android 15)**, **Chặn dịch vụ theo dõi Vivo có hoàn tác**, **Mở khóa Launcher bên thứ 3**.
    - Kèm **Sao lưu & Khôi phục cấu hình** và **Chuyển ngôn ngữ VI / EN / RU / 简体中文 / 繁體中文** ngay trên Trang chủ WebUI.

---

## Cài đặt & Sử dụng

1. Tải `OriginOS5_Hidden_Features_v3.2.1.zip` tại mục **[Releases](../../releases/latest)**.
2. Mở **SukiSU / KernelSU / APatch → Module → Cài đặt từ bộ nhớ** và chọn file `.zip` (installer tự cài luôn `OriginOS 5 Companion` APK đi kèm).
3. Mở **LSPosed → OriginOS 5 Companion** → bật module và chọn **Phạm vi đề xuất** (8 ứng dụng hệ thống). Nếu dùng HMA, thêm `OriginOS 5 Companion` vào danh sách ẩn.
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
