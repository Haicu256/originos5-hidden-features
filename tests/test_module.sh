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

# 2. Check WebUI JavaScript syntax & verify every feature key + listKey + optKey + 4-lang i18n coverage
python3 - "$MOD/webroot/index.html" "$MOD/webroot/i18n.js" "$MOD/feature_ctl.sh" "$TMP/webui.js" <<'PY'
import sys, re, json, subprocess
html = open(sys.argv[1]).read()
i18n_src = open(sys.argv[2]).read()
ctl = open(sys.argv[3]).read()
m = re.search(r"<script>\s*(.*?)</script>", html, re.S)
assert m, "missing inline <script> block"
js = m.group(1)
open(sys.argv[4], "w").write(js)

m_keys = re.search(r'^ALL_KEYS="([^"]+)"', ctl, re.M)
assert m_keys, "missing ALL_KEYS"
ctl_keys = set(m_keys.group(1).split())
ui_keys = re.findall(r'\{\s*key:\s*"([^"]+)"', js)
ui_locs = re.findall(r'loc:\s*"([^"]+)"', js)

assert len(ui_keys) == len(set(ui_keys)), "Duplicate UI keys!"
assert set(ui_keys) == ctl_keys, f"Key mismatch! only_ctl={ctl_keys - set(ui_keys)} only_ui={set(ui_keys) - ctl_keys}"
assert len(ui_keys) == 73, f"Expected 73 keys, got {len(ui_keys)}"
assert len(ui_locs) == 73, f"Expected 73 loc entries, got {len(ui_locs)}"
assert "fcm_gms_direct_hook" not in ctl_keys, "fcm_gms_direct_hook must be removed"
assert "island_only_no_banner" not in ctl_keys, "island_only_no_banner must be merged into headsup_block"
assert "force_hdr_boost" not in ctl_keys, "force_hdr_boost must be removed (no-op on SDR)"

m_lists = re.search(r'^LIST_KEYS="([^"]+)"', ctl, re.M)
assert m_lists, "missing LIST_KEYS"
ctl_lists = set(m_lists.group(1).split())
ui_lists = set(re.findall(r'listKey:\s*"([^"]+)"', js))
assert ui_lists == ctl_lists, f"List mismatch! ctl={ctl_lists} ui={ui_lists}"
assert len(ctl_lists) == 12, f"Expected 12 list keys, got {len(ctl_lists)}"

m_opts = re.search(r'^OPT_KEYS="([^"]+)"', ctl, re.M)
assert m_opts, "missing OPT_KEYS"
ctl_opts = set(m_opts.group(1).split())
assert len(ctl_opts) == 16, f"Expected 16 opt keys, got {len(ctl_opts)}"
assert "headsup_mode" in ctl_opts, "headsup_mode missing from OPT_KEYS"
assert "bg_retention_mode" in ctl_opts, "bg_retention_mode missing from OPT_KEYS"
assert "hbm_mode" in ctl_opts, "hbm_mode missing from OPT_KEYS"
assert "hbm_level" in ctl_opts, "hbm_level missing from OPT_KEYS"

assert "Khóa nút gạt do cài module gamecube_z9(CN)" in i18n_src, "missing lock reason string in i18n"
assert "btnRecommended" not in html, "btnRecommended should be removed"
assert '<script src="i18n.js"></script>' in html, "missing i18n.js script include"

# Verify 100% 4-language (vi/en/ru/zh) coverage via Node if available
cat_ids = re.findall(r'^\s*id:\s*"([^"]+)",\s*\n\s*icon:', js, re.M)
sec_ids = re.findall(r'^\s*id:\s*"([^"]+)",\s*\n\s*title:', js, re.M)
assert len(cat_ids) == 10, f"Expected 10 categories, got {len(cat_ids)}"
assert len(sec_ids) == 15, f"Expected 15 sections, got {len(sec_ids)}"

