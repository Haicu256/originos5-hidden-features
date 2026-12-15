#!/bin/sh
set -eu

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MOD="$ROOT/module"

# 1. Shell syntax check for every script
for f in "$MOD/feature_ctl.sh" "$MOD/apply_props.sh" "$MOD/post-fs-data.sh" "$MOD/late-load.sh" "$MOD/service.sh" "$MOD/customize.sh" "$MOD/uninstall.sh" "$MOD/META-INF/com/google/android/update-binary" "$ROOT/lsp_src/build_apk.sh"; do
  sh -n "$f"
done

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# 2. Check WebUI JavaScript syntax & verify every feature key + listKey in index.html matches feature_ctl.sh
python3 - "$MOD/webroot/index.html" "$MOD/feature_ctl.sh" "$TMP/webui.js" <<'PY'
import sys, re
html = open(sys.argv[1]).read()
ctl = open(sys.argv[2]).read()
m = re.search(r"<script>(.*?)</script>", html, re.S)
assert m, "missing <script> block"
js = m.group(1)
open(sys.argv[3], "w").write(js)

m_keys = re.search(r'^ALL_KEYS="([^"]+)"', ctl, re.M)
assert m_keys, "missing ALL_KEYS"
ctl_keys = set(m_keys.group(1).split())
ui_keys = re.findall(r'\{\s*key:\s*"([^"]+)"', js)
ui_locs = re.findall(r'loc:\s*"([^"]+)"', js)

assert len(ui_keys) == len(set(ui_keys)), "Duplicate UI keys!"
assert set(ui_keys) == ctl_keys, f"Key mismatch! only_ctl={ctl_keys - set(ui_keys)} only_ui={set(ui_keys) - ctl_keys}"
assert len(ui_keys) == 60, f"Expected 60 keys, got {len(ui_keys)}"
assert len(ui_locs) == 60, f"Expected 60 loc entries, got {len(ui_locs)}"
assert "fcm_gms_direct_hook" not in ctl_keys, "fcm_gms_direct_hook must be removed"

m_lists = re.search(r'^LIST_KEYS="([^"]+)"', ctl, re.M)
assert m_lists, "missing LIST_KEYS"
ctl_lists = set(m_lists.group(1).split())
ui_lists = set(re.findall(r'listKey:\s*"([^"]+)"', js))
assert ui_lists == ctl_lists, f"List mismatch! ctl={ctl_lists} ui={ui_lists}"
assert "Khóa nút gạt do cài module gamecube_z9(CN)" in js, "missing lock reason string"
assert "btnRecommended" not in html, "btnRecommended should be removed"
PY
if command -v node >/dev/null 2>&1; then
  node --check "$TMP/webui.js"
fi

# 3. Mock environment for feature_ctl.sh
mkdir -p "$TMP/bin" "$TMP/sys"
cat > "$TMP/bin/setprop" <<'EOF'
#!/bin/sh
echo "SETPROP $1=$2" >> "$MOCK_LOG"
EOF
cat > "$TMP/bin/getprop" <<'EOF'
#!/bin/sh
case "$1" in
  ro.product.model) echo "V2361A" ;;
  ro.vivo.os.build.display.id) echo "OriginOS 5" ;;
  persist.vivo.phone.fps_max) echo "120" ;;
  persist.vivo.charge_capacity_up_limit_support) echo "" ;;
  persist.sys.dcdiming.en.vivo) echo "0" ;;
  ro.vivo.product.version.incremental) echo "15.1.14.1" ;;
  *) echo "" ;;
esac
EOF
cat > "$TMP/bin/settings" <<'EOF'
#!/bin/sh
echo "SETTINGS $*" >> "$MOCK_LOG"
EOF
cat > "$TMP/bin/pm" <<'EOF'
#!/bin/sh
echo "PM $*" >> "$MOCK_LOG"
if [ "$1" = "path" ]; then
  case "$2" in
    com.bbk.iqoo.logsystem|com.vivo.devicereg|com.vivo.safecenter|com.google.android.googlequicksearchbox|com.haicu256.originos5.companion|com.zing.zalo)
      echo "package:/system/app/mock.apk"
      ;;
  esac
