@echo off
chcp 65001 >nul
title 停止 tea-agent-web 前端服务
cd /d "%~dp0"
echo 正在停止 Nginx...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0stop-nginx.ps1"
echo.
pause