check_js = f"""
const window = {{}};
{i18n_src}
const I = window.O5_I18N;
const uiVi = Object.keys(I.UI.vi);
const phRe = /\\{{[a-zA-Z0-9_]+\\}}/g;
for (const l of ['en','ru','zh','zh-TW']) {{
  const missingUi = uiVi.filter(k => typeof I.UI[l][k] !== 'string' || !I.UI[l][k]);
  if (missingUi.length) throw new Error(l + ' missing UI keys: ' + missingUi.join(','));
  for (const uk of uiVi) {{
    const pVi = (I.UI.vi[uk].match(phRe) || []).sort().join(',');
    const pL = (I.UI[l][uk].match(phRe) || []).sort().join(',');
    if (pVi !== pL) throw new Error(l + ' UI placeholder mismatch on ' + uk + ': ' + pVi + ' vs ' + pL);
  }}
  for (const cid of {json.dumps(cat_ids)}) {{
    const c = I.CATS[l][cid];
    if (!c || !c.title || !c.brief) throw new Error(l + ' missing CAT: ' + cid);
  }}
  for (const sid of {json.dumps(sec_ids)}) {{
    if (!I.SECS[l][sid]) throw new Error(l + ' missing SEC: ' + sid);
  }}
  for (const fk of {json.dumps(ui_keys)}) {{
    const f = I.FEATS[l][fk];
    if (!f || !f.name || !f.short || !f.desc || !f.loc) throw new Error(l + ' missing FEAT: ' + fk);
  }}
  const blob = JSON.stringify({{ ui: I.UI[l], cats: I.CATS[l], secs: I.SECS[l], feats: I.FEATS[l] }});
  if (blob.includes('Zalo')) throw new Error(l + ' should use localized app examples instead of Zalo');
}}
if (!I.UI.ru.optHeadsupHint.includes('Выбрать приложения')) throw new Error('ru optHeadsupHint missing second clause');
console.log('I18N_5LANG_OK: vi/en/ru/zh/zh-TW 100% coverage for 73 feats, 10 cats, 15 secs, ' + uiVi.length + ' UI strings');
"""
res = subprocess.run(["node"], input=check_js, capture_output=True, text=True)
assert res.returncode == 0, f"i18n check failed: {res.stderr}"
print(res.stdout.strip())
PY
if command -v node >/dev/null 2>&1; then
  node --check "$MOD/webroot/i18n.js"
  node --check "$TMP/webui.js"
fi

# 3. Mock environment for feature_ctl.sh
mkdir -p "$TMP/bin" "$TMP/sys" "$TMP/cms"
printf '0' > "$TMP/cms/disable_charge"
printf '100' > "$TMP/cms/keep_chg_soc"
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
  persist.sys.locale) echo "vi-VN" ;;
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
  PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/o5.conf" O5_SYS_CONF_FILE="$TMP/sys/o5hf.conf" O5_CMS_DIR="$TMP/cms" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_GC_CONF_FILE="$TMP/no_gc.conf" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/ctl.log" sh "$MOD/feature_ctl.sh" "$@"
}

# Test A: fresh install defaults ALL 71 keys to OFF (0) and syncs Settings.Global + sys mirror + locale + opts
: > "$TMP/ctl.log"
run_ctl apply | grep -q "OK:applied"
STATUS_DEF=$(run_ctl status)
echo "$STATUS_DEF" | grep -q "GC_MOD_PRESENT=0"
echo "$STATUS_DEF" | grep -q "COMPANION_INSTALLED=1"
echo "$STATUS_DEF" | grep -q "SYSTEM_LOCALE=vi-VN"
echo "$STATUS_DEF" | grep -q "BYPASS_NODE_OK=1"
echo "$STATUS_DEF" | grep -q "OPT_ui_lang=auto"
echo "$STATUS_DEF" | grep -q "OPT_bypass_target_pct=85"
echo "$STATUS_DEF" | grep -q "OPT_headsup_mode=island_only"
echo "$STATUS_DEF" | grep -q "OPT_bg_retention_mode=all"
echo "$STATUS_DEF" | grep -q "OPT_hbm_mode=slider_85_100"
echo "$STATUS_DEF" | grep -q "OPT_hbm_level=6"
if echo "$STATUS_DEF" | grep -q "^FEAT_.*=1$"; then
  echo "FAIL: fresh install should default ALL features to 0"; exit 1
fi
[ "$(echo "$STATUS_DEF" | grep -c '^FEAT_.*=0$')" -eq 73 ]
[ "$(echo "$STATUS_DEF" | grep -c '^OPT_')" -eq 16 ]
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

# Test B2: set_opt validation & auto_bypass_charge hardware safety reset
run_ctl set_opt ui_lang ru | grep -q "OK:opt_ui_lang=ru"
run_ctl set_opt bypass_target_pct 90 | grep -q "OK:opt_bypass_target_pct=90"
run_ctl set_opt sb_dt_left_action flashlight | grep -q "OK:opt_sb_dt_left_action=flashlight"
run_ctl set_opt pin_auto_shuffle_ms 2000 | grep -q "OK:opt_pin_auto_shuffle_ms=2000"
run_ctl set_opt headsup_mode per_app | grep -q "OK:opt_headsup_mode=per_app"
run_ctl set_opt headsup_mode both | grep -q "OK:opt_headsup_mode=both"
run_ctl set_opt headsup_mode island_only | grep -q "OK:opt_headsup_mode=island_only"
if run_ctl set_opt headsup_mode bogus >/dev/null 2>&1; then
  echo "FAIL: invalid headsup_mode accepted"; exit 1
