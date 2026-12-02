@echo off
chcp 65001 >nul
title tea-agent-web 前端服务（Nginx）
cd /d "%~dp0"

echo ============================================================
echo   tea-agent-web - 一键启动（便携版 Nginx）
echo   默认地址: http://127.0.0.1:8088
echo   默认后端: http://127.0.0.1:8080  （未启动时页面仍可跑 Mock 数据）
echo ============================================================
echo.

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-nginx.ps1" %*
set EXITCODE=%ERRORLEVEL%
echo.
if not "%EXITCODE%"=="0" (
  echo [失败] 启动失败，错误码 %EXITCODE%
) else (
  echo [完成] 浏览器已打开，关闭本窗口不会停止服务。
  echo        需要停止服务请双击「停止前端.bat」。
)
echo.
pause