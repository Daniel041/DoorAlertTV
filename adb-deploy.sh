#!/usr/bin/env bash
set -e
PKG=com.dooralert.tv
DIR="$(cd "$(dirname "$0")" && pwd)"
APK="${1:-$DIR/DoorAlertTV-1.2.2-debug.apk}"
if [ ! -f "$APK" ] && [ -f "$DIR/app/build/outputs/apk/debug/app-debug.apk" ]; then APK="$DIR/app/build/outputs/apk/debug/app-debug.apk"; fi
ADB=adb
[ -x "$DIR/adb.exe" ] && ADB="$DIR/adb.exe"

echo "[1/6] Checking adb device..."
"$ADB" get-state >/dev/null 2>&1 || { echo "No device. Enable USB debugging or: $ADB connect <TV_IP>:5555"; exit 1; }
"$ADB" devices

echo "[2/6] Installing APK (keeps existing settings)..."
"$ADB" install -r "$APK"
"$ADB" shell sleep 2

echo "[3/6] Granting overlay + notification permissions..."
"$ADB" shell pm grant "$PKG" android.permission.SYSTEM_ALERT_WINDOW || true
"$ADB" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
"$ADB" shell cmd appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true

echo "[4/6] Disabling battery optimization..."
"$ADB" shell dumpsys deviceidle whitelist +"$PKG" || true

echo "[5/6] Registering persistent boot watchdog (opens UI briefly, then back)..."
# Do NOT force-stop here: it cancels the persisted JobScheduler job and all alarms.
"$ADB" shell am start -n "$PKG/.MainActivity"
"$ADB" shell sleep 3
"$ADB" shell input keyevent 4
"$ADB" shell am broadcast -a com.dooralert.tv.KEEP_ALIVE -n "$PKG/.BootReceiver"

echo "[6/6] Verifying..."
"$ADB" shell dumpsys package "$PKG" | grep -i SYSTEM_ALERT_WINDOW || true
"$ADB" shell dumpsys activity services "$PKG" | grep -i DoorAlertService || true
"$ADB" shell dumpsys jobscheduler | grep -i BootWatchdogJob || true

echo "DONE. Auto-starts after TV reboot."
echo "Tip: tap the live preview test button, or trigger from any screen with:"
echo "  $ADB shell am broadcast -n $PKG/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT"