fi
run_ctl set_opt bg_retention_mode recents_only | grep -q "OK:opt_bg_retention_mode=recents_only"
run_ctl set_opt bg_retention_mode recents_plus_list | grep -q "OK:opt_bg_retention_mode=recents_plus_list"
run_ctl set_opt bg_retention_mode all | grep -q "OK:opt_bg_retention_mode=all"
if run_ctl set_opt bg_retention_mode bogus >/dev/null 2>&1; then
  echo "FAIL: invalid bg_retention_mode accepted"; exit 1
fi
if run_ctl set_opt ui_lang jp >/dev/null 2>&1; then
  echo "FAIL: invalid ui_lang accepted"; exit 1
fi
if run_ctl set_opt bypass_target_pct 10 >/dev/null 2>&1; then
  echo "FAIL: out-of-range bypass_target_pct accepted"; exit 1
fi
printf '1' > "$TMP/cms/disable_charge"
printf '15' > "$TMP/cms/keep_chg_soc"
run_ctl set auto_bypass_charge 0 | grep -q "OK:auto_bypass_charge=0"
[ "$(cat "$TMP/cms/disable_charge")" = "0" ]
[ "$(cat "$TMP/cms/keep_chg_soc")" = "100" ]
printf '1' > "$TMP/cms/disable_charge"
: > "$TMP/ctl.log"
run_ctl set bypass_charge 0 | grep -q "OK:bypass_charge=0"
grep -q "SETPROP sys.vivo.disable_charge=0" "$TMP/ctl.log"
[ "$(cat "$TMP/cms/disable_charge")" = "0" ]
# Regression: bulk `apply` with auto_bypass_charge=0 must NOT clobber active stock bypass_charge or charge_limit nodes
run_ctl set charge_limit 1 | grep -q "OK:charge_limit=1"
run_ctl set bypass_charge 1 | grep -q "OK:bypass_charge=1"
printf '1' > "$TMP/cms/disable_charge"
printf '80' > "$TMP/cms/keep_chg_soc"
run_ctl apply | grep -q "OK:applied"
[ "$(cat "$TMP/cms/disable_charge")" = "1" ]
[ "$(cat "$TMP/cms/keep_chg_soc")" = "80" ]
run_ctl set bypass_charge 0 | grep -q "OK:bypass_charge=0"
run_ctl set charge_limit 0 | grep -q "OK:charge_limit=0"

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

# Test F: migration from v2.x & legacy island_only_no_banner preserves user 1/0 values
cat > "$TMP/mig.conf" <<'EOF'
charge_limit=1
bypass_charge=0
full_aod=1
island_only_no_banner=1
headsup_block=0
EOF
MIG_OUT=$(PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/mig.conf" O5_SYS_CONF_FILE="$TMP/sys/mig.conf" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/mig.log" sh "$MOD/feature_ctl.sh" status)
echo "$MIG_OUT" | grep -q "FEAT_charge_limit=1"
echo "$MIG_OUT" | grep -q "FEAT_bypass_charge=0"
echo "$MIG_OUT" | grep -q "FEAT_full_aod=1"
echo "$MIG_OUT" | grep -q "FEAT_fcm_fix=0"
echo "$MIG_OUT" | grep -q "FEAT_disable_flag_secure=0"
echo "$MIG_OUT" | grep -q "FEAT_headsup_block=1"
echo "$MIG_OUT" | grep -q "OPT_headsup_mode=island_only"
! grep -q "^island_only_no_banner=" "$TMP/mig.conf"

cat > "$TMP/mig_both.conf" <<'EOF'
island_only_no_banner=1
headsup_block=1
EOF
MIG_BOTH_OUT=$(PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/mig_both.conf" O5_SYS_CONF_FILE="$TMP/sys/mig_both.conf" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/mig_both.log" sh "$MOD/feature_ctl.sh" status)
echo "$MIG_BOTH_OUT" | grep -q "FEAT_headsup_block=1"
echo "$MIG_BOTH_OUT" | grep -q "OPT_headsup_mode=both"
! grep -q "^island_only_no_banner=" "$TMP/mig_both.conf"

