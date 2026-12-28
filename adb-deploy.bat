@echo off
setlocal
set PKG=com.dooralert.tv
set APK=%~1
if "%APK%"=="" set APK=%~dp0DoorAlertTV-1.2.2-debug.apk
if not exist "%APK%" if exist "%~dp0app\build\outputs\apk\debug\app-debug.apk" set APK=%~dp0app\build\outputs\apk\debug\app-debug.apk
set ADB=adb
if exist "%~dp0adb.exe" set ADB="%~dp0adb.exe"

echo [1/6] Checking adb device...
%ADB% get-state >nul 2>&1
if errorlevel 1 (
  echo No device found. Enable USB debugging on TV, or run:
  echo   %ADB% connect ^<TV_IP^>:5555
  exit /b 1
)
%ADB% devices

echo [2/6] Installing APK (keeps existing settings)...
%ADB% install -r "%APK%"
if errorlevel 1 exit /b 1
%ADB% shell sleep 2

echo [3/6] Granting overlay + notification permissions...
%ADB% shell pm grant %PKG% android.permission.SYSTEM_ALERT_WINDOW
%ADB% shell pm grant %PKG% android.permission.POST_NOTIFICATIONS
%ADB% shell cmd appops set %PKG% SYSTEM_ALERT_WINDOW allow

echo [4/6] Disabling battery optimization...
%ADB% shell dumpsys deviceidle whitelist +%PKG%

echo [5/6] Registering persistent boot watchdog (opens UI briefly, then back)...
REM Do NOT force-stop here: it cancels the persisted JobScheduler job and all alarms.
%ADB% shell am start -n %PKG%/.MainActivity
%ADB% shell sleep 3
%ADB% shell input keyevent 4
%ADB% shell am broadcast -a com.dooralert.tv.KEEP_ALIVE -n %PKG%/.BootReceiver

echo [6/6] Verifying...
%ADB% shell dumpsys package %PKG% | findstr /i "SYSTEM_ALERT_WINDOW"
%ADB% shell dumpsys activity services %PKG% | findstr /i "DoorAlertService"
%ADB% shell dumpsys jobscheduler | findstr /i "BootWatchdogJob"

echo.
echo DONE. The app auto-starts after TV reboot; no manual launch needed.
echo Tip: tap the live preview test button in the app, or trigger from any screen with:
echo   %ADB% shell am broadcast -n %PKG%/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT
pause
