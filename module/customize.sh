#!/system/bin/sh
# OriginOS 5 Hidden Features Unlock v3.1.0 Hybrid — Installer script

ui_print "============================================="
ui_print "  OriginOS 5 Hidden Features Unlock v3.1.0   "
ui_print "  Hybrid (KernelSU + Companion LSPosed APK)  "
ui_print "============================================="

chmod 0755 "$MODPATH/feature_ctl.sh" "$MODPATH/apply_props.sh" "$MODPATH/post-fs-data.sh" "$MODPATH/late-load.sh" "$MODPATH/service.sh" "$MODPATH/uninstall.sh" 2>/dev/null || true

# Clean up legacy non-hardware props from v2.0
setprop persist.vivo.usb_wet_charge_limit_support "" 2>/dev/null || true
setprop persist.vivo.gamecube.hifi.support "" 2>/dev/null || true

APK="$MODPATH/apk/OriginOS5Companion.apk"
if [ -f "$APK" ]; then
  ui_print "- Đang cài Companion LSPosed APK (OriginOS 5 Companion v3.1.0)..."
  if pm install -r -g "$APK" >/dev/null 2>&1 || pm install -r "$APK" >/dev/null 2>&1; then
    ui_print "  [OK] Đã cài đặt OriginOS 5 Companion!"
    ui_print "  -> Mở LSPosed bật module 'OriginOS 5 Companion' (chọn phạm vi đề xuất)"
    ui_print "     rồi Soft Reboot để kích hoạt toàn bộ hook."
  else
    ui_print "  [!] Sẽ tự thử cài lại APK sau khi khởi động xong (late-load.sh)."
  fi
fi

ui_print "- Khởi tạo cấu hình (mặc định TẮT toàn bộ tính năng khi cài mới; giữ nguyên cấu hình nếu nâng cấp)..."
sh "$MODPATH/feature_ctl.sh" apply

ui_print "- Mở WebUI trong SukiSU / KernelSU / APatch / MMRL để chủ động bật từng tính năng bạn cần."
ui_print "- Hoàn tất! Soft Reboot để áp dụng đầy đủ thay đổi."