# Test G: backup & restore round-trip (preserves toggles, lists & opts, ignores invalid lines)
run_ctl set multi_audio_focus 1 | grep -q "OK:multi_audio_focus=1"
run_ctl set keep_lockscreen_notif 1 | grep -q "OK:keep_lockscreen_notif=1"
run_ctl set_list flash_notif_pkgs "com.zing.zalo,com.facebook.orca" | grep -q "OK:list_flash_notif_pkgs=com.zing.zalo,com.facebook.orca"
run_ctl set_opt ai_btn_action wifi | grep -q "OK:opt_ai_btn_action=wifi"
O5_BACKUP_FILE="$TMP/o5_backup.conf" run_ctl backup | grep -q "OK:backup="
[ -f "$TMP/o5_backup.conf" ]
# Inject bogus key & bad value into backup to verify sanitizer ignores them
printf 'bogus_key=1\nflash_notif=invalid\ngame_touch_pro=1\nopt_ui_lang=invalid\n' >> "$TMP/o5_backup.conf"
run_ctl reset | grep -q "OK:reset"
run_ctl set_list flash_notif_pkgs "" | grep -q "OK:list_flash_notif_pkgs="
run_ctl set_opt ai_btn_action notif_history | grep -q "OK:opt_ai_btn_action=notif_history"
O5_BACKUP_FILE="$TMP/o5_backup.conf" run_ctl restore | grep -q "OK:restored="
ST_RESTORED=$(run_ctl status)
echo "$ST_RESTORED" | grep -q "FEAT_multi_audio_focus=1"
echo "$ST_RESTORED" | grep -q "FEAT_keep_lockscreen_notif=1"
echo "$ST_RESTORED" | grep -q "FEAT_flash_notif=0"
echo "$ST_RESTORED" | grep -q "LIST_flash_notif_pkgs=com.zing.zalo,com.facebook.orca"
echo "$ST_RESTORED" | grep -q "OPT_ai_btn_action=wifi"
echo "$ST_RESTORED" | grep -q "OPT_ui_lang=ru"
if O5_BACKUP_FILE="$TMP/nonexistent.conf" run_ctl restore >/dev/null 2>&1; then
  echo "FAIL: restore of missing file should fail"; exit 1
fi

# Test H2: unified headsup_block + headsup_mode, musicwidgetmix POST_NOTIFICATIONS auto-grant, & ZN_DENYLIST_ENFORCE detection
: > "$TMP/ctl.log"
run_ctl set headsup_block 1 | grep -q "OK:headsup_block=1"
run_ctl set_opt headsup_mode both | grep -q "OK:opt_headsup_mode=both"
grep -q "SETTINGS put global o5hf_cfg_v3 .*headsup_block=1" "$TMP/ctl.log"
grep -q "SETTINGS put global o5hf_cfg_v3 .*opt_headsup_mode=both" "$TMP/ctl.log"
run_ctl set island_music 1 | grep -q "OK:island_music=1"
grep -q "PM grant com.vivo.musicwidgetmix android.permission.POST_NOTIFICATIONS" "$TMP/ctl.log"
printf '1' > "$TMP/zn_deny_on"
O5_ZN_DENY_FILE="$TMP/zn_deny_on" run_ctl status | grep -q "ZN_DENYLIST_ENFORCE=1"
printf '0' > "$TMP/zn_deny_off"
O5_ZN_DENY_FILE="$TMP/zn_deny_off" run_ctl status | grep -q "ZN_DENYLIST_ENFORCE=0"

