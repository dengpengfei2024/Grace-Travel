# 手工联调指南：IDEA + 浏览器(Swagger) + Postman

> 目标：不写一行测试代码，用三个工具完成"启动 → 冒烟 → 全链路"验证。
> 已提供的资产：`postman/tea-agent.postman_collection.json`（48 个请求）、`postman/tea-agent.postman_environment.json`、`scripts/api-test-1/2.ps1`（56 个自动化断言）。

---

## 0. 三个工具分别干什么

| 工具 | 用途 | 适合场景 |
|---|---|---|
| **IDEA** | 启动应用、看日志、打断点 | 排查"为什么 500/为什么超时" |
| **浏览器 + Swagger** | 零安装点接口、看字段 schema、Authorize | 5 分钟冒烟、演示 |
| **Postman** | 自动串 token/变量、断言、一键跑完整链路 | 回归验证、录屏演示 |

---

## 1. 前置检查（PowerShell，30 秒）

```powershell
# ① 中间件端口
Test-NetConnection 127.0.0.1 -Port 3306            # MySQL 本地
Test-NetConnection 127.0.0.1 -Port 6379      # Redis (VM)
Test-NetConnection 127.0.0.1 -Port 5672      # RabbitMQ (VM，可选)

# ② 关键环境变量是否已注册（只看长度，不打印值）
"Duffel_Test_Key len=" + [Environment]::GetEnvironmentVariable('Duffel_Test_Key','User').Length
"AI_DASHSCOPE_API_KEY len=" + [Environment]::GetEnvironmentVariable('AI_DASHSCOPE_API_KEY','Machine').Length

# ③ 库是否就绪（应输出 20 张表 / 5 员工 / 8 条款）
mysql -uroot -p"$TEA_DB_PASSWORD" -e "use tea_agent; select count(*) tables_cnt from information_schema.tables where table_schema='tea_agent';"
```

---

## 2. IDEA：配置与启动（一次配置，后面只用点绿三角）

### 2.1 打开与 SDK

1. `File → Open` → 选择 `backend/pom.xml`（或 `backend` 目录）→ `Open as Project`。
2. `File → Project Structure → Project`：**SDK = 17**（编译 target 17）；`Language level = 17`。
3. 等 Maven 自动导入（右下角进度条）。若没触发：右键 `pom.xml → Add as Maven Project`。

### 2.2 必查两项（否则编译报"找不到 getter"）

- `Settings → Build, Execution, Deployment → Compiler → Annotation Processors`：勾选 **Enable annotation processing**。
- 插件市场确认 **Lombok** 已启用（新版 IDEA 内置）。

### 2.3 Run Configuration（关键：VM options 与 env）

`Run → Edit Configurations → + → Application`：

| 项 | 值 |
|---|---|
| Name | `TeaAgent-8080` |
| Main class | `com.tea.agent.TeaAgentApplication` |
| Working directory | `$MODULE_WORKING_DIR$`（即 tea-agent 根目录，`./data/uploads` 会生成在这里） |
| **VM options** | `-Djava.net.preferIPv4Stack=true` ← **必须**，否则 Duffel 调用超时 |
| Environment variables | 见下表 |

```
TEA_DB_PASSWORD=********
TEA_REDIS_ENABLED=true
TEA_REDIS_HOST=127.0.0.1
TEA_REDIS_PASSWORD=********
TEA_DATA_MODE=live
TEA_DUFFEL_ENABLED=true
TEA_SUPPLIER_TIMEOUT_MS=25000
TEA_MQ_ENABLED=false
```

`Duffel_Test_Key` 与 `AI_DASHSCOPE_API_KEY` 是**系统级变量**，IDEA 启动时可能不继承，两种做法：
- 做法 A（推荐）：在 Environment variables 里直接粘贴值；
- 做法 B：先**完全退出 IDEA 再重开**，然后在 Environment variables 里写 `Duffel_Test_Key=$Duffel_Test_Key$`（IDEA 支持宏，但可靠性一般）。

### 2.4 启动成功标志

控制台出现：

```
Tomcat started on port 8080 (http) with context path '/'
Started TeaAgentApplication in x.xxx seconds
```

> 启动日志里出现 Mongo `Connection refused` 是**预期**（本项目未使用 MongoDB，快照走 MySQL JSON）。

### 2.5 建议断点（排查用）

