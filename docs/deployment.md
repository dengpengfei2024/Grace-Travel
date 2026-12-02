# 部署与配置指南

> 面向本地运行与小型服务器部署。所有敏感配置均通过环境变量注入，仓库不含真实凭据。

## 一、环境要求

| 依赖 | 版本 | 必需 | 说明 |
| --- | --- | --- | --- |
| JDK | 17+ | ✅ | 编译目标 17 |
| Maven | 3.8+ | ✅ | 后端构建 |
| MySQL | 8.x | ✅ | 业务主库，需 20 张表 |
| Node.js | 20.19+ / 22.12+（推荐 22） | ✅ | 前端构建 |
| pnpm | 8+ | ✅ | 前端包管理 |
| Redis | 7+ | 可选 | 不启用时使用进程内缓存（单实例够用） |
| RabbitMQ | 3.13+ | 可选 | 默认关闭，事件走进程内事件总线 |

## 二、数据库初始化

```bash
mysql -uroot -p < backend/sql/schema.sql   # 建库建表（20 张）
mysql -uroot -p < backend/sql/seed.sql     # 演示数据（5 员工 / 制度 / 差旅 / 报销样例）
```

> 重置演示数据：重新执行以上两条即可（会覆盖同名表数据）。

## 三、后端启动

### 3.1 环境变量

复制 `backend/.env.example` 后按需填写，或在 IDE 运行配置 / 系统环境变量中设置。

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `TEA_DB_HOST` / `TEA_DB_PORT` / `TEA_DB_NAME` | `127.0.0.1` / `3306` / `tea_agent` | MySQL |
| `TEA_DB_USER` / `TEA_DB_PASSWORD` | `root` / 空 | MySQL 账号 |
| `TEA_REDIS_ENABLED` / `TEA_REDIS_HOST` / `TEA_REDIS_PASSWORD` | `true` / `127.0.0.1` / 空 | 关闭则走 `LocalCacheOps` |
| `TEA_MQ_ENABLED` / `TEA_MQ_*` | `false` / 见示例 | 开启需提供可用 vhost |
| `AI_DASHSCOPE_API_KEY` | `sk-placeholder` | 不填则 AI 能力降级 |
| `AI_BASE_URL` / `AI_CHAT_MODEL` | `https://dashscope.aliyuncs.com` / `qwen-plus` | OpenAI 兼容协议 |
| `Duffel_Test_Key` | 空 | 真实供应商沙箱 Token；不填走 Mock |
| `TEA_SUPPLIER_TIMEOUT_MS` | `12000` | 真实网络建议 25000 |
| `TEA_DATA_MODE` | `live` | `live` / `record` / `replay` |
| `TEA_JWT_SECRET` | 占位值 | **生产必须替换** |
| `TEA_SMS_MOCK` / `TEA_PAY_MOCK` | `true` | 短信、支付模拟开关 |
| `TEA_STORAGE_ROOT` | `./data` | 上传文件根目录 |

### 3.2 运行

```bash
cd backend
mvn -q -DskipTests package
java -jar target/tea-agent-*.jar
```

> 真实供应商调用若出现连接超时，追加 JVM 参数：`-Djava.net.preferIPv4Stack=true`。

### 3.3 验证

```bash
curl http://127.0.0.1:8080/actuator/health
curl http://127.0.0.1:8080/v3/api-docs
# 浏览器访问 Swagger UI
# http://127.0.0.1:8080/swagger-ui.html
```

登录拿 token（验证码固定 `123456`）：

```bash
curl -s -X POST http://127.0.0.1:8080/api/v1/auth/sms-code \
  -H "Content-Type: application/json" -d '{"phone":"13800000004"}'

curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"phone":"13800000004","code":"123456"}'
```

## 四、前端部署

### 4.1 开发模式

```bash
cd frontend
pnpm install
pnpm dev        # 纯 Mock，无需后端 → http://127.0.0.1:5173
pnpm dev:real   # 反向代理到 127.0.0.1:8080
```

### 4.2 静态部署（内置便携版 Nginx）

```bash
cd frontend
pnpm build              # 生成 dist（自带 Mock，可脱离后端演示）

cd deploy
.\start-nginx.ps1       # 构建 + 启动，默认 http://127.0.0.1:8088
.\stop-nginx.ps1
```

参数：

| 参数 | 说明 |
| --- | --- |
| `-Port 8088` | 监听端口 |
| `-Backend http://host:8080` | `/api` 反代目标 |
| `-Rebuild` | 强制重新构建 |
| `-SkipBuild` | 跳过构建，直接用已有 dist |

> Windows 版 Nginx 是 ANSI 程序，无法打开含中文的路径，因此脚本会把 `nginx.exe + conf + dist` 镜像到纯英文运行目录（默认 `%LOCALAPPDATA%\tea-agent-web-nginx`）再启动；项目路径怎么改都不影响运行。

### 4.3 任意静态服务器

`pnpm build` 产物是标准静态站点，可直接交给 Nginx / Caddy / OSS：

```nginx
location / { try_files $uri $uri/ /index.html; }          # SPA 回退
location /api/ { proxy_pass http://127.0.0.1:8080;        # 后端反代
                 proxy_buffering off; }                    # SSE 不缓冲
```

## 五、可选中间件

### Redis

```bash
# 本地或容器启动后设置
export TEA_REDIS_ENABLED=true
export TEA_REDIS_HOST=127.0.0.1
export TEA_REDIS_PASSWORD=<your-password>
```

### RabbitMQ

```bash
export TEA_MQ_ENABLED=true
export TEA_MQ_HOST=127.0.0.1
export TEA_MQ_USER=guest
export TEA_MQ_PASSWORD=guest
export TEA_MQ_VHOST=/
```

> 开启后事件由 `RabbitEventBus` 投递；关闭时使用 `InProcessEventBus`，功能不缺失（仅不具备跨进程投递能力）。

## 六、常见问题

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| 启动报 `Access denied for user` | 数据库账号/密码未注入 | 检查 `TEA_DB_*` 环境变量 |
| 接口返回 `10001` | 未登录或 token 过期 | 重新登录获取 token |
| 接口返回 `30022` | 验证码 60 秒内重复发送 | 等待 60 秒或换手机号 |
| 接口返回 `30007` | 单据状态不允许该操作 | 重新执行 `seed.sql` 或换单据 |
| 接口返回 `30004` | 报价已过期（快照超时） | 重新搜索比价 |
| 供应商调用超时 | 网络/默认超时偏小 | 设置 `TEA_SUPPLIER_TIMEOUT_MS=25000`，并加 `-Djava.net.preferIPv4Stack=true` |
| PDF 导出中文乱码 | 字体未加载 | 确认 `resources/fonts` 下 Noto Sans SC 存在 |
| 前端 401 后跳登录 | token 失效机制 | 正常行为，重新登录 |
| Nginx 启动报 `No mapping for the Unicode character` | 项目路径含中文 | 使用 `start-nginx.ps1`（自动镜像到英文运行目录）|

## 七、安全须知

- 仓库与默认配置**不含**任何真实账号密码；请勿把本地 `.env` 提交到版本库（已在 `.gitignore` 中忽略）。
- 生产部署必须替换 `TEA_JWT_SECRET`、`TEA_PAY_SECRET`，并关闭 `TEA_SMS_MOCK` / `TEA_PAY_MOCK`。
- 真实供应商（Duffel）仅使用**沙箱**环境；大模型 Key 建议通过密钥管理服务注入。
- 上传文件目录（`TEA_STORAGE_ROOT`）需限制访问权限，避免发票等敏感文件被公网直接访问。