# Test H3: bg_app_retention (incl. lmkd_native tuning + revert) & aosp_cached_freezer toggles + lists
: > "$TMP/ctl.log"
run_ctl set bg_app_retention 1 | grep -q "OK:bg_app_retention=1"
grep -q "SETTINGS put global o5hf_cfg_v3 .*bg_app_retention=1" "$TMP/ctl.log"
grep -q "CMD device_config put lmkd_native psi_partial_stall_ms 150" "$TMP/ctl.log"
grep -q "CMD device_config put lmkd_native psi_complete_stall_ms 1000" "$TMP/ctl.log"
grep -q "CMD device_config put lmkd_native swap_free_low_percentage 10" "$TMP/ctl.log"
grep -q "CMD device_config put lmkd_native kill_heaviest_task false" "$TMP/ctl.log"
grep -q "SETPROP lmkd.reinit=1" "$TMP/ctl.log"
run_ctl set_list bg_retention_pkgs "com.google.android.youtube,com.facebook.orca" | grep -q "OK:list_bg_retention_pkgs=com.google.android.youtube,com.facebook.orca"
grep -q "SETTINGS put global o5hf_list_bg_retention_pkgs com.google.android.youtube,com.facebook.orca" "$TMP/ctl.log"
: > "$TMP/ctl.log"
run_ctl set bg_app_retention 0 | grep -q "OK:bg_app_retention=0"
grep -q "CMD device_config delete lmkd_native psi_partial_stall_ms" "$TMP/ctl.log"
grep -q "CMD device_config delete lmkd_native kill_heaviest_task" "$TMP/ctl.log"
grep -q "SETPROP lmkd.reinit=1" "$TMP/ctl.log"
run_ctl set aosp_cached_freezer 1 | grep -q "OK:aosp_cached_freezer=1"
grep -q "SETTINGS put global cached_apps_freezer enabled" "$TMP/ctl.log"
run_ctl set_list freezer_exempt_pkgs "com.zing.zalo,com.cloudflare.onedotonedotonedotone" | grep -q "OK:list_freezer_exempt_pkgs=com.zing.zalo,com.cloudflare.onedotonedotonedotone"
grep -q "SETTINGS put global o5hf_list_freezer_exempt_pkgs com.zing.zalo,com.cloudflare.onedotonedotonedotone" "$TMP/ctl.log"
run_ctl set aosp_cached_freezer 0 | grep -q "OK:aosp_cached_freezer=0"
grep -q "SETTINGS put global cached_apps_freezer device_default" "$TMP/ctl.log"

# Test H: reset reverts all & invalid key rejected
: > "$TMP/ctl.log"
run_ctl reset | grep -q "OK:reset"
grep -q "SETPROP persist.sys.dcdiming.en.vivo=0" "$TMP/ctl.log"
grep -q "PM enable com.bbk.iqoo.logsystem" "$TMP/ctl.log"
if run_ctl set bad_key 1 >/dev/null 2>&1; then
  echo "FAIL: invalid key accepted"; exit 1
fi

# 4. Verify build.sh produces valid flashable ZIP containing Companion APK + WebUI + i18n + scripts
bash "$ROOT/build.sh" >/dev/null
ZIP="$ROOT/dist/OriginOS5_Hidden_Features_v3.2.1.zip"
[ -f "$ZIP" ]
unzip -l "$ZIP" | grep -q "META-INF/com/google/android/update-binary"
unzip -l "$ZIP" | grep -q "webroot/index.html"
unzip -l "$ZIP" | grep -q "webroot/i18n.js"
unzip -l "$ZIP" | grep -q "feature_ctl.sh"
unzip -l "$ZIP" | grep -q "late-load.sh"
unzip -l "$ZIP" | grep -q "service.sh"
unzip -l "$ZIP" | grep -q "apk/OriginOS5Companion.apk"
! unzip -l "$ZIP" | grep -q "\.idsig"

grep -q 'ActivityTaskSupervisor' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/FcmAndKeepAliveHooks.java"
grep -q 'cleanUpRemovedTask' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/FcmAndKeepAliveHooks.java"
grep -q 'forceStopPackageWithMode' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/FcmAndKeepAliveHooks.java"
grep -q 'killBackgroundProcesses' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/FcmAndKeepAliveHooks.java"
grep -q 'SensitiveContentPackages' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/SystemSecurityHooks.java"
grep -q 'notifyScreenshotListeners' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/SystemSecurityHooks.java"
grep -q 'Collections.emptyList()' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/SystemSecurityHooks.java"
grep -q 'handleScheduleNonStrongBiometricIdleTimeout' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/SystemSecurityHooks.java"
grep -q '/data/system/o5hf_active' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/HookEntry.java"
grep -q '/data/system/o5hf_active' "$MOD/uninstall.sh"

