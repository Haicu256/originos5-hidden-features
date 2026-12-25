#!/system/bin/sh
# OriginOS 5 Hidden Features Unlock — Single-source-of-truth controller (v3.2.1 Hybrid)
# 73 toggles across 10 native categories + 12 per-app lists + 16 options (all toggles default OFF, 0% GMS hook) + 5-lang i18n + Backup/Restore + FCM Diag/Kick.
# Auto-defers game_touch_pro & game_pic_stability to gamecube_z9_cn.

MODDIR="${0%/*}"
CONF="${O5_CONF_FILE:-/data/adb/originos5_hidden_features.conf}"
SYS_CONF="${O5_SYS_CONF_FILE:-/data/system/o5hf.conf}"
ACTIVE_FILE="${O5_ACTIVE_FILE:-/data/system/o5hf_active}"
BACKUP_FILE="${O5_BACKUP_FILE:-/sdcard/Download/OriginOS5_Hidden_Features_backup.conf}"
GC_MOD_DIR="${O5_GC_MOD_DIR:-/data/adb/modules/gamecube_z9_cn}"
GC_CONF_FILE="${O5_GC_CONF_FILE:-/data/adb/gamecube_z9.conf}"
CMS_DIR="${O5_CMS_DIR:-/sys/class/cms_class}"
COMPANION_PKG="com.haicu256.originos5.companion"
COMPANION_APK="$MODDIR/apk/OriginOS5Companion.apk"

ALL_KEYS="charge_limit bypass_charge disable_charge auto_bypass_charge fps_144 per_app_hz full_aod aod_music aod_notif_all_apps dc_dimming five_level_zoom disable_hdr_boost force_hbm_boost game_touch_pro game_pic_stability camera_tws_mic camera_p3 camera_zeiss camera_pro_raw low_latency_audio airpods_support multi_audio_focus multi_audio_no_duck island_all_apps island_music island_spring_os7 multi_freeform multi_freeform_mini_grid force_freeform_all status_bar_double_tap ai_button_custom clipboard_overlay wifi_flow_info fcm_fix fcm_force_stop_wake fcm_keep_notif fcm_low_battery_standby fcm_gms_heartbeat fcm_block_vivo_gms_intercept notif_unfreeze_socket disable_sleep_standby recents_stealth bg_app_retention aosp_cached_freezer keep_accessibility compact_call_banner universal_badge sys_notif_unlock fix_chat_bubbles disable_bg_net_restrict headsup_block keep_lockscreen_notif flash_notif flash_notif_screen_on ota_block ota_block_notifs installer_clean_aosp installer_skip_security installer_skip_local domestic_block_prompts hide_dev_mode disable_flag_secure block_silent_reboot strongauth_72h random_pin_pad multiwindow_force multiwindow_anim app_share extreme_perf circle_to_search vivo_privacy_control unlock_third_launcher unlock_cn_gms"
RO_KEYS="fps_144 per_app_hz full_aod game_touch_pro airpods_support ota_block"
LIST_KEYS="music_island_pkgs island_allow_pkgs fcm_allow_pkgs notif_socket_pkgs aod_notif_pkgs recents_stealth_pkgs bg_retention_pkgs freezer_exempt_pkgs keep_a11y_pkgs headsup_block_pkgs multi_audio_pkgs flash_notif_pkgs"
OPT_KEYS="ui_lang sb_dt_left_action sb_dt_right_action sb_dt_left_pkg sb_dt_right_pkg ai_btn_action ai_btn_pkg bypass_target_pct bypass_resume_delta bypass_cutoff_mode pin_shuffle_wrong pin_auto_shuffle_ms headsup_mode bg_retention_mode hbm_mode hbm_level"
DEFAULT_MUSIC_LIST="com.google.android.youtube,com.google.android.apps.youtube.music,app.revanced.android.youtube,app.rvx.android.youtube,app.revanced.android.apps.youtube.music,app.morphe.android.youtube,app.morphe.android.apps.youtube.music,com.spotify.music,com.apple.android.music,com.soundcloud.android,com.zing.mp3,com.nct.mp3,ht.nct,com.miui.player,com.maxmpz.audioplayer,org.videolan.vlc"
DEFAULT_AOD_NOTIF_BASE="com.android.contacts;com.android.gm;com.android.mms;com.tencent.mm;"
DEFAULT_CHAT_CHECK_PKGS="com.zing.zalo com.facebook.orca com.facebook.katana org.telegram.messenger com.whatsapp com.discord com.google.android.gm"

run_resetprop() {
  if [ -n "${O5_RESETPROP_BIN:-}" ] && [ -x "$O5_RESETPROP_BIN" ]; then
    "$O5_RESETPROP_BIN" "$@"
    return $?
  fi
  for _rk in /data/adb/ksu/bin/ksud /data/adb/ksud; do
    if [ -x "$_rk" ]; then
      "$_rk" resetprop "$@"
      return $?
    fi
  done
  if command -v ksud >/dev/null 2>&1; then
    ksud resetprop "$@"
    return $?
  fi
  if command -v resetprop >/dev/null 2>&1; then
    resetprop "$@"
    return $?
  fi
  return 0
}

run_setprop() {
  setprop "$1" "$2" 2>/dev/null || run_resetprop "$1" "$2" 2>/dev/null || true
}

run_settings() {
  settings "$@" 2>/dev/null || true
}

run_pm() {
  pm "$@" 2>/dev/null || true
}

gc_mod_active() {
  [ -d "$GC_MOD_DIR" ] && [ ! -f "$GC_MOD_DIR/disable" ] && [ ! -f "$GC_MOD_DIR/remove" ]
}

gc_get_val() {
  _gk="$1"
  _gdef="$2"
  if [ -f "$GC_CONF_FILE" ]; then
    _gv2=$(grep "^${_gk}=" "$GC_CONF_FILE" 2>/dev/null | tail -n 1 | cut -d= -f2)
    if [ "$_gv2" = "0" ] || [ "$_gv2" = "1" ]; then
      echo "$_gv2"
      return 0
    fi
  fi
  echo "$_gdef"
}