elif [ "$1" = "list" ]; then
  echo "package:com.zing.zalo"
  echo "package:com.spotify.music"
fi
EOF
cat > "$TMP/bin/cmd" <<'EOF'
#!/bin/sh
echo "CMD $*" >> "$MOCK_LOG"
EOF
cat > "$TMP/bin/am" <<'EOF'
#!/bin/sh
echo "AM $*" >> "$MOCK_LOG"
if [ "$1" = "broadcast" ]; then
  echo "Broadcast completed: result=0"
fi
EOF
cat > "$TMP/bin/dumpsys" <<'EOF'
#!/bin/sh
echo "DUMPSYS $*" >> "$MOCK_LOG"
if echo "$*" | grep -q "GcmService"; then
  echo "    connected=mtalk.google.com/1.2.3.4,port=5228"
  echo "    Heartbeat: alarm(04:30 initial: 270s)"
elif [ "$1" = "package" ] && [ "$2" = "com.zing.zalo" ]; then
  echo "    User 0: installed=true stopped=true"
  echo "    User 999: installed=false stopped=true"
fi
EOF
cat > "$TMP/mock_resetprop" <<'EOF'
#!/bin/sh
echo "RESETPROP $1=$2" >> "$MOCK_LOG"
EOF
chmod +x "$TMP/bin/setprop" "$TMP/bin/getprop" "$TMP/bin/settings" "$TMP/bin/pm" "$TMP/bin/cmd" "$TMP/bin/am" "$TMP/bin/dumpsys" "$TMP/mock_resetprop"

run_ctl() {
  PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/o5.conf" O5_SYS_CONF_FILE="$TMP/sys/o5hf.conf" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_GC_CONF_FILE="$TMP/no_gc.conf" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/ctl.log" sh "$MOD/feature_ctl.sh" "$@"
}

# Test A: fresh install defaults ALL 60 keys to OFF (0) and syncs Settings.Global + sys mirror
: > "$TMP/ctl.log"
run_ctl apply | grep -q "OK:applied"
STATUS_DEF=$(run_ctl status)
echo "$STATUS_DEF" | grep -q "GC_MOD_PRESENT=0"
echo "$STATUS_DEF" | grep -q "COMPANION_INSTALLED=1"
if echo "$STATUS_DEF" | grep -q "^FEAT_.*=1$"; then
  echo "FAIL: fresh install should default ALL features to 0"; exit 1
fi
[ "$(echo "$STATUS_DEF" | grep -c '^FEAT_.*=0$')" -eq 60 ]
echo "$STATUS_DEF" | grep -q "LIST_music_island_pkgs=.*com.spotify.music"
grep -q "SETTINGS put global o5hf_cfg_v3 " "$TMP/ctl.log"
[ -f "$TMP/sys/o5hf.conf" ]