| 断点 | 看什么 |
|---|---|
| `PolicyEngine#check` | 为什么判定 OVER_LIMIT / PASS |
| `SearchService#doSearch` | 各供应商耗时与 TIMEOUT |
| `ApprovalActionService#act` | 动作有没有推进状态机 |
| `DuffelBookingGateway#issue` | 为什么没出票（422 报文） |
| `GlobalExceptionHandler#handleOther` | 500 的真实堆栈 |

---

## 3. 浏览器 + Swagger：5 分钟冒烟

1. 打开 <http://localhost:8080/actuator/health> → 期望 `{"status":"UP"}`。
2. 打开 <http://localhost:8080/swagger-ui.html>。
3. **拿 token**（两个请求）：
   - `POST /api/v1/auth/sms-code`，body `{"phone":"13800000004"}` → 返回 `mockCode: "123456"`；
   - `POST /api/v1/auth/login`，body `{"phone":"13800000004","code":"123456"}` → 复制 `data.accessToken`。
4. 点右上角 **Authorize**，粘贴 token（**不要**加 `Bearer ` 前缀）→ Authorize → Close。
5. 按下面顺序点（Try it out → Execute）：

| # | 接口 | 期望 |
|---|---|---|
| 1 | `GET /api/v1/common/city-level?city=上海` | `cityLevel=TIER_1, iata=SHA` |
| 2 | `POST /api/v1/policies/check`（HOTEL 800 / TIER_1） | `result=OVER_LIMIT, excess=200.00` |
| 3 | `GET /api/v1/employee/trips/5001/plan-card` | 返回 `compliance/budget/risks/actions` |
| 4 | `GET /api/v1/ops/providers`（用管理员 token） | `duffel.configured=true` |
| 5 | `POST /api/v1/ops/providers/duffel/probe` | `ok=true, offers>0, currency=GBP` |

> Swagger 不适合看 SSE（`/agent/sessions/{id}/stream`），那一步用 Postman 或 `curl -N`。

---

## 4. Postman：一键跑 48 个请求

### 4.1 导入

1. Postman → `Import` → 拖入两个文件：
   - `postman/tea-agent.postman_collection.json`
   - `postman/tea-agent.postman_environment.json`
2. 右上角环境下拉选 **tea-agent local**（确认 `baseUrl = http://127.0.0.1:8080`）。
3. `Settings → General → Request timeout` 改为 **60000 ms**（Duffel 首包约 6s，默认 30s 偶尔不够）。

### 4.2 两种跑法

**跑法 A：Collection Runner（推荐）**
- 左侧集合 → 三个点 → **Run collection** → 取消勾选 "Delay"（搜索步骤内部已自带 4s 等待）→ **Run**。
- 结果面板逐条显示 PASS/FAIL；token 和 id 会自动写入环境变量，无需手工复制。

**跑法 B：手动逐个 Send**
按文件夹顺序：`00 连通性 → 01 认证 → 02 供应商 → 03 字典/制度 → 04 差旅/审批 → 05 草稿 → 06 搜索/下单 → 07 报销 → 08 Agent`。
每个文件夹里的请求有先后依赖（如先登录才能拿到 `empToken`），**不要跳**。

### 4.3 四个关键断言（跑完先看这四条）

| 断言 | 说明 |
|---|---|
| `duffel ok` | 真实 Duffel 沙箱连通且返回报价 |
| `OVER_LIMIT / excess=200` | 规则引擎判定正确 |
| 支付回调 `status=CONFIRMED` | 支付验签 + 出票成功 |
| 订单时间线含 `TICKETED` | Duffel 测试订单（hold）真实创建成功 |

### 4.4 看失败原因

- 请求面板 **Test Results**：哪条断言红了；
- `View → Show Postman Console`：看请求体/响应体/耗时（超时类问题在这里最直观）。
- 对照响应里的 `traceId` 去 IDEA 控制台搜同一 `traceId`，可直接定位后端日志。

---

## 5. 全链路预期结果（按 4 的顺序）