is_gc_locked_key() {
  gc_mod_active || return 1
  case "$1" in
    game_touch_pro|game_pic_stability) return 0 ;;
    *) return 1 ;;
  esac
}

default_val_of() {
  echo "0"
}

default_list_of() {
  case "$1" in
    music_island_pkgs) echo "$DEFAULT_MUSIC_LIST" ;;
    *) echo "" ;;
  esac
}

default_opt_of() {
  case "$1" in
    ui_lang) echo "auto" ;;
    sb_dt_left_action) echo "sleep" ;;
    sb_dt_right_action) echo "screenshot" ;;
    ai_btn_action) echo "notif_history" ;;
    bypass_target_pct) echo "85" ;;
    bypass_resume_delta) echo "3" ;;
    bypass_cutoff_mode) echo "direct_drive" ;;
    pin_shuffle_wrong) echo "0" ;;
    pin_auto_shuffle_ms) echo "0" ;;
    headsup_mode) echo "island_only" ;;
    bg_retention_mode) echo "all" ;;
    hbm_mode) echo "slider_85_100" ;;
    hbm_level) echo "6" ;;
    *) echo "" ;;
  esac
}

is_valid_opt_key() {
  for _ok in $OPT_KEYS; do
    [ "$_ok" = "$1" ] && return 0
  done
  return 1
}

validate_opt_val() {
  _vok="$1"
  _vov="$2"
  case "$_vok" in
    ui_lang)
      case "$_vov" in auto|vi|en|ru|zh|zh-TW) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    sb_dt_left_action|sb_dt_right_action)
      case "$_vov" in sleep|screenshot|screen_record|flashlight|launch_app|none) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    ai_btn_action)
      case "$_vov" in notif_history|settings|wifi|bluetooth|apps|dev_options|battery|custom_app) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    bypass_target_pct)
      case "$_vov" in *[!0-9]*|'') return 1 ;; esac
      [ "$_vov" -ge 20 ] && [ "$_vov" -le 100 ] && { echo "$_vov"; return 0; }
      return 1 ;;
    bypass_resume_delta)
      case "$_vov" in *[!0-9]*|'') return 1 ;; esac
      [ "$_vov" -ge 1 ] && [ "$_vov" -le 10 ] && { echo "$_vov"; return 0; }
      return 1 ;;
    bypass_cutoff_mode)
      case "$_vov" in direct_drive|input_suspend) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    pin_shuffle_wrong)
      case "$_vov" in 0|1) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    pin_auto_shuffle_ms)
      case "$_vov" in 0|1000|1500|2000|2500|3000) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    headsup_mode)
      case "$_vov" in island_only|per_app|both) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    bg_retention_mode)
      case "$_vov" in all|recents_only|recents_plus_list) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    hbm_mode)
      case "$_vov" in slider_85_100|slider_max|always_on) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    hbm_level)
      case "$_vov" in 1|2|3|4|5|6) echo "$_vov"; return 0 ;; *) return 1 ;; esac ;;
    sb_dt_left_pkg|sb_dt_right_pkg|ai_btn_pkg)
      printf '%s' "$_vov" | tr -cd 'a-zA-Z0-9._/$:-'
      echo ""
      return 0 ;;
    *) return 1 ;;
  esac
}

legacy_parent_of() {
  case "$1" in
    disable_charge) echo "bypass_charge" ;;
    fps_144|per_app_hz) echo "refresh_144_custom" ;;
    aod_music) echo "full_aod" ;;
    game_touch_pro) echo "game_pro" ;;
    camera_tws_mic|camera_p3) echo "camera_pro" ;;
    airpods_support) echo "low_latency_audio" ;;
    multiwindow_force|multiwindow_anim) echo "multiwindow_pro" ;;
    app_share|extreme_perf) echo "app_share_extreme" ;;
    *) echo "" ;;
  esac
}

_CONF_ENSURED=0
_CONF_LOADED=0

ensure_conf() {
  [ "$_CONF_ENSURED" = "1" ] && [ -f "$CONF" ] && return 0
  if [ ! -f "$CONF" ]; then
    mkdir -p "$(dirname "$CONF")" 2>/dev/null || true
    : > "$CONF"
    for _ek in $ALL_KEYS; do
      echo "${_ek}=$(default_val_of "$_ek")" >> "$CONF"
    done
    for _lk in $LIST_KEYS; do
      echo "list_${_lk}=$(default_list_of "$_lk")" >> "$CONF"
    done
    for _ok in $OPT_KEYS; do
      echo "opt_${_ok}=$(default_opt_of "$_ok")" >> "$CONF"
    done
  else
    _existing="
$(cut -d= -f1 "$CONF" 2>/dev/null)
"
    _migrated=0
    for _ek in $ALL_KEYS; do
      case "$_existing" in
        *"
${_ek}
"*) ;;
        *)
          _def=$(default_val_of "$_ek")
          _lp=$(legacy_parent_of "$_ek")
          if [ -n "$_lp" ]; then
            _lv=$(grep "^${_lp}=" "$CONF" 2>/dev/null | tail -n 1 | cut -d= -f2)
            [ "$_lv" = "0" ] && _def="0"
          fi
          echo "${_ek}=${_def}" >> "$CONF"
          _migrated=1
          ;;
      esac
    done
    for _lk in $LIST_KEYS; do
      case "$_existing" in
        *"
list_${_lk}
"*) ;;
        *)
          echo "list_${_lk}=$(default_list_of "$_lk")" >> "$CONF"
          ;;
      esac
    done
    for _ok in $OPT_KEYS; do
      case "$_existing" in
        *"
