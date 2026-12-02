<#
.SYNOPSIS
    停止由 start-nginx.ps1 启动的 nginx（运行目录镜像版）。
.EXAMPLE
    .\stop-nginx.ps1
    .\stop-nginx.ps1 -RuntimeDir C:\tea-agent-web-nginx -Port 8088
#>
param(
  [string]$RuntimeDir = "",
  [int]$Port = 0
)

$ErrorActionPreference = 'Continue'

if ([string]::IsNullOrWhiteSpace($RuntimeDir)) {
  $RuntimeDir = Join-Path $env:LOCALAPPDATA 'tea-agent-web-nginx'
}
$nginxExe = Join-Path $RuntimeDir 'nginx.exe'

if (-not (Test-Path $nginxExe)) {
  Write-Host "[!] 运行目录未找到 nginx：$RuntimeDir" -ForegroundColor Yellow
  exit 0
}

# 优先优雅退出
if (Test-Path (Join-Path $RuntimeDir 'logs\nginx.pid')) {
  & $nginxExe -s quit -p "$RuntimeDir" -c 'conf/nginx.conf' 2>&1 | Out-Null
  Start-Sleep -Milliseconds 1000
}

# 兜底：按运行目录匹配进程强制结束
$procs = Get-CimInstance Win32_Process -Filter "Name='nginx.exe'" -ErrorAction SilentlyContinue |
  Where-Object { $_.ExecutablePath -and $_.ExecutablePath.StartsWith($RuntimeDir, 'OrdinalIgnoreCase') }

if ($procs) {
  foreach ($p in $procs) { Stop-Process -Id $p.ProcessId -Force -ErrorAction SilentlyContinue }
  Write-Host "[OK] 已结束 nginx 进程：$($procs.ProcessId -join ', ')" -ForegroundColor Green
} else {
  Write-Host '[OK] nginx 未在运行' -ForegroundColor Green
}

if ($Port -gt 0) {
  $still = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
  if ($still) { Write-Host "[!] 端口 $Port 仍被占用（PID $($still[0].OwningProcess)）" -ForegroundColor Yellow }
}