| 步骤 | 请求 | 期望关键字段 | 常见失败 |
|---|---|---|---|
| 认证 | `/auth/login` | `code=0`，有 `accessToken` | 30022（60s 内重复发码）→ 等 60s 或换 13800000005 |
| 供应商 | `/ops/providers/duffel/probe` | `ok=true, offers>0` | 超时 → 加 `-Djava.net.preferIPv4Stack=true`、Postman 超时 60s |
| 制度 | `/policies/check` | `OVER_LIMIT, excess=200.00` | 30011 规则未发布 → 重导 seed |
| 行程 | `/trips/5001/plan-card` | `compliance.result` 有值 | 500 → 检查时间序列化（已修复） |
| 确认 | `/plan-card/confirm` | `code=0` | 30007 → 版本号不一致，重新 GET 卡片 |
| 提交 | `/trips/5001/submit` | 有 `approvalId` | 30002 → 超标未填理由 |
| 审批 | `/approvals/{id}/actions` | `itemStatus=APPROVED` | 30016 → 已被处理（重跑前重导数据） |
| 搜索 | `/search/flights` → `GET /search/{id}` | `status=DONE`，供应商含 `SUP_DUFFEL=OK` | 首次慢 → 等 4~8s 再 GET |
| 比价 | `/search/{id}/compare` | `normalized` 非空 | 30005 → 搜索过期，重搜 |
| 校验 | `/quotes/{id}/verify` | `valid=true` | 30004 → 报价过期（10 分钟） |
| 下单 | `/bookings` | `orderNo`，同 key 复用 | 30008 → 差旅未审批（用 tripId 5002） |
| 支付回调 | `/open/pay/callback` | `status=CONFIRMED` | 40002 → 签名/金额不对（用 mock-sign 生成） |
| 出票 | `/bookings/{id}/timeline` | 含 `TICKETED` | Duffel 422 → 看日志（已自动刷新报价重试） |
| 报销 | `/expenses/reports/{id}/submit` | 有 `approvalId` | 30002 → 先 PUT 超标说明 |
| 发票 | `/invoices/upload` | `verifyStatus=PENDING` | 30009 → 发票已存在（正常查重） |
| Agent | `/agent/sessions/{id}/messages` | `status=SUCCEEDED` | 40003 → 检查 AI key |

---

## 6. 常见错误速查

| 现象 | 原因 | 处理 |
|---|---|---|
| 401 / `10001 缺少 Authorization` | 没 Authorize / 变量没赋值 | Swagger 点 Authorize；Postman 先跑登录 |
| `10002 token 过期` | token 2 小时有效 | 重新登录 |
| `30022 操作过于频繁` | 验证码 60s 限频 / 催办节流 | 等 60s；换手机号 |
| `30007 当前状态不允许` | 同一份数据被跑过一遍（trip 已 APPROVED） | 重导 `schema.sql + seed.sql` |
| `30004 报价已过期` | 搜索/快照 10 分钟过期 | 重新搜索 → 再下单 |
| Duffel 供应商 `TIMEOUT` | 首包 ~6s / IPv6 | VM 参数 + `TEA_SUPPLIER_TIMEOUT_MS=25000` + 重试 |
| `RedisConnectionFailure` | VM 未开/密码错 | `TEA_REDIS_ENABLED=false` 先跑通，或检查 6379 |
| 日志 `MongoSocketOpenException` | 未部署 Mongo（未使用） | 忽略 |
| 8080 被占用 | 上次进程没退 | `netstat -ano \| findstr :8080` → `taskkill /PID <pid> /F` |
| Swagger 页面 404 | 没启动成功 | 先看 `/actuator/health` |

---

## 7. 数据重置（重复演示必做）

```powershell
# 会 DROP 重建 20 张表并灌入演示数据
mysql -uroot -p"$TEA_DB_PASSWORD" --default-character-set=utf8mb4 -e "source sql/schema.sql"
mysql -uroot -p"$TEA_DB_PASSWORD" --default-character-set=utf8mb4 -e "source sql/seed.sql"
```

> Redis 里还有搜索/报价/幂等缓存，重复演示若遇到"报价还在但已过期"，等 2 分钟或换日期即可。

---

## 8. 3 分钟面试演示脚本（建议顺序）

1. Swagger 点 `/actuator/health` → 一句"服务已起"；
2. 登录 → 展示 JWT；
3. `/policies/check` 800 元酒店 → **规则引擎**给出 `OVER_LIMIT + 制度原文引用`（强调"LLM 不参与判定"）；
4. `/employee/trips/5001/plan-card` → 聚合视图（行程/报价/合规/预算/风险）；
5. Postman 跑 `06 搜索/下单` 文件夹 → 展示 **4 家供应商并行**、Duffel 真实报价折算 CNY、`TICKETED`；
6. `/ops/providers/duffel/probe` → 证明**真实外部 API 连通**；
7. 打开 `/ops/reconciliation` → 展示对账差异（说明为什么不用通用 MySQL MCP）。