opt_${_ok}
"*) ;;
        *)
          echo "opt_${_ok}=$(default_opt_of "$_ok")" >> "$CONF"
          ;;
      esac
    done
    # Migrate legacy island_only_no_banner=1 into unified headsup_block + opt_headsup_mode
    _leg_iob=$(grep '^island_only_no_banner=' "$CONF" 2>/dev/null | tail -n 1 | cut -d= -f2)
    if [ "$_leg_iob" = "1" ]; then
      _cur_hb=$(grep '^headsup_block=' "$CONF" 2>/dev/null | tail -n 1 | cut -d= -f2)
      _mig_hm="island_only"
      [ "$_cur_hb" = "1" ] && _mig_hm="both"
      _htmp="${CONF}.hmig.$$"
      grep -Ev '^(headsup_block|opt_headsup_mode|island_only_no_banner)=' "$CONF" 2>/dev/null > "$_htmp" || true
      echo "headsup_block=1" >> "$_htmp"
      echo "opt_headsup_mode=${_mig_hm}" >> "$_htmp"
      mv "$_htmp" "$CONF"
      _migrated=1
    fi
    if [ "$_migrated" = "1" ] || grep -Eq '^(refresh_144_custom|game_pro|camera_pro|multiwindow_pro|app_share_extreme|usb_wet_guard|status_bar_lunar|fcm_gms_direct_hook|island_only_no_banner)=' "$CONF" 2>/dev/null; then
      _mtmp="${CONF}.mig.$$"
      grep -Ev '^(refresh_144_custom|game_pro|camera_pro|multiwindow_pro|app_share_extreme|usb_wet_guard|status_bar_lunar|fcm_gms_direct_hook|island_only_no_banner)=' "$CONF" 2>/dev/null > "$_mtmp" || true
      mv "$_mtmp" "$CONF"
    fi
  fi
  _CONF_ENSURED=1
}

load_conf_cache() {
  ensure_conf
  [ "$_CONF_LOADED" = "1" ] && return 0
  while IFS='=' read -r _ck _cv; do
    case "$_ck" in
      ''|'#'*|*[!a-zA-Z0-9_]*) continue ;;
    esac
    eval "_CFG_${_ck}=\"\$_cv\""
  done < "$CONF"
  _CONF_LOADED=1
}

get_conf() {
  load_conf_cache
  if gc_mod_active; then
    case "$1" in
      game_touch_pro)
        gc_get_val ENABLE_TOUCH_PRO 1
        return 0
        ;;
      game_pic_stability)
        gc_get_val ENABLE_PIC_STABILITY 0
        return 0
        ;;
    esac
  fi
  eval "_gv=\"\${_CFG_${1}:-}\""
  if [ "$_gv" = "0" ]; then
    echo "0"
  elif [ "$_gv" = "1" ]; then
    echo "1"
  else
    default_val_of "$1"
  fi
}

get_list() {
  load_conf_cache
  eval "printf '%s\n' \"\${_CFG_list_${1}:-}\""
}

get_opt() {
  load_conf_cache
  eval "_ov=\"\${_CFG_opt_${1}:-}\""
  if [ -n "$_ov" ]; then
    printf '%s\n' "$_ov"
  else
    default_opt_of "$1"
  fi
}

set_opt_conf() {
  _sok="$1"
  _sov="$2"
  load_conf_cache
  eval "_CFG_opt_${_sok}=\"\$_sov\""
  _tmp="${CONF}.tmp.$$"
  grep -v "^opt_${_sok}=" "$CONF" 2>/dev/null > "$_tmp" || true
  echo "opt_${_sok}=${_sov}" >> "$_tmp"
  mv "$_tmp" "$CONF"
}

set_conf() {
  _sk="$1"
  _sv="$2"
  load_conf_cache
  eval "_CFG_${_sk}=\"\$_sv\""
  _tmp="${CONF}.tmp.$$"
  grep -v "^${_sk}=" "$CONF" 2>/dev/null > "$_tmp" || true
  echo "${_sk}=${_sv}" >> "$_tmp"
  mv "$_tmp" "$CONF"
}

set_list_conf() {
  _slk="$1"
  _slv="$2"
  load_conf_cache
  eval "_CFG_list_${_slk}=\"\$_slv\""
  _tmp="${CONF}.tmp.$$"
  grep -v "^list_${_slk}=" "$CONF" 2>/dev/null > "$_tmp" || true
  echo "list_${_slk}=${_slv}" >> "$_tmp"
  mv "$_tmp" "$CONF"
}

is_valid_key() {
  for _vk in $ALL_KEYS; do
    [ "$_vk" = "$1" ] && return 0
  done
  return 1
}

is_valid_list_key() {
  for _vk in $LIST_KEYS; do
    [ "$_vk" = "$1" ] && return 0
  done
  return 1
}

sync_companion_conf() {
  load_conf_cache
  _blob=""
  for _ck in $ALL_KEYS; do
    _cv=$(get_conf "$_ck")
    if [ -z "$_blob" ]; then
      _blob="${_ck}=${_cv}"
    else
      _blob="${_blob};${_ck}=${_cv}"
    fi
  done
  for _cok in $OPT_KEYS; do
    _cov=$(get_opt "$_cok")
    [ -z "$_cov" ] && _cov="-"
    _blob="${_blob};opt_${_cok}=${_cov}"
  done
  run_settings put global o5hf_cfg_v3 "$_blob"
  for _clk in $LIST_KEYS; do
    _clv=$(get_list "$_clk")
    if [ -z "$_clv" ]; then
      run_settings put global "o5hf_list_${_clk}" "-"
    else
      run_settings put global "o5hf_list_${_clk}" "$_clv"
    fi
  done
  # Mirror for early-boot system_server read before SettingsProvider is ready
  _sdir="$(dirname "$SYS_CONF")"
  if [ -d "$_sdir" ] && [ -w "$_sdir" ]; then
    _stmp="${SYS_CONF}.tmp.$$"
    cp "$CONF" "$_stmp" 2>/dev/null || true
    if [ -f "$_stmp" ]; then
      mv "$_stmp" "$SYS_CONF" 2>/dev/null || true
      chmod 0644 "$SYS_CONF" 2>/dev/null || true
      chown 1000:1000 "$SYS_CONF" 2>/dev/null || true
      chcon u:object_r:system_data_file:s0 "$SYS_CONF" 2>/dev/null || true
    fi
  fi
}

