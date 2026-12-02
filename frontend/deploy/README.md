# 前端静态部署（内置便携版 Nginx）

双击 **`启动前端.bat`** 即可：自动构建 → 启动 nginx → 打开 <http://127.0.0.1:8088>。
停止服务：双击 **`停止前端.bat`**。

## 为什么需要"运行目录"？

项目路径含中文时，Windows 版 nginx（窄字符 ANSI 程序）无法打开，
无法打开中文路径里的文件（报 `No mapping for the Unicode character`）。
因此 `start-nginx.ps1` 会把 `nginx.exe + conf + dist` 镜像到纯英文目录再启动：

```
%LOCALAPPDATA%\tea-agent-web-nginx\     ← 默认运行目录（可用 -RuntimeDir 改）
├── nginx.exe
├── conf\nginx.conf          （由 nginx.conf.template 生成）
├── conf\mime.types
├── logs\{access,error}.log, nginx.pid
└── dist\                    （构建产物镜像）
```

项目路径以后随便改都不影响运行；`dist` 每次启动会重新镜像（robocopy /MIR）。

## 常用命令

```powershell
cd frontend\deploy

.\start-nginx.ps1                                  # 默认 8088，/api 反代 127.0.0.1:8080
.\start-nginx.ps1 -Port 80 -Rebuild                # 换端口 + 强制重新构建
.\start-nginx.ps1 -Backend http://127.0.0.1:8080
.\stop-nginx.ps1                                   # 停止
```

参数：`-Port`（端口，默认 8088）、`-Backend`（后端地址）、`-Rebuild`（强制 pnpm build）、
`-SkipBuild`（跳过构建，直接用已有 dist）、`-RuntimeDir`（自定义纯英文运行目录）。

## 静态包与后端的关系

| 场景 | 做法 | 说明 |
| --- | --- | --- |
| 纯演示（无需后端） | `pnpm build`（默认 `VITE_USE_MOCK=true`） | 页面全部走内置 Mock，91 条路由，数据全在前端内存 |
| 连真实后端 | `pnpm build:real` 后再启动 nginx | `/api/v1/**` 由 nginx 反代到 Spring Boot；需先启动后端 8080 |

nginx 配置要点（`nginx/conf/nginx.conf.template`）：

- `try_files $uri $uri/ /index.html`：SPA 路由回退（刷新 `/trips/5002` 不会 404）
- `index.html` 不缓存，`assets/*` 长缓存（文件名带 hash）
- `/api/` 反代关闭 `proxy_buffering`，保证 Agent SSE 打字机不被缓冲
- `gzip` 开启，`client_max_body_size 20m` 支持发票图片上传