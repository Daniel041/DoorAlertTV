@echo off
setlocal
set PKG=com.dooralert.tv
set APK=%~dp0DoorAlertTV-1.2.4-debug.apk
set A11Y_COMP=com.dooralert.tv/com.dooralert.tv.OverlayAccessibilityService
set ADB=adb
if exist "%~dp0adb.exe" set ADB="%~dp0adb.exe"

echo [1/7] Checking adb device...
%ADB% get-state >nul 2>&1
if errorlevel 1 (
  echo No device found. Enable USB debugging on TV, or run:
  echo   %ADB% connect ^<TV_IP^>:5555
  exit /b 1
)
%ADB% devices

echo [2/7] Installing APK (keeps existing settings)...
%ADB% install -r "%APK%"
if errorlevel 1 exit /b 1
%ADB% shell sleep 2

echo [3/7] Launching app once so it can unblock vendor-disabled boot receivers...
REM Do NOT force-stop here: it cancels the persisted JobScheduler job and all alarms.
%ADB% shell am start -n %PKG%/.MainActivity
%ADB% shell sleep 3
%ADB% shell input keyevent 4

echo [4/7] Enabling accessibility overlay channel (survives TV reboot)...
set "A11Y="
for /f "delims=" %%i in ('%ADB% shell settings get secure enabled_accessibility_services') do set "A11Y=%%i"
if "%A11Y%"=="null" set "A11Y="
echo %A11Y%| findstr /i /c:"OverlayAccessibilityService" >nul
if errorlevel 1 (
  if defined A11Y (
    %ADB% shell settings put secure enabled_accessibility_services "%A11Y%:%A11Y_COMP%"
  ) else (
    %ADB% shell settings put secure enabled_accessibility_services "%A11Y_COMP%"
  )
)
%ADB% shell settings put secure accessibility_enabled 1

echo [5/7] Background whitelist + permissions...
%ADB% shell dumpsys deviceidle whitelist +%PKG%
%ADB% shell cmd appops set %PKG% RUN_IN_BACKGROUND allow
%ADB% shell cmd appops set %PKG% RUN_ANY_IN_BACKGROUND allow
%ADB% shell pm grant %PKG% android.permission.SYSTEM_ALERT_WINDOW >nul 2>&1
REM VIDAA resets SYSTEM_ALERT_WINDOW to ignore on every boot; the accessibility
REM channel above is the durable one. This allow is only for the current session.
%ADB% shell cmd appops set %PKG% SYSTEM_ALERT_WINDOW allow

echo [6/7] Verifying...
%ADB% shell dumpsys activity services %PKG% | findstr /i "DoorAlertService"
%ADB% shell dumpsys jobscheduler | findstr /i "BootWatchdogJob"
%ADB% shell settings get secure enabled_accessibility_services
%ADB% shell dumpsys package %PKG% | findstr /i "enabledComponents"

echo [7/7] Done.
echo.
echo Auto-start and popups now survive a full TV reboot without a PC.
echo Note: Hisense VIDAA re-disables boot receivers and resets the overlay
echo permission on every boot; the app self-heals and uses the accessibility
echo overlay channel, so no manual action is needed.
echo.
echo Test from any screen:
echo   %ADB% shell am broadcast -n %PKG%/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT
pause
