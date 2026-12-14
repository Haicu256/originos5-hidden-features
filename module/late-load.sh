#!/system/bin/sh
MODDIR="${0%/*}"
sh "$MODDIR/apply_props.sh"
sh "$MODDIR/feature_ctl.sh" boot_sync >/dev/null 2>&1 || true
exit 0
