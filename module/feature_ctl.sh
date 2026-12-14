#!/system/bin/sh
# OriginOS 5 Hidden Features Unlock — Single-source-of-truth controller (v3.0.0 Hybrid)
# 44 toggles across 8 groups (19 KSU hardware props + 25 OriginOS 5 system/LSPosed hooks)
# + 5 per-app lists. Auto-defers game_touch_pro & game_pic_stability to gamecube_z9_cn.

MODDIR="${0%/*}"
CONF="${O5_CONF_FILE:-/data/adb/originos5_hidden_features.conf}"
SYS_CONF="${O5_SYS_CONF_FILE:-/data/system/o5hf.conf}"
GC_MOD_DIR="${O5_GC_MOD_DIR:-/data/adb/modules/gamecube_z9_cn}"
GC_CONF_FILE="${O5_GC_CONF_FILE:-/data/adb/gamecube_z9.conf}"
COMPANION_PKG="com.haicu256.originos5.companion"
COMPANION_APK="$MODDIR/apk/OriginOS5Companion.apk"

ALL_KEYS="charge_limit bypass_charge disable_charge fps_144 per_app_hz full_aod aod_music dc_dimming five_level_zoom game_touch_pro game_pic_stability camera_tws_mic camera_p3 camera_zeiss camera_pro_raw low_latency_audio airpods_support island_all_apps island_music island_spring_os7 multi_freeform clipboard_overlay wifi_flow_info fcm_fix fcm_force_stop_wake fcm_keep_notif fcm_low_battery_standby fcm_gms_heartbeat fcm_gms_direct_hook recents_stealth universal_badge sys_notif_unlock fix_chat_bubbles disable_bg_net_restrict headsup_block ota_block ota_block_notifs installer_skip_security installer_skip_local domestic_block_prompts hide_dev_mode disable_flag_secure block_silent_reboot strongauth_72h multiwindow_force multiwindow_anim app_share extreme_perf circle_to_search vivo_privacy_control unlock_third_launcher unlock_cn_gms"
RO_KEYS="fps_144 per_app_hz full_aod game_touch_pro airpods_support ota_block"
LIST_KEYS="music_island_pkgs island_allow_pkgs fcm_allow_pkgs recents_stealth_pkgs headsup_block_pkgs"
DEFAULT_MUSIC_LIST="com.google.android.youtube,com.google.android.apps.youtube.music,app.revanced.android.youtube,app.rvx.android.youtube,app.revanced.android.apps.youtube.music,com.spotify.music,com.apple.android.music,com.soundcloud.android,com.zing.mp3,com.nct.mp3"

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
    if [ "$_migrated" = "1" ] || grep -Eq '^(refresh_144_custom|game_pro|camera_pro|multiwindow_pro|app_share_extreme|usb_wet_guard)=' "$CONF" 2>/dev/null; then
      _mtmp="${CONF}.mig.$$"
      grep -Ev '^(refresh_144_custom|game_pro|camera_pro|multiwindow_pro|app_share_extreme|usb_wet_guard)=' "$CONF" 2>/dev/null > "$_mtmp" || true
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
  ensure_conf
  _blob=""
  for _ck in $ALL_KEYS; do
    _cv=$(get_conf "$_ck")
    if [ -z "$_blob" ]; then
      _blob="${_ck}=${_cv}"
    else
      _blob="${_blob};${_ck}=${_cv}"
    fi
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
      else
        run_setprop persist.vivo.all_bypass_charge_support ""
      fi
      ;;
    disable_charge)
      if [ "$val" = "1" ]; then
        run_setprop persist.vivo.disable_charge_support 1
      else
        run_setprop persist.vivo.disable_charge_support ""
      fi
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
  if [ -d /data/adb/lspd/log ]; then
    _latest_log=$(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1)
    if [ -n "$_latest_log" ] && grep -q "\[O5HF-v3\]" "$_latest_log" 2>/dev/null; then
      _lsp_active=1
    fi
  fi
  echo "COMPANION_LSP_ACTIVE=${_lsp_active}"
}

cmd="${1:-status}"
case "$cmd" in
  status)
    ensure_conf
    echo "DEVICE_MODEL=$(getprop ro.product.model 2>/dev/null || echo unknown)"
    echo "OS_DISPLAY=$(getprop ro.vivo.os.build.display.id 2>/dev/null || echo OriginOS)"
    echo "LIVE_FPS_MAX=$(getprop persist.vivo.phone.fps_max 2>/dev/null || echo '')"
    echo "LIVE_CHARGE_LIMIT=$(getprop persist.vivo.charge_capacity_up_limit_support 2>/dev/null || echo '')"
    echo "LIVE_DC_DIM=$(getprop persist.sys.dcdiming.en.vivo 2>/dev/null || echo '')"
    echo "LIVE_OTA_VER=$(getprop ro.vivo.product.version.incremental 2>/dev/null || echo '')"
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
    _clean=$(printf '%s' "$lval" | tr -cd 'a-zA-Z0-9._,-' | sed 's/,,*/,/g; s/^,//; s/,$//')
    set_list_conf "$lkey" "$_clean"
    sync_companion_conf
    echo "OK:list_${lkey}=${_clean}"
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
    ensure_conf
    for k in $ALL_KEYS; do
      is_gc_locked_key "$k" && continue
      v=$(get_conf "$k")
      apply_one "$k" "$v"
    done
    sync_companion_conf
    echo "OK:applied"
    ;;
  apply_ro)
    ensure_conf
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
    echo "Usage: $0 {status|set <key> <0|1>|set_list <list_key> <csv>|list_user_apps|install_companion|apply|apply_ro|boot_sync|enable_all|reset}" >&2
    exit 1
    ;;
esac
exit 0
