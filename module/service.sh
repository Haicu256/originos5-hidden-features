#!/system/bin/sh
# Late-start service script (runs once after boot_completed, then exits — 0 MB daemon RAM)
MODDIR="${0%/*}"
_w=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ] && [ "$_w" -lt 60 ]; do
  sleep 1
  _w=$((_w + 1))
done
sleep 3
sh "$MODDIR/feature_ctl.sh" apply >/dev/null 2>&1 || true
sh "$MODDIR/feature_ctl.sh" boot_sync >/dev/null 2>&1 || true
exit 0