apply_privacy_control() {
  _pv="$1"
  for _ppkg in com.bbk.iqoo.logsystem com.vivo.devicereg com.bbk.iqoo.feedback; do
    if run_pm path "$_ppkg" | grep -q "^package:"; then
      if [ "$_pv" = "1" ]; then
        run_pm disable-user --user 0 "$_ppkg" >/dev/null
      else
        run_pm enable "$_ppkg" >/dev/null
      fi
    fi
  done
  if run_pm path com.vivo.safecenter | grep -q "^package:"; then
    if [ "$_pv" = "1" ]; then
      run_pm disable "com.vivo.safecenter/.antiphonefraud.AntiPhoneFraudService" >/dev/null
    else
      run_pm enable "com.vivo.safecenter/.antiphonefraud.AntiPhoneFraudService" >/dev/null
    fi
  fi
}

apply_circle_to_search_bg() {
  _cv="$1"
  if run_pm path com.google.android.googlequicksearchbox | grep -q "^package:"; then
    if [ "$_cv" = "1" ]; then
      cmd appops set com.google.android.googlequicksearchbox RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true
      am set-standby-bucket com.google.android.googlequicksearchbox active 2>/dev/null || true
      run_settings put secure contextual_search_package com.google.android.googlequicksearchbox
    else
      cmd appops set com.google.android.googlequicksearchbox RUN_ANY_IN_BACKGROUND default 2>/dev/null || true
    fi
  fi
}

apply_notif_unfreeze_socket() {
  _nv="$1"
  _npkgs=$(get_list notif_socket_pkgs | tr ',' ' ')
  [ -z "$_npkgs" ] && return 0
  for _np in $_npkgs; do
    [ -z "$_np" ] && continue
    if [ "$_nv" = "1" ]; then
      dumpsys deviceidle whitelist "+${_np}" >/dev/null 2>&1 || true
      cmd appops set "$_np" RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true
      cmd appops set "$_np" RUN_IN_BACKGROUND allow 2>/dev/null || true
      am set-standby-bucket "$_np" active 2>/dev/null || true
    else
      dumpsys deviceidle whitelist "-${_np}" >/dev/null 2>&1 || true
      cmd appops set "$_np" RUN_ANY_IN_BACKGROUND default 2>/dev/null || true
      cmd appops set "$_np" RUN_IN_BACKGROUND default 2>/dev/null || true
    fi
  done
}

apply_disable_sleep_standby() {
  _sv="$1"
  if [ "$_sv" = "1" ]; then
    run_settings put system power_sleep_mode_enabled 0
    run_settings put secure basic_sleep_enabled 0
    run_settings put system pem_in_sleepmode 0
    run_settings put secure pem_in_sleepmode 0
  else
    run_settings put system power_sleep_mode_enabled 1
    run_settings put secure basic_sleep_enabled 1
  fi
}

apply_aod_notif_all_apps() {
  _av="$1"
  if [ "$_av" = "1" ]; then
    _alist="$DEFAULT_AOD_NOTIF_BASE"
    _custom=$(get_list aod_notif_pkgs | tr ',' ' ')
    if [ -n "$_custom" ]; then
      _src="$_custom"
    else
      _src=$(run_pm list packages -3 | sed 's/^package://' | sort)
    fi
    for _ap in $_src; do
      [ -z "$_ap" ] && continue
      case ";$_alist" in
        *";${_ap};"*) ;;
        *) _alist="${_alist}${_ap};" ;;
      esac
    done
    run_settings put secure allow_notification_applist_v3 "$_alist"
  else
    run_settings put secure allow_notification_applist_v3 "$DEFAULT_AOD_NOTIF_BASE"
  fi
}

_IS_BULK_APPLY=0

apply_auto_bypass_charge() {
  _bv="$1"
  if [ "$_bv" = "1" ]; then
    for _bn in "$CMS_DIR/disable_charge" "$CMS_DIR/keep_chg_soc"; do
      if [ -e "$_bn" ]; then
        chown 1000:1000 "$_bn" 2>/dev/null || true
        chmod 0664 "$_bn" 2>/dev/null || true
      fi
    done
  elif [ "$_IS_BULK_APPLY" != "1" ]; then
    if [ "$(get_conf bypass_charge)" != "1" ]; then
      [ -w "$CMS_DIR/disable_charge" ] && printf '0' > "$CMS_DIR/disable_charge" 2>/dev/null || true
    fi
    if [ "$(get_conf charge_limit)" != "1" ]; then
      [ -w "$CMS_DIR/keep_chg_soc" ] && printf '100' > "$CMS_DIR/keep_chg_soc" 2>/dev/null || true
    fi
  fi
}

fcm_target_pkgs() {
  _tlist=""
  for _lk in fcm_allow_pkgs notif_socket_pkgs; do
    _lv=$(get_list "$_lk" | tr ',' ' ')
    [ -n "$_lv" ] && _tlist="$_tlist $_lv"
  done
  if [ -z "$(echo "$_tlist" | tr -d ' ')" ]; then
    echo "$DEFAULT_CHAT_CHECK_PKGS"
  else
    echo "$_tlist" | tr ' ' '\n' | grep -v '^$' | sort -u | tr '\n' ' '
  fi
}

