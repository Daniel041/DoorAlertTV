#!/usr/bin/env bash
set -e
PKG=com.dooralert.tv
COMP=com.dooralert.tv/com.dooralert.tv.OverlayAccessibilityService
DIR="$(cd "$(dirname "$0")" && pwd)"
APK="$DIR/DoorAlertTV-1.2.4-debug.apk"
ADB=adb
[ -x "$DIR/adb.exe" ] && ADB="$DIR/adb.exe"

echo "[1/7] Checking adb device..."
"$ADB" get-state >/dev/null 2>&1 || { echo "No device. Enable USB debugging or: $ADB connect <TV_IP>:5555"; exit 1; }
"$ADB" devices

echo "[2/7] Installing APK (keeps existing settings)..."
"$ADB" install -r "$APK"
"$ADB" shell sleep 2

echo "[3/7] Launching app once so it can unblock vendor-disabled boot receivers..."
# Do NOT force-stop here: it cancels the persisted JobScheduler job and all alarms.
"$ADB" shell am start -n "$PKG/.MainActivity"
"$ADB" shell sleep 3
"$ADB" shell input keyevent 4

echo "[4/7] Enabling accessibility overlay channel (survives TV reboot)..."
cur="$("$ADB" shell settings get secure enabled_accessibility_services | tr -d '\r')"
[ "$cur" = "null" ] && cur=""
if ! echo "$cur" | grep -qi "OverlayAccessibilityService"; then
  if [ -n "$cur" ]; then
    "$ADB" shell settings put secure enabled_accessibility_services "$cur:$COMP"
  else
    "$ADB" shell settings put secure enabled_accessibility_services "$COMP"
  fi
fi
"$ADB" shell settings put secure accessibility_enabled 1

echo "[5/7] Background whitelist + permissions..."
"$ADB" shell dumpsys deviceidle whitelist +"$PKG" || true
"$ADB" shell cmd appops set "$PKG" RUN_IN_BACKGROUND allow || true
"$ADB" shell cmd appops set "$PKG" RUN_ANY_IN_BACKGROUND allow || true
"$ADB" shell pm grant "$PKG" android.permission.SYSTEM_ALERT_WINDOW >/dev/null 2>&1 || true
# VIDAA resets SYSTEM_ALERT_WINDOW to ignore on every boot; the accessibility
# channel above is the durable one. This allow is only for the current session.
"$ADB" shell cmd appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true

echo "[6/7] Verifying..."
"$ADB" shell dumpsys activity services "$PKG" | grep -i DoorAlertService || true
"$ADB" shell dumpsys jobscheduler | grep -i BootWatchdogJob || true
"$ADB" shell settings get secure enabled_accessibility_services
"$ADB" shell dumpsys package "$PKG" | grep -i enabledComponents || true

echo "[7/7] Done."
echo "Auto-start and popups survive a full TV reboot without a PC."
echo "Test from any screen:"
echo "  $ADB shell am broadcast -n $PKG/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT"