# Test B: enabling individual features applies exact props/pm/appops
: > "$TMP/ctl.log"
run_ctl set fps_144 1 | grep -q "OK:fps_144=1"
grep -q "SETPROP persist.vivo.phone.fps_max=144" "$TMP/ctl.log"
run_ctl set ota_block 1 | grep -q "OK:ota_block=1"
grep -q "RESETPROP ro.vivo.product.version.incremental=15.1.14.999" "$TMP/ctl.log"
run_ctl set vivo_privacy_control 1 | grep -q "OK:vivo_privacy_control=1"
grep -q "PM disable-user --user 0 com.bbk.iqoo.logsystem" "$TMP/ctl.log"
grep -q "PM disable com.vivo.safecenter/.antiphonefraud.AntiPhoneFraudService" "$TMP/ctl.log"
run_ctl set circle_to_search 1 | grep -q "OK:circle_to_search=1"
grep -q "CMD appops set com.google.android.googlequicksearchbox RUN_ANY_IN_BACKGROUND allow" "$TMP/ctl.log"
grep -q "AM set-standby-bucket com.google.android.googlequicksearchbox active" "$TMP/ctl.log"
run_ctl set disable_sleep_standby 1 | grep -q "OK:disable_sleep_standby=1"
grep -q "SETTINGS put system power_sleep_mode_enabled 0" "$TMP/ctl.log"
grep -q "SETTINGS put secure basic_sleep_enabled 0" "$TMP/ctl.log"
run_ctl set aod_notif_all_apps 1 | grep -q "OK:aod_notif_all_apps=1"
grep -q "SETTINGS put secure allow_notification_applist_v3 .*com.zing.zalo" "$TMP/ctl.log"
run_ctl set_list notif_socket_pkgs "com.zing.zalo,com.mbmobile" | grep -q "OK:list_notif_socket_pkgs=com.zing.zalo,com.mbmobile"
run_ctl set notif_unfreeze_socket 1 | grep -q "OK:notif_unfreeze_socket=1"
grep -q "DUMPSYS deviceidle whitelist +com.zing.zalo" "$TMP/ctl.log"
grep -q "CMD appops set com.zing.zalo RUN_ANY_IN_BACKGROUND allow" "$TMP/ctl.log"
: > "$TMP/ctl.log"
run_ctl set_list notif_socket_pkgs "com.zing.zalo" | grep -q "OK:list_notif_socket_pkgs=com.zing.zalo"
grep -q "DUMPSYS deviceidle whitelist -com.mbmobile" "$TMP/ctl.log"
grep -q "CMD appops set com.mbmobile RUN_ANY_IN_BACKGROUND default" "$TMP/ctl.log"
DIAG_OUT=$(run_ctl fcm_diag)
echo "$DIAG_OUT" | grep -q "FCM_CONNECTED=connected=mtalk.google.com"
echo "$DIAG_OUT" | grep -q "FCM_STOPPED_COUNT=1"
KICK_OUT=$(run_ctl fcm_kick)
echo "$KICK_OUT" | grep -q "OK:unstopped=1;hb_ok=3/3"

# Test C: toggling vivo_privacy_control OFF re-enables disabled components cleanly
: > "$TMP/ctl.log"
run_ctl set vivo_privacy_control 0 | grep -q "OK:vivo_privacy_control=0"
grep -q "PM enable com.bbk.iqoo.logsystem" "$TMP/ctl.log"
grep -q "PM enable com.vivo.safecenter/.antiphonefraud.AntiPhoneFraudService" "$TMP/ctl.log"

# Test D: set_list sanitizes injection chars and syncs to Settings.Global
: > "$TMP/ctl.log"
run_ctl set_list recents_stealth_pkgs "com.zing.zalo,com.facebook.orca;rm -rf /" | grep -q "OK:list_recents_stealth_pkgs=com.zing.zalo,com.facebook.orcarm-rf"
grep -q "SETTINGS put global o5hf_list_recents_stealth_pkgs com.zing.zalo,com.facebook.orcarm-rf" "$TMP/ctl.log"
if run_ctl set_list bad_list "com.foo" >/dev/null 2>&1; then
  echo "FAIL: invalid list key accepted"; exit 1
fi

# Test E: when gamecube_z9_cn module is active, lock game_touch_pro & game_pic_stability and mirror its config
mkdir -p "$TMP/gc_mod"
printf 'ENABLE_TOUCH_PRO=0\nENABLE_PIC_STABILITY=1\n' > "$TMP/gc.conf"
run_ctl_gc() {
  PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/o5_gc.conf" O5_SYS_CONF_FILE="$TMP/sys/o5_gc.conf" O5_GC_MOD_DIR="$TMP/gc_mod" O5_GC_CONF_FILE="$TMP/gc.conf" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/gc_ctl.log" sh "$MOD/feature_ctl.sh" "$@"
}
GC_ST=$(run_ctl_gc status)
echo "$GC_ST" | grep -q "GC_MOD_PRESENT=1"
echo "$GC_ST" | grep -q "FEAT_game_touch_pro=0"
echo "$GC_ST" | grep -q "FEAT_game_pic_stability=1"
if run_ctl_gc set game_pic_stability 0 >/dev/null 2>&1; then
  echo "FAIL: locked game_pic_stability accepted"; exit 1
fi
: > "$TMP/gc_ctl.log"
run_ctl_gc apply | grep -q "OK:applied"
run_ctl_gc enable_all | grep -q "OK:all_enabled"
! grep -q "picture_stability_opt" "$TMP/gc_ctl.log"
! grep -q "game_para_adjust" "$TMP/gc_ctl.log"