run_fcm_diag() {
  _gcm=$(dumpsys -t 3 activity service com.google.android.gms/.gcm.GcmService 2>/dev/null || true)
  _conn=$(printf '%s\n' "$_gcm" | grep -m 1 'connected=' | sed 's/^[[:space:]]*//')
  [ -z "$_conn" ] && _conn="disconnected"
  _hb=$(printf '%s\n' "$_gcm" | grep -m 1 'Heartbeat:' | sed 's/^[[:space:]]*//')
  [ -z "$_hb" ] && _hb="unknown"
  _stopped=""
  _scnt=0
  for _tp in $(fcm_target_pkgs); do
    if run_pm path "$_tp" | grep -q "^package:"; then
      if dumpsys package "$_tp" 2>/dev/null | grep -q "User 0:.*stopped=true"; then
        _scnt=$((_scnt + 1))
        if [ -z "$_stopped" ]; then _stopped="$_tp"; else _stopped="${_stopped},${_tp}"; fi
      fi
    fi
  done
  echo "FCM_CONNECTED=${_conn}"
  echo "FCM_HEARTBEAT=${_hb}"
  echo "FCM_STOPPED_COUNT=${_scnt}"
  echo "FCM_STOPPED_PKGS=${_stopped}"
}

run_fcm_kick() {
  _unstopped=0
  for _tp in $(fcm_target_pkgs); do
    if run_pm path "$_tp" | grep -q "^package:"; then
      if dumpsys package "$_tp" 2>/dev/null | grep -q "User 0:.*stopped=true"; then
        if cmd package unstop --user 0 "$_tp" >/dev/null 2>&1; then
          _unstopped=$((_unstopped + 1))
        fi
      fi
    fi
  done
  _hbok=0
  for _spec in \
    "-a com.google.android.intent.action.MCS_HEARTBEAT -p com.google.android.gms" \
    "-a com.google.android.gms.gcm.ACTION_HEARTBEAT_NOW -p com.google.android.gms" \
    "-a com.google.android.gcm.intent.SEND -n com.google.android.gms/.gcm.GcmSenderProxy"; do
    # shellcheck disable=SC2086
    if am broadcast --user 0 $_spec 2>/dev/null | grep -q "result=0"; then
      _hbok=$((_hbok + 1))
    fi
  done
  echo "OK:unstopped=${_unstopped};hb_ok=${_hbok}/3"
  run_fcm_diag
}

apply_one_ro() {
  key="$1"
  val="$2"
  is_gc_locked_key "$key" && return 0
  case "$key" in
    fps_144)
      if [ "$val" = "1" ]; then
        run_resetprop ro.surface_flinger.game_default_frame_rate_override 144
      else
        run_resetprop ro.surface_flinger.game_default_frame_rate_override 60
      fi
      ;;
    per_app_hz)
      if [ "$val" = "1" ]; then
        run_resetprop ro.vivo.user_refresh_rate_mode true
      else
        run_resetprop ro.vivo.user_refresh_rate_mode false
      fi
      ;;
    full_aod)
      if [ "$val" = "1" ]; then
        run_resetprop ro.vivo.keyguard_full_aod.enable 1
      else
        run_resetprop ro.vivo.keyguard_full_aod.enable 0
      fi
      ;;
    game_touch_pro)
      if [ "$val" = "1" ]; then
        run_resetprop ro.vivo.touch.game_para_adjust 1
      else
        run_resetprop ro.vivo.touch.game_para_adjust 0
      fi
      ;;
    airpods_support)
      if [ "$val" = "1" ]; then
        run_resetprop ro.vivo.support.airpods true
      else
        run_resetprop ro.vivo.support.airpods false
      fi
      ;;
    ota_block)
      if [ "$val" = "1" ]; then
        _cur_inc=$(getprop ro.vivo.product.version.incremental 2>/dev/null || echo "")
        case "$_cur_inc" in
          *.999) ;;
          *.*.*)
            _prefix="${_cur_inc%.*}"
            run_resetprop ro.vivo.product.version.incremental "${_prefix}.999"
            ;;
          *)
            run_resetprop ro.vivo.product.version.incremental "15.1.14.999"
            ;;
        esac
      fi
      ;;
  esac
}

