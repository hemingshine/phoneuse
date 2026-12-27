@echo off
setlocal
title PhoneUse V1
powershell.exe -NoProfile -File "%~dp0Start-PhoneUse.ps1" -Version V1
if errorlevel 1 (
    pause
    exit /b 1
)
