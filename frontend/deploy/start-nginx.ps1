<#
.SYNOPSIS
    一键启动：用项目内置的便携版 nginx 托管前端 dist，并把 /api 反代到后端。

.DESCRIPTION
    为什么要有"运行目录"？
      本机 nginx 是窄字符（ANSI）Windows 版，无法打开含中文的路径
      （路径带中文会报 No mapping for the Unicode character）。
      因此脚本会把 nginx.exe + 配置 + dist 镜像到纯英文运行目录再启动，
      项目路径以后再改都不会影响运行。

    运行目录默认：%LOCALAPPDATA%\tea-agent-web-nginx
    可用 -RuntimeDir 指定（必须是纯英文路径）。

    - 若 dist 不存在，会先执行 pnpm build（可用 -SkipBuild 跳过）
    - 生成 conf/nginx.conf（端口、后端地址可参数化）
    - 校验配置 -> 启动 nginx -> 打印访问地址

.EXAMPLE
    .\start-nginx.ps1                       # http://127.0.0.1:8088 -> 后端 127.0.0.1:8080
    .\start-nginx.ps1 -Port 80
    .\start-nginx.ps1 -Backend http://127.0.0.1:8080
    .\start-nginx.ps1 -Rebuild              # 强制重新构建
#>
param(
  [int]$Port = 8088,
  [string]$Backend = "http://127.0.0.1:8080",
  [string]$RuntimeDir = "",
  [switch]$Rebuild,
  [switch]$SkipBuild
)

# 原生命令（nginx/pnpm/robocopy）常把正常输出写到 stderr，用 Continue + 显式退出码判断
$ErrorActionPreference = 'Continue'

$deployDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$webDir = Split-Path -Parent $deployDir
$nginxExeSrc = Join-Path $deployDir 'nginx\nginx.exe'
$template = Join-Path $deployDir 'nginx\conf\nginx.conf.template'
$distDir = Join-Path $webDir 'dist'

function Write-Step($msg) { Write-Host "==> $msg" -ForegroundColor Cyan }
function Write-Ok($msg) { Write-Host "[OK] $msg" -ForegroundColor Green }
function Write-Warn($msg) { Write-Host "[!] $msg" -ForegroundColor Yellow }

# ---------- 0. 环境检查 ----------
if (-not (Test-Path $nginxExeSrc)) {
  throw "未找到便携版 nginx：$nginxExeSrc（请确认 deploy/nginx 目录完整）"
}

$existing = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($existing) {
  Write-Warn "端口 $Port 已被占用（PID $($existing[0].OwningProcess)），可能 nginx 已在运行。"
  Write-Warn "换个端口：.\start-nginx.ps1 -Port 8089；或先执行 .\stop-nginx.ps1"
  Start-Process "http://127.0.0.1:$Port"
  exit 0
}

# ---------- 1. 构建前端 ----------
$needBuild = $Rebuild -or (-not (Test-Path (Join-Path $distDir 'index.html')))
if ($needBuild -and -not $SkipBuild) {
  Write-Step '构建前端（pnpm build）...'
  if (-not (Get-Command pnpm -ErrorAction SilentlyContinue)) {
    throw '未找到 pnpm，请先安装 Node.js + pnpm，或手动构建后在 dist 就绪时重试'
  }
  Push-Location $webDir
  try {
    pnpm build
    if ($LASTEXITCODE -ne 0) { throw "构建失败（exit $LASTEXITCODE）" }
  } finally {
    Pop-Location
  }
  Write-Ok "构建完成：$distDir"
} elseif (-not (Test-Path (Join-Path $distDir 'index.html'))) {
  throw "dist 不存在且指定了 -SkipBuild：请先执行 pnpm build"
} else {
  Write-Ok "复用已有构建产物：$distDir"
}

# ---------- 2. 准备纯英文运行目录 ----------
if ([string]::IsNullOrWhiteSpace($RuntimeDir)) {
  $RuntimeDir = Join-Path $env:LOCALAPPDATA 'tea-agent-web-nginx'
}
if ($RuntimeDir -match '[^\x00-\x7F]') {
  Write-Warn "运行目录含非 ASCII 字符，nginx 无法访问，改用 C:\tea-agent-web-nginx"
  $RuntimeDir = 'C:\tea-agent-web-nginx'
}
Write-Step "准备运行目录：$RuntimeDir"
foreach ($sub in @('conf', 'logs', 'temp')) {
  New-Item -ItemType Directory -Force -Path (Join-Path $RuntimeDir $sub) | Out-Null
}
Copy-Item $nginxExeSrc (Join-Path $RuntimeDir 'nginx.exe') -Force
Copy-Item (Join-Path $deployDir 'nginx\conf\mime.types') (Join-Path $RuntimeDir 'conf\mime.types') -Force

# 镜像 dist（/MIR 会删除远端多余文件，保证构建产物一致）
$null = robocopy $distDir (Join-Path $RuntimeDir 'dist') /MIR /NFL /NDL /NJH /NJS /NP
if ($LASTEXITCODE -ge 8) { throw "拷贝 dist 失败（robocopy exit $LASTEXITCODE）" }

# ---------- 3. 生成配置 ----------
Write-Step "生成 nginx.conf（端口 $Port -> 后端 $Backend）..."
$conf = Get-Content $template -Raw -Encoding UTF8
$conf = $conf.Replace('__PORT__', "$Port").Replace('__BACKEND__', $Backend)
$confFile = Join-Path $RuntimeDir 'conf\nginx.conf'
[System.IO.File]::WriteAllText($confFile, $conf, (New-Object System.Text.UTF8Encoding($false)))

# ---------- 4. 校验配置 ----------
Write-Step '校验 nginx 配置（nginx -t）...'
$nginxExe = Join-Path $RuntimeDir 'nginx.exe'
$test = & $nginxExe -t -p "$RuntimeDir" -c 'conf/nginx.conf' 2>&1
if ($LASTEXITCODE -ne 0) {
  Write-Host ($test | Out-String) -ForegroundColor Red
  throw 'nginx 配置校验失败'
}
Write-Ok '配置校验通过'

# ---------- 5. 启动 ----------
Write-Step '启动 nginx...'
Start-Process -FilePath $nginxExe -ArgumentList @('-p', "`"$RuntimeDir`"", '-c', 'conf/nginx.conf') -WindowStyle Hidden
Start-Sleep -Milliseconds 1500

$listening = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if (-not $listening) {
  $errLog = Join-Path $RuntimeDir 'logs\error.log'
  if (Test-Path $errLog) { Get-Content $errLog -Tail 20 }
  throw "nginx 启动失败，请查看 $errLog"
}

Write-Ok "前端已启动：http://127.0.0.1:$Port"
Write-Host "    静态目录：$RuntimeDir\dist" -ForegroundColor DarkGray
Write-Host "    /api 反代：$Backend（后端未启动时，静态包自带 Mock 仍可完整演示）" -ForegroundColor DarkGray
Write-Host "    停止服务：.\stop-nginx.ps1" -ForegroundColor DarkGray

Start-Process "http://127.0.0.1:$Port"