apply_one() {
  key="$1"
  val="$2"
  is_gc_locked_key "$key" && return 0
  case "$key" in
    charge_limit)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.charge_capacity_up_limit_support 1
        run_setprop persist.vivo.battery_charge_limit 1
      else
        run_setprop persist.vivo.charge_capacity_up_limit_support ""
      fi
      ;;
    bypass_charge)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.all_bypass_charge_support 1
        if [ -e "$CMS_DIR/disable_charge" ]; then
          chown 1000:1000 "$CMS_DIR/disable_charge" 2>/dev/null || true
          chmod 0664 "$CMS_DIR/disable_charge" 2>/dev/null || true
        fi
      else
        run_setprop persist.vivo.all_bypass_charge_support ""
        run_setprop sys.vivo.disable_charge 0
        [ -w "$CMS_DIR/disable_charge" ] && printf '0' > "$CMS_DIR/disable_charge" 2>/dev/null || true
      fi
      ;;
    disable_charge)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.disable_charge_support 1
      else
        run_setprop persist.vivo.disable_charge_support ""
      fi
      ;;
    auto_bypass_charge)
      apply_auto_bypass_charge "$val"
      ;;
    fps_144)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.phone.fps_max 144
        run_setprop persist.graphics.game_default_frame_rate.disabled true
      else
        run_setprop persist.vivo.phone.fps_max 120
        run_setprop persist.graphics.game_default_frame_rate.disabled ""
      fi
      apply_one_ro "$key" "$val"
      ;;
    per_app_hz)
      apply_one_ro "$key" "$val"
      ;;
    full_aod)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.phone.smart_aod 1
        run_settings put secure vivo_integration_aod_enable 1
      else
        run_setprop persist.vivo.phone.smart_aod ""
        run_settings put secure vivo_integration_aod_enable 0
      fi
      apply_one_ro "$key" "$val"
      ;;
    aod_music)
      if [ "$val" = "1" ]; then
        run_settings put secure aod_show_music_switch 1
      else
        run_settings put secure aod_show_music_switch 0
      fi
      ;;
    aod_notif_all_apps)
      apply_aod_notif_all_apps "$val"
      ;;
    dc_dimming)
      if [ "$val" = "1" ]; then
        run_setprop persist.sys.dcdiming.en.vivo 1
      else
        run_setprop persist.sys.dcdiming.en.vivo 0
        run_settings put secure vivo_dc_dimming_pwm_saved_state 0
      fi
      ;;
    five_level_zoom)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.support.five_level_screen_zoom true
      else
        run_setprop persist.vivo.support.five_level_screen_zoom ""
      fi
      ;;
    game_touch_pro)
      apply_one_ro "$key" "$val"
      ;;
    game_pic_stability)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.support.picture_stability_opt true
      else
        run_setprop persist.vivo.support.picture_stability_opt ""
      fi
      ;;
    camera_tws_mic)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.Lea.tws_recording.enable true
      else
        run_setprop persist.vivo.Lea.tws_recording.enable false
      fi
      ;;
    camera_p3)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.camerap3.support 1
      else
        run_setprop persist.vivo.camerap3.support ""
      fi
      ;;
    low_latency_audio)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.audio.feature.uselowlatency.enable true
      else
        run_setprop persist.vivo.audio.feature.uselowlatency.enable false
      fi
      ;;
    airpods_support)
      apply_one_ro "$key" "$val"
      ;;
    multiwindow_force)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.multiwindow_force true
        run_setprop persist.vivo.multiwindow_rotatevalid true
      else
        run_setprop persist.vivo.multiwindow_force ""
        run_setprop persist.vivo.multiwindow_rotatevalid ""
      fi
      ;;
    multiwindow_anim)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.multiwindow_split_switch_anim 1
        run_setprop persist.vivo.multiwindow_splittofull_anim 1
      else
        run_setprop persist.vivo.multiwindow_split_switch_anim ""
        run_setprop persist.vivo.multiwindow_splittofull_anim ""
      fi
      ;;
    app_share)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.support.appshare 1
      else
        run_setprop persist.vivo.support.appshare ""
      fi
      ;;
    extreme_perf)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.feature.super_performance_support 1
      else
        run_setprop persist.vivo.feature.super_performance_support ""
      fi
      ;;
    ota_block)
      apply_one_ro "$key" "$val"
      ;;
    vivo_privacy_control)
      apply_privacy_control "$val"
      ;;
    circle_to_search)
      apply_circle_to_search_bg "$val"
      ;;
    notif_unfreeze_socket)
      apply_notif_unfreeze_socket "$val"
      ;;
    disable_sleep_standby)
      apply_disable_sleep_standby "$val"
      ;;
    island_music)
      if [ "$val" = "1" ]; then
        run_pm grant com.vivo.musicwidgetmix android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
        cmd appops set com.vivo.musicwidgetmix POST_NOTIFICATION allow >/dev/null 2>&1 || true
        cmd appops set --uid com.vivo.musicwidgetmix POST_NOTIFICATION allow >/dev/null 2>&1 || true
      fi
      ;;
    aosp_cached_freezer)
      if [ "$val" = "1" ]; then
        run_settings put global cached_apps_freezer enabled
      else
        run_settings put global cached_apps_freezer device_default
      fi
      ;;
    bg_app_retention)
      if [ "$val" = "1" ]; then
        cmd device_config put lmkd_native psi_partial_stall_ms 150 >/dev/null 2>&1 || true
        cmd device_config put lmkd_native psi_complete_stall_ms 1000 >/dev/null 2>&1 || true
        cmd device_config put lmkd_native swap_free_low_percentage 10 >/dev/null 2>&1 || true
        cmd device_config put lmkd_native kill_heaviest_task false >/dev/null 2>&1 || true
        run_setprop lmkd.reinit 1
      else
        cmd device_config delete lmkd_native psi_partial_stall_ms >/dev/null 2>&1 || true
        cmd device_config delete lmkd_native psi_complete_stall_ms >/dev/null 2>&1 || true
        cmd device_config delete lmkd_native swap_free_low_percentage >/dev/null 2>&1 || true
        cmd device_config delete lmkd_native kill_heaviest_task >/dev/null 2>&1 || true
        run_setprop lmkd.reinit 1
      fi
      ;;
    force_hbm_boost)
      if [ "$val" = "1" ]; then
        # -1 = no HBM cap (stock unlimited); any value >= 0 clamps HBM down to that level!
        run_settings put system vivo_max_hbm_limit -1
        _hm=$(get_opt hbm_mode)
        _hl=$(get_opt hbm_level)
        if [ "$_hm" = "always_on" ]; then
          run_settings put system vivo_hbm_level "${_hl:-6}"
        else
          # Slider-driven mode (slider_85_100 / slider_max): Companion drives vivo_hbm_level from live slider
          run_settings put system vivo_hbm_level 0
        fi
      else
        run_settings put system vivo_hbm_level 0
        run_settings put system vivo_max_hbm_limit -1
      fi
      ;;
    *)
      # Companion LSPosed hook-only toggle: synced via Settings.Global
      ;;
  esac
}