# Test PID-verified heartbeat in feature_ctl.sh (immune to logd crash)
cat > "$TMP/bin/pidof" <<'EOF'
#!/bin/sh
[ "$1" = "system_server" ] && echo "${MOCK_SS_PID:-23523}"
EOF
cat > "$TMP/bin/logcat" <<'EOF'
#!/bin/sh
exit 0
EOF
chmod +x "$TMP/bin/pidof" "$TMP/bin/logcat"
printf 'pid=23523\nhooks=105\nts=1798123928028\n' > "$TMP/sys/o5hf_active"
ST_HB=$(PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/o5.conf" O5_SYS_CONF_FILE="$TMP/sys/o5hf.conf" O5_ACTIVE_FILE="$TMP/sys/o5hf_active" O5_CMS_DIR="$TMP/cms" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_GC_CONF_FILE="$TMP/no_gc.conf" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/ctl.log" MOCK_SS_PID=23523 sh "$MOD/feature_ctl.sh" status)
echo "$ST_HB" | grep -q "COMPANION_LSP_ACTIVE=1"
echo "$ST_HB" | grep -q "COMPANION_HOOKS=105"
ST_STALE=$(PATH="$TMP/bin:$PATH" O5_CONF_FILE="$TMP/o5.conf" O5_SYS_CONF_FILE="$TMP/sys/o5hf.conf" O5_ACTIVE_FILE="$TMP/sys/o5hf_active" O5_CMS_DIR="$TMP/cms" O5_GC_MOD_DIR="$TMP/no_gc_mod" O5_GC_CONF_FILE="$TMP/no_gc.conf" O5_RESETPROP_BIN="$TMP/mock_resetprop" MOCK_LOG="$TMP/ctl.log" MOCK_SS_PID=99999 sh "$MOD/feature_ctl.sh" status)
echo "$ST_STALE" | grep -q "COMPANION_LSP_ACTIVE=0"

# Test Force HBM (slider_85_100 default vs always_on + hbm_level + vivo_max_hbm_limit=-1)
run_ctl set_opt hbm_mode slider_max | grep -q "OK:opt_hbm_mode=slider_max"
run_ctl set_opt hbm_mode always_on | grep -q "OK:opt_hbm_mode=always_on"
run_ctl set_opt hbm_mode slider_85_100 | grep -q "OK:opt_hbm_mode=slider_85_100"
if run_ctl set_opt hbm_mode bogus >/dev/null 2>&1; then
  echo "FAIL: invalid hbm_mode accepted"; exit 1
fi
run_ctl set_opt hbm_level 4 | grep -q "OK:opt_hbm_level=4"
if run_ctl set_opt hbm_level 9 >/dev/null 2>&1; then
  echo "FAIL: invalid hbm_level accepted"; exit 1
fi
: > "$TMP/ctl.log"
run_ctl set force_hbm_boost 1 | grep -q "OK:force_hbm_boost=1"
grep -q "SETTINGS put system vivo_max_hbm_limit -1" "$TMP/ctl.log"
grep -q "SETTINGS put system vivo_hbm_level 0" "$TMP/ctl.log"
: > "$TMP/ctl.log"
run_ctl set_opt hbm_mode always_on | grep -q "OK:opt_hbm_mode=always_on"
grep -q "SETTINGS put system vivo_hbm_level 4" "$TMP/ctl.log"
run_ctl set_opt hbm_level 6 | grep -q "OK:opt_hbm_level=6"
grep -q "SETTINGS put system vivo_hbm_level 6" "$TMP/ctl.log"
run_ctl set_opt hbm_mode slider_85_100 | grep -q "OK:opt_hbm_mode=slider_85_100"
: > "$TMP/ctl.log"
run_ctl set force_hbm_boost 0 | grep -q "OK:force_hbm_boost=0"
grep -q "SETTINGS put system vivo_hbm_level 0" "$TMP/ctl.log"
grep -q "SETTINGS put system vivo_max_hbm_limit -1" "$TMP/ctl.log"

grep -q 'VivoSreDisplayPolicy' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/DisplayBoostHooks.java"
grep -q 'isMaxHbmLimitActivated' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/DisplayBoostHooks.java"
grep -q '"onHbmLevelChanged", Integer.valueOf(0)' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/DisplayBoostHooks.java"
grep -q 'isAlarmTimeLimitActivated' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/DisplayBoostHooks.java"
grep -q 'SAFE_BATT_TEMP_DECI_C = 450' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/DisplayBoostHooks.java"
grep -q 'VivoQsSeekBar' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/HbmSliderVisualHooks.java"
grep -q 'CfgRefreshObserver' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/HbmSliderVisualHooks.java"
grep -q 'HbmSliderVisualHooks' "$ROOT/lsp_src/java/com/haicu256/originos5/companion/hooks/SystemUiHooks.java"

echo "ALL v3.2.1 MODULE, COMPANION, 73-KEY DEFAULT-OFF, 10-CAT, 5-LANG I18N, OPT, BACKUP/RESTORE, GC-SYNC & WEBUI TESTS PASSED"
