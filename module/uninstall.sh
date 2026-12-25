#!/system/bin/sh
MODDIR="${0%/*}"
sh "$MODDIR/feature_ctl.sh" reset
rm -f /data/adb/originos5_hidden_features.conf /data/system/o5hf.conf /data/system/o5hf_active
settings delete global o5hf_cfg_v3 2>/dev/null || true
settings delete global o5hf_keep_a11y_snapshot 2>/dev/null || true
for lk in music_island_pkgs island_allow_pkgs fcm_allow_pkgs notif_socket_pkgs aod_notif_pkgs recents_stealth_pkgs bg_retention_pkgs freezer_exempt_pkgs keep_a11y_pkgs headsup_block_pkgs multi_audio_pkgs flash_notif_pkgs; do
  settings delete global "o5hf_list_${lk}" 2>/dev/null || true
done
pm uninstall com.haicu256.originos5.companion >/dev/null 2>&1 || true
exit 0