check_companion_status() {
  if run_pm path "$COMPANION_PKG" | grep -q "^package:"; then
    echo "COMPANION_INSTALLED=1"
  else
    echo "COMPANION_INSTALLED=0"
  fi
  _lsp_active=0
  _lsp_hooks=0
  # Primary check: PID-verified heartbeat written by HookEntry in system_server
  # (immune to logd crashes & logcat ring rotation during Soft Reboot)
  if [ -f "$ACTIVE_FILE" ]; then
    _hb_pid=$(grep '^pid=' "$ACTIVE_FILE" 2>/dev/null | head -n 1 | cut -d= -f2)
    _hb_hooks=$(grep '^hooks=' "$ACTIVE_FILE" 2>/dev/null | head -n 1 | cut -d= -f2)
    _ss_pid=$(pidof system_server 2>/dev/null | awk '{print $1}')
    if [ -n "$_hb_pid" ] && [ -n "$_ss_pid" ] && [ "$_hb_pid" = "$_ss_pid" ]; then
      _lsp_active=1
      _lsp_hooks="${_hb_hooks:-0}"
    fi
  fi
  if [ "$_lsp_active" = "0" ] && [ -d /data/adb/lspd/log ]; then
    _latest_log=$(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1)
    if [ -n "$_latest_log" ] && grep -q "\[O5HF-v3\]" "$_latest_log" 2>/dev/null; then
      _lsp_active=1
    fi
  fi
  if [ "$_lsp_active" = "0" ]; then
    if logcat -d -t 500 2>/dev/null | grep -q "\[O5HF-v3\]"; then
      _lsp_active=1
    fi
  fi
  echo "COMPANION_LSP_ACTIVE=${_lsp_active}"
  echo "COMPANION_HOOKS=${_lsp_hooks}"
  _zn_deny=0
  _zn_f="${O5_ZN_DENY_FILE:-/data/adb/zygisksu/denylist_enforce}"
  if [ -f "$_zn_f" ] && [ "$(tr -d ' \r\n' < "$_zn_f" 2>/dev/null)" = "1" ]; then
    _zn_deny=1
  fi
  echo "ZN_DENYLIST_ENFORCE=${_zn_deny}"
}

