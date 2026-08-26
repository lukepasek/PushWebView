@echo off
rem Windows entry point for deploy.ps1 -- see deploy.sh for the Linux original.
rem Usage: deploy [clean] [build] [device] [reboot] [release] [reboot-only]
rem               [emulator] [devices] [publish]
rem   (no args) -- install on the emulator and restart the app, building the APK
rem                only if it is missing; 'clean' forces a rebuild
rem   emulator  -- start the AVD and wait for boot, then stop (no build/install)
rem   devices   -- list what adb can see, then stop (no build/install)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0deploy.ps1" %*
exit /b %ERRORLEVEL%
