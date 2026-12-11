@echo off
setlocal
title Quietra Windows build setup
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\windows\quietra-install.ps1" %*
set "QUIETRA_EXIT=%ERRORLEVEL%"
exit /b %QUIETRA_EXIT%