cmd="${1:-status}"
case "$cmd" in
  status)
    load_conf_cache
    _sys_loc=$(getprop persist.sys.locale 2>/dev/null || true)
    [ -z "$_sys_loc" ] && _sys_loc=$(getprop ro.product.locale 2>/dev/null || true)
    echo "DEVICE_MODEL=$(getprop ro.product.model 2>/dev/null || echo unknown)"
    echo "OS_DISPLAY=$(getprop ro.vivo.os.build.display.id 2>/dev/null || echo OriginOS)"
    echo "SYSTEM_LOCALE=${_sys_loc}"
    echo "LIVE_FPS_MAX=$(getprop persist.vivo.phone.fps_max 2>/dev/null || echo '')"
    echo "LIVE_CHARGE_LIMIT=$(getprop persist.vivo.charge_capacity_up_limit_support 2>/dev/null || echo '')"
    echo "LIVE_DC_DIM=$(getprop persist.sys.dcdiming.en.vivo 2>/dev/null || echo '')"
    echo "LIVE_OTA_VER=$(getprop ro.vivo.product.version.incremental 2>/dev/null || echo '')"
    if [ -e "$CMS_DIR/disable_charge" ]; then
      echo "BYPASS_NODE_OK=1"
    else
      echo "BYPASS_NODE_OK=0"
    fi
    check_companion_status
    if gc_mod_active; then
      echo "GC_MOD_PRESENT=1"
    else
      echo "GC_MOD_PRESENT=0"
    fi
    for k in $ALL_KEYS; do
      echo "FEAT_${k}=$(get_conf "$k")"
    done
    for lk in $LIST_KEYS; do
      echo "LIST_${lk}=$(get_list "$lk")"
    done
    for ok in $OPT_KEYS; do
      echo "OPT_${ok}=$(get_opt "$ok")"
    done
    ;;
  set)
    key="${2:-}"
    val="${3:-}"
    is_valid_key "$key" || { echo "ERR: invalid key $key" >&2; exit 2; }
    [ "$val" = "0" ] || [ "$val" = "1" ] || { echo "ERR: invalid value $val" >&2; exit 2; }
    if is_gc_locked_key "$key"; then
      echo "ERR: locked by gamecube_z9(CN)" >&2
      exit 3
    fi
    set_conf "$key" "$val"
    apply_one "$key" "$val"
    sync_companion_conf
    echo "OK:${key}=${val}"
    ;;
  set_list)
    lkey="${2:-}"
    lval="${3:-}"
    is_valid_list_key "$lkey" || { echo "ERR: invalid list key $lkey" >&2; exit 2; }
    # Sanitize: allow only valid package chars & commas
    _old_list=$(get_list "$lkey")
    _clean=$(printf '%s' "$lval" | tr -cd 'a-zA-Z0-9._,-' | sed 's/,,*/,/g; s/^,//; s/,$//')
    set_list_conf "$lkey" "$_clean"
    if [ "$lkey" = "notif_socket_pkgs" ] && [ "$(get_conf notif_unfreeze_socket)" = "1" ]; then
      # Cleanly un-whitelist any package removed from the previous list
      for _op in $(printf '%s' "$_old_list" | tr ',' ' '); do
        [ -z "$_op" ] && continue
        case ",${_clean}," in
          *",${_op},"*) ;;
          *)
            dumpsys deviceidle whitelist "-${_op}" >/dev/null 2>&1 || true
            cmd appops set "$_op" RUN_ANY_IN_BACKGROUND default 2>/dev/null || true
            cmd appops set "$_op" RUN_IN_BACKGROUND default 2>/dev/null || true
            ;;
        esac
      done
      apply_notif_unfreeze_socket 1
    elif [ "$lkey" = "aod_notif_pkgs" ] && [ "$(get_conf aod_notif_all_apps)" = "1" ]; then
      apply_aod_notif_all_apps 1
    fi
    sync_companion_conf
    echo "OK:list_${lkey}=${_clean}"
    ;;
  set_opt)
    okey="${2:-}"
    oval="${3:-}"
    is_valid_opt_key "$okey" || { echo "ERR: invalid opt key $okey" >&2; exit 2; }
    _clean_opt=$(validate_opt_val "$okey" "$oval") || { echo "ERR: invalid opt val $oval for $okey" >&2; exit 2; }
    set_opt_conf "$okey" "$_clean_opt"
    if [ "$okey" = "hbm_mode" ] || [ "$okey" = "hbm_level" ]; then
      if [ "$(get_conf force_hbm_boost)" = "1" ]; then
        apply_one force_hbm_boost 1
      fi
    fi
    sync_companion_conf
    echo "OK:opt_${okey}=${_clean_opt}"
    ;;
  fcm_diag)
    ensure_conf
    run_fcm_diag
    ;;
  fcm_kick)
    ensure_conf
    run_fcm_kick
    ;;
  list_user_apps)
    run_pm list packages -3 | sed 's/^package://' | sort
    ;;
  install_companion)
    if [ ! -f "$COMPANION_APK" ]; then
      echo "ERR: companion apk missing" >&2
      exit 4
    fi
    if run_pm install -r -g "$COMPANION_APK" >/dev/null || run_pm install -r "$COMPANION_APK" >/dev/null; then
      sync_companion_conf
      echo "OK:companion_installed"
    else
      echo "ERR: pm install failed" >&2
      exit 5
    fi
    ;;
  apply)
    load_conf_cache
    _IS_BULK_APPLY=1
    for k in $ALL_KEYS; do
      is_gc_locked_key "$k" && continue
      v=$(get_conf "$k")
      apply_one "$k" "$v"
    done
    _IS_BULK_APPLY=0
    sync_companion_conf
    echo "OK:applied"
    ;;
  apply_ro)
    load_conf_cache
    for k in $RO_KEYS; do
      is_gc_locked_key "$k" && continue
      v=$(get_conf "$k")
      if [ "$v" = "1" ]; then
        apply_one_ro "$k" 1
      fi
    done
    ;;
  boot_sync)
    ensure_conf
    sync_companion_conf
    if ! run_pm path "$COMPANION_PKG" | grep -q "^package:" && [ -f "$COMPANION_APK" ]; then
      run_pm install -r -g "$COMPANION_APK" >/dev/null || run_pm install -r "$COMPANION_APK" >/dev/null || true
    fi
    echo "OK:boot_synced"
    ;;
  enable_all)
    for k in $ALL_KEYS; do
      is_gc_locked_key "$k" && continue
      set_conf "$k" 1
      apply_one "$k" 1
    done
    sync_companion_conf
    echo "OK:all_enabled"
    ;;
  backup)
    load_conf_cache
    _bfile="${2:-$BACKUP_FILE}"
    mkdir -p "$(dirname "$_bfile")" 2>/dev/null || true
    _btmp="${_bfile}.tmp.$$"
    {
      echo "# OriginOS 5 Hidden Features Backup v3.2.0"
      for _bk in $ALL_KEYS; do
        echo "${_bk}=$(get_conf "$_bk")"
      done
      for _blk in $LIST_KEYS; do
        echo "list_${_blk}=$(get_list "$_blk")"
      done
      for _bok in $OPT_KEYS; do
        echo "opt_${_bok}=$(get_opt "$_bok")"
      done
    } > "$_btmp" || { rm -f "$_btmp" 2>/dev/null; echo "ERR: cannot write $_bfile" >&2; exit 6; }
    mv "$_btmp" "$_bfile"
    echo "OK:backup=${_bfile}"
    ;;
  restore)
    _rfile="${2:-$BACKUP_FILE}"
    if [ ! -f "$_rfile" ] || [ ! -r "$_rfile" ]; then
      echo "ERR: backup not found at $_rfile" >&2
      exit 7
    fi
    ensure_conf
    _rcount=0
    _r_leg_iob=0
    _r_seen_hb=""
    while IFS='=' read -r _rk _rv; do
      case "$_rk" in
        ''|'#'*) continue ;;
        list_*)
          _rlk="${_rk#list_}"
          if is_valid_list_key "$_rlk"; then
            _rclean=$(printf '%s' "$_rv" | tr -cd 'a-zA-Z0-9._,-' | sed 's/,,*/,/g; s/^,//; s/,$//')
            set_list_conf "$_rlk" "$_rclean"
            _rcount=$((_rcount + 1))
          fi
          ;;
        opt_*)
          _rok="${_rk#opt_}"
          if is_valid_opt_key "$_rok"; then
            if _rclean_o=$(validate_opt_val "$_rok" "$_rv"); then
              set_opt_conf "$_rok" "$_rclean_o"
              _rcount=$((_rcount + 1))
            fi
          fi
          ;;
        island_only_no_banner)
          [ "$_rv" = "1" ] && _r_leg_iob=1
          ;;
        *)
          if is_valid_key "$_rk" && { [ "$_rv" = "0" ] || [ "$_rv" = "1" ]; }; then
            if ! is_gc_locked_key "$_rk"; then
              [ "$_rk" = "headsup_block" ] && _r_seen_hb="$_rv"
              set_conf "$_rk" "$_rv"
              apply_one "$_rk" "$_rv"
              _rcount=$((_rcount + 1))
            fi
          fi
          ;;
      esac
    done < "$_rfile"
    if [ "$_r_leg_iob" = "1" ]; then
      set_conf headsup_block 1
      if [ "$_r_seen_hb" = "1" ]; then
        set_opt_conf headsup_mode both
      else
        set_opt_conf headsup_mode island_only
      fi
      _rcount=$((_rcount + 1))
    fi
    sync_companion_conf
    echo "OK:restored=${_rcount}"
    ;;
  reset)
    for k in $ALL_KEYS; do
      is_gc_locked_key "$k" && continue
      set_conf "$k" 0
      apply_one "$k" 0
    done
    sync_companion_conf
    echo "OK:reset"
    ;;
  *)
    echo "Usage: $0 {status|set <key> <0|1>|set_list <list_key> <csv>|set_opt <opt_key> <val>|list_user_apps|install_companion|fcm_diag|fcm_kick|backup [file]|restore [file]|apply|apply_ro|boot_sync|enable_all|reset}" >&2
    exit 1
    ;;
esac
exit 0