# Test F: migration from v2.x preserves user 1/0 values and initializes new v3.0 keys to 0
cat > "$TMP/mig.conf" <<'EOF'
charge_limit=1
bypass_charge=0
full_aod=1
EOF
MIG_OUT=$(PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/mig.conf" O5_SYS_CONF_FILE="$TMP/sys/mig.conf" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/mig.log" sh "$MOD/feature_ctl.sh" status)
echo "$MIG_OUT" | grep -q "FEAT_charge_limit=1"
echo "$MIG_OUT" | grep -q "FEAT_bypass_charge=0"
echo "$MIG_OUT" | grep -q "FEAT_full_aod=1"
echo "$MIG_OUT" | grep -q "FEAT_fcm_fix=0"
echo "$MIG_OUT" | grep -q "FEAT_disable_flag_secure=0"

# Test G: backup & restore round-trip (preserves toggles & lists, ignores invalid/injected lines, respects GC lock)
run_ctl set multi_audio_focus 1 | grep -q "OK:multi_audio_focus=1"
run_ctl set keep_lockscreen_notif 1 | grep -q "OK:keep_lockscreen_notif=1"
run_ctl set_list flash_notif_pkgs "com.zing.zalo,com.facebook.orca" | grep -q "OK:list_flash_notif_pkgs=com.zing.zalo,com.facebook.orca"
O5_BACKUP_FILE="$TMP/o5_backup.conf" run_ctl backup | grep -q "OK:backup="
[ -f "$TMP/o5_backup.conf" ]
# Inject bogus key & bad value into backup to verify sanitizer ignores them
printf 'bogus_key=1\nflash_notif=invalid\ngame_touch_pro=1\n' >> "$TMP/o5_backup.conf"
run_ctl reset | grep -q "OK:reset"
run_ctl set_list flash_notif_pkgs "" | grep -q "OK:list_flash_notif_pkgs="
O5_BACKUP_FILE="$TMP/o5_backup.conf" run_ctl restore | grep -q "OK:restored="
ST_RESTORED=$(run_ctl status)
echo "$ST_RESTORED" | grep -q "FEAT_multi_audio_focus=1"
echo "$ST_RESTORED" | grep -q "FEAT_keep_lockscreen_notif=1"
echo "$ST_RESTORED" | grep -q "FEAT_flash_notif=0"
echo "$ST_RESTORED" | grep -q "LIST_flash_notif_pkgs=com.zing.zalo,com.facebook.orca"
if O5_BACKUP_FILE="$TMP/nonexistent.conf" run_ctl restore >/dev/null 2>&1; then
  echo "FAIL: restore of missing file should fail"; exit 1
fi

# Test H: reset reverts all & invalid key rejected
: > "$TMP/ctl.log"
run_ctl reset | grep -q "OK:reset"
grep -q "SETPROP persist.sys.dcdiming.en.vivo=0" "$TMP/ctl.log"
grep -q "PM enable com.bbk.iqoo.logsystem" "$TMP/ctl.log"
if run_ctl set bad_key 1 >/dev/null 2>&1; then
  echo "FAIL: invalid key accepted"; exit 1
fi

# 4. Verify build.sh produces valid flashable ZIP containing Companion APK + WebUI + scripts
bash "$ROOT/build.sh" >/dev/null
ZIP="$ROOT/dist/OriginOS5_Hidden_Features_v3.1.0.zip"
[ -f "$ZIP" ]
unzip -l "$ZIP" | grep -q "META-INF/com/google/android/update-binary"
unzip -l "$ZIP" | grep -q "webroot/index.html"
unzip -l "$ZIP" | grep -q "feature_ctl.sh"
unzip -l "$ZIP" | grep -q "late-load.sh"
unzip -l "$ZIP" | grep -q "service.sh"
unzip -l "$ZIP" | grep -q "apk/OriginOS5Companion.apk"
! unzip -l "$ZIP" | grep -q "\.idsig"

echo "ALL v3.1.0 MODULE, COMPANION, DEFAULT-OFF, LIST, BACKUP/RESTORE, GC-SYNC, MIGRATION & WEBUI TESTS PASSED"
