@echo off
setlocal
title PhoneUse V2
powershell.exe -NoProfile -File "%~dp0Start-PhoneUse.ps1" -Version V2
if errorlevel 1 (
    pause
    exit /b 1
)
