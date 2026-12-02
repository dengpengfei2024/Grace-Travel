# tea-agent · 差旅审批 + 报销 + 企业比价一体化 Agent（后端）

> 员工说"下周去上海出差三天，预算 3000"，Agent 完成 **抽取 → 合规校验 → 查价比价 → 审批 → 预订 → 报销归集**。
> 核心主张：**判定不进 LLM**。制度判定交给规则引擎（可审计、可复现），LLM 只做抽取与解释。

## 0. 本轮升级（v1.1.1，向"真实企业项目"靠拢）

| 升级 | 内容 | 位置 |
|---|---|---|
| 真实数据三态 | `live / record / replay`，真实 API 可录制回放，断网也能演示 | `infra/data/*`、`fixtures/*` |
| Amadeus 通道 | **官方已暂停自助注册**，代码保留但默认关闭（有生产凭证可开启） | `module/search/amadeus/*` |
| **Duffel 接入（主力真实数据）** | test mode：真实航班报价（多航司）+ **测试订单/出票**；token 走环境变量 `Duffel_Test_Key`，不产生费用 | `module/booking/duffel/*` |
| 机场/城市字典 | `airports.csv` 静态真实数据集，替换硬编码城市列表（城市等级/IATA/时区） | `search/airport/*`、`data/airports.csv` |
| PDF 解析 | 制度 PDF + 数电票 PDF 文本层解析（PDFBox 3.0.8），扫描件再降级视觉 OCR | `infra/data/PdfTextExtractor`、`invoice/PdfInvoiceParser` |
| 对账能力 | 报销单 ↔ 费用项 ↔ 发票 ↔ 订单 四方核对（只读，替代危险的通用 MySQL MCP） | `ops/ReconciliationService` |
| MCP 命名空间 | 1 个 Server、5 个命名空间、11 个只读工具（policy_/supplier_/booking_/expense_/invoice_/reconcile_） | `module/mcp/TeaMcpTools` |

---

## 1. 技术栈

| 层 | 选型 |
|---|---|
| 语言 / 框架 | Java 17 · Spring Boot 3.5.10 · Spring MVC(SseEmitter) |
| AI | Spring AI 1.1.8（OpenAI 兼容协议 → DashScope / DeepSeek / Ollama 可切换）· Tool Calling · MCP Server |
| 存储 | MySQL 8（MyBatis-Plus）· Redis 8（幂等/限流/单飞/缓存，可降级进程内）· MongoDB（会话快照，默认关闭） |
| 真实数据源 | **Duffel（test mode，多航司真实报价）** · open.er-api 汇率 · airports.csv 机场/城市字典（Amadeus 通道保留但默认关闭） |
| 文档解析 | PDFBox 3.0.8（制度 PDF / 数电票 PDF 文本层）· POI（docx/xlsx） |
| 消息 | RabbitMQ 3.13（事件总线，默认关闭 → 进程内事件） |
| 导出 | Apache POI（XLSX）· OpenPDF 2.0.5（`com.lowagie`，兼容 Java 17）+ 思源黑体子集（PDF） |
| 文档 / 观测 | springdoc-openapi 2.10 · Actuator · 自研 `/ops/*` 指标 |

## 2. 目录结构

```
backend/
├─ pom.xml
├─ sql/
│  ├─ schema.sql          # 20 张表
│  └─ seed.sql            # 演示数据（员工/制度/规则/模板/差旅/发票）
├─ ../docs/                  # 架构 / 接口契约 / 测试报告（仓库根 docs）
│  └─ travel-policy-sample.md  # 制度上传演示样例
└─ src/main/java/com/tea/agent/
   ├─ common/    统一响应 Result / ErrorCode(30014~30026) / 全局异常 / JSON / 金额
   ├─ config/    AppProps / MyBatis / AI(ChatClient+工具) / 核心配置
   ├─ security/  JWT / 拦截器 / UserContext（userId+tenantId+role）
   ├─ infra/     CacheOps(Redis|本地) / 幂等 / 限流 / 单飞 / 事件总线(MQ|进程内) / 数据三态(live·record·replay) / PDF 文本提取
   ├─ entity & mapper  (20 张表)
   └─ module/
      ├─ auth     验证码(Mock)+JWT
      ├─ org      员工/部门/预算
      ├─ policy   制度上传→抽取→发布→规则引擎→解释
      ├─ search   多供应商并行→归一化比价→报价快照→二次校验
      ├─ trip     差旅申请→行程卡片→确认快照→提交审批→常用模板
      ├─ draft    双模入口（表单/对话）→ 槽位 → commit
      ├─ approval 统一动作/意见(可见性+回复链)/批量/自动规则/SLA/代理
      ├─ booking  幂等下单→Mock支付→回调验签→超时释放→Saga 补偿
      ├─ expense  归集/明细/报销审批/补充要求/发票问题/导出
      ├─ invoice  上传→OCR(可降级)→查验→查重
      ├─ chat     会话/单飞/SSE/断点恢复
      ├─ ai       ChatClient 装配 + 9 个 @Tool（含真实网络汇率）
      ├─ mcp      MCP Server 只读工具（11 个，5 个命名空间）
      └─ ops      运行记录/单飞监控/指标/模型切换/对账（只读）
```

## 3. 启动

### 3.1 前置

| 组件 | 必需 | 说明 |
|---|---|---|
| JDK 17 + Maven 3.9 | ✅ | 编译运行 |
| MySQL 8 | ✅ | 默认 `127.0.0.1:3306`，库 `tea_agent` |
| Redis | ⭕ 推荐 | 默认连 VM `127.0.0.1:6379`；连不上可 `TEA_REDIS_ENABLED=false` 走进程内 |
| DashScope Key | ⭕ 推荐 | 不配也能跑（降级为规则引擎 + 模板回复） |
| RabbitMQ | ❌ 可选 | 默认关闭，开启后事件走 MQ |
| MongoDB | ❌ 可选 | 默认关闭，快照存 MySQL JSON |

### 3.2 初始化数据库

```powershell
cd "...\Travel-expence-manager\tea-agent"
mysql -uroot -p<密码> < sql\schema.sql
mysql -uroot -p<密码> < sql\seed.sql
```

### 3.3 环境变量（PowerShell）

```powershell
$env:TEA_DB_HOST='127.0.0.1'
$env:TEA_DB_PORT='3306'
$env:TEA_DB_NAME='tea_agent'
$env:TEA_DB_USER='root'
$env:TEA_DB_PASSWORD='<你的密码>'

# Redis（VM）：没有就 TEA_REDIS_ENABLED=false 走进程内
$env:TEA_REDIS_ENABLED='true'
$env:TEA_REDIS_HOST='127.0.0.1'
$env:TEA_REDIS_PASSWORD='<your-redis-password>'

# 模型：AI_BASE_URL 只填 host（兼容模式路径由 spring.ai.openai.chat.completions-path 提供）
$env:AI_DASHSCOPE_API_KEY=[Environment]::GetEnvironmentVariable('AI_DASHSCOPE_API_KEY','Machine')
$env:AI_BASE_URL='https://dashscope.aliyuncs.com'
$env:AI_CHAT_MODEL='qwen-plus'

# Duffel 沙箱（已注册为用户级环境变量，直接读取）
$env:Duffel_Test_Key=[Environment]::GetEnvironmentVariable('Duffel_Test_Key','User')
$env:TEA_DUFFEL_ENABLED='true'

# 真实供应商调用参数（沙箱报价首包 ~6s）
$env:TEA_SUPPLIER_TIMEOUT_MS='25000'
$env:TEA_DATA_MODE='live'          # live | record | replay

# 可选：RabbitMQ（实测 vhost 用 /，队列会自动声明）
$env:TEA_MQ_ENABLED='false'        # 置 true 走 MQ；vhost 默认 /tea，VM 上若无该 vhost 用 TEA_MQ_VHOST=/
$env:TEA_MQ_VHOST='/'
$env:TEA_MONGO_ENABLED='false'
```

### 3.4 运行

```powershell
# 方式一：直接跑 jar（推荐，已验证）
java "-Djava.net.preferIPv4Stack=true" -jar target/tea-agent-1.1.0.jar --server.port=8080

# 方式二：Maven
mvn -q spring-boot:run
```

> **必须加** `-Djava.net.preferIPv4Stack=true`：否则访问 `api.duffel.com` 会因 IPv6 解析超时导致供应商 TIMEOUT。
> 用 IDEA 启动时，把该参数加到 VM options，并在 Run Configuration 里补 `Duffel_Test_Key` / `AI_DASHSCOPE_API_KEY`。

- Swagger：<http://localhost:8080/swagger-ui.html>（先登录拿 token → 右上角 **Authorize** 粘贴 → 再点接口）
- 健康检查：<http://localhost:8080/actuator/health>
- 供应商自检：`GET /api/v1/ops/providers`、`POST /api/v1/ops/providers/duffel/probe`
- 自动化用例：`scripts/api-test-1.ps1` + `scripts/api-test-2.ps1`（见 [docs/TEST-REPORT.md](../docs/test-report.md)）
- **Postman 集合**：`postman/tea-agent.postman_collection.json`（48 个请求，自动串 token/变量）+ `postman/tea-agent.postman_environment.json`
- **手工联调指南**（IDEA + 浏览器 + Postman 全流程、预期结果、错误速查）：[docs/MANUAL-TEST-GUIDE.md](../docs/manual-test-guide.md)

### 3.5 构建与联调验证（已执行）

| 验证 | 结果 |
|---|---|
| `mvn compile` | ✅ BUILD SUCCESS（target 17；120 个源文件 / 9444 行 / 140 个端点） |
| `mvn package` | ✅ BUILD SUCCESS，产出 `target/tea-agent-1.1.0.jar`（99.3 MB） |
| **接口联调** | ✅ **56/56 用例通过**（MySQL + Redis + RabbitMQ + Duffel 真实沙箱 + DashScope 全接入） |

联调覆盖：认证/JWT、城市字典、制度判定与解释（AI）、行程卡片/确认/提交、审批摘要/意见可见性/统一动作、双模草稿、搜索/比价/二次校验、幂等下单/支付回调/Duffel 测试出票、报销全链路（两级审批）、发票 OCR/查重、运维/对账/供应商自检、Agent 会话/SSE/断点恢复。

> 详细证据、环境参数与**联调中修复的 7 个问题**见 [docs/TEST-REPORT.md](../docs/test-report.md)。
> 复现脚本：`scripts/api-test-1.ps1`（23 例）+ `scripts/api-test-2.ps1`（33 例）。

> 说明：运行期发现两处必须的启动参数——
> ① JVM 加 `-Djava.net.preferIPv4Stack=true`（否则访问 Duffel 因 IPv6 解析超时）；
> ② `TEA_SUPPLIER_TIMEOUT_MS=25000`（沙箱报价首包约 6s，默认 12s 会误判 TIMEOUT）。

> 说明：编译期发现并修复了两处版本坑——
> ① OpenPDF 3.0.5 字节码为 Java 21（class 65），与 `release 17` 不兼容 → 降级 2.0.5（`com.lowagie.text`，class 61）；
> ② Spring Boot 3.5.10 的 record 组件与私有方法同名会触发"record 存取方法无效" → 已重命名。
> 这些是**静态可验证**的，与 MySQL/Redis 是否启动无关。

---

## 4. 测试验证手操流程（按顺序执行）

> **两种验证方式**：
> ① 自动化（推荐）：`powershell -File scripts\api-test-1.ps1` + `scripts\api-test-2.ps1`，56 个用例逐条 PASS/FAIL，见 [docs/TEST-REPORT.md](../docs/test-report.md)；
> ② 手工（下面是 curl 步骤，适合演示与面试）。

> 所有 `/api/**` 接口需 `Authorization: Bearer <token>`。金额一律字符串（如 `"800.00"`）。
> 演示账号见下表，验证码 Mock 固定 **123456**（`/auth/demo-accounts` 也可查）。

| 角色 | 手机号 | 姓名 |
|---|---|---|
| TENANT_ADMIN | 13800000001 | 王管理 |
| FINANCE | 13800000002 | 赵财务 |
| APPROVER | 13800000003 | 李经理 |
| EMPLOYEE | 13800000004 | 张三 |

### 步骤 0：登录拿 token

```powershell
# 1) 取验证码（响应里的 mockCode 即 123456）
curl -s -X POST http://localhost:8080/api/v1/auth/sms-code -H "Content-Type: application/json" -d '{"phone":"13800000004"}'

# 2) 登录（换成 13800000001/2/3 可拿不同角色 token）
$login = curl -s -X POST http://localhost:8080/api/v1/auth/login -H "Content-Type: application/json" -d '{"phone":"13800000004","code":"123456"}' | ConvertFrom-Json
$emp = $login.data.accessToken
$env:EMP_TOKEN=$emp

# 3) 当前用户
curl -s http://localhost:8080/api/v1/auth/me -H "Authorization: Bearer $emp"
```

**预期**：`code=0`，返回 `accessToken`、`refreshToken`、`user.role`。

### 步骤 1：制度域（上传 → 抽取 → 发布 → 判定 → 解释）

```powershell
# 用管理员 token
$admin = (curl -s -X POST http://localhost:8080/api/v1/auth/login -H "Content-Type: application/json" -d '{"phone":"13800000001","code":"123456"}' | ConvertFrom-Json).data.accessToken

# 1.1 上传制度（txt/md/docx；PDF 解析未接入，见第 6 节）
curl -s -X POST http://localhost:8080/api/v1/admin/policies/documents `
  -H "Authorization: Bearer $admin" `
  -F "file=@../docs/travel-policy-sample.md" -F "title=差旅费用管理办法（上传测试）"
# 记下返回 docId

# 1.2 查看抽取结果（clauses + ruleDsl + confidence + sourceRef）
curl -s "http://localhost:8080/api/v1/admin/policies/documents/<docId>/extraction" -H "Authorization: Bearer $admin"

# 1.3 发布版本（冲突检测：同类别同城市区间限额不同会报 30012）
curl -s -X POST "http://localhost:8080/api/v1/admin/policies/documents/<docId>/publish" -H "Authorization: Bearer $admin"

# 1.4 合规预检：800 元酒店在一线城市 → OVER_LIMIT + excess 200 + 制度引用
curl -s -X POST http://localhost:8080/api/v1/policies/check -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"employeeId":1004,"tripType":"DOMESTIC","cityLevel":"TIER_1","items":[{"category":"HOTEL","amount":"800.00","currency":"CNY","date":"2026-11-24"}]}'

# 1.5 制度解释（RAG 降级版：无 key 时返回条款原文，degraded=true）
curl -s -X POST http://localhost:8080/api/v1/policies/explain -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"question":"上海住宿标准是多少","context":{"cityLevel":"TIER_1"}}'
```

**预期**：1.4 返回 `result=OVER_LIMIT`、`violations[0].excess="200.00"`、`citations` 非空。
（种子数据已发布一版制度，跳过 1.1~1.3 也能直接测 1.4/1.5。）

### 步骤 2：双模入口（表单 + 对话共用一份草稿）

```powershell
# 2.1 表单定义
curl -s http://localhost:8080/api/v1/employee/forms/TRIP_APPLY -H "Authorization: Bearer $emp"

# 2.2 建草稿
$d = (curl -s -X POST http://localhost:8080/api/v1/employee/drafts -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"scene":"TRIP_APPLY","mode":"CHAT"}' | ConvertFrom-Json).data
$draftId = $d.draftId; $ver = $d.version

# 2.3 自然语言抽取（关键演示：中文相对时间 → ISO 日期）
curl -s -X POST "http://localhost:8080/api/v1/employee/drafts/$draftId/extract" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"text":"下周去上海出差三天，预算 3000","mergeStrategy":"FILL_ONLY"}'
# 预期：slots 含 trip.destination=上海 / startDate / endDate / budgetAmount，missingKeys 含 trip.origin、trip.purpose

# 2.4 表单补字段（source=FORM 优先级最高，不会被 AI 覆盖）
curl -s -X PATCH "http://localhost:8080/api/v1/employee/drafts/$draftId/slots" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d "{\"expectedVersion\":$ver,\"slots\":[{\"key\":\"trip.origin\",\"value\":\"北京\"},{\"key\":\"trip.purpose\",\"value\":\"客户现场实施\"}]}"

# 2.5 提交（低置信字段未确认会返回 30025；补 confirmLowConfidence=true 再试）
curl -s -X POST "http://localhost:8080/api/v1/employee/drafts/$draftId/commit" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"expectedVersion":<新版本>,"target":"TRIP","confirmLowConfidence":true}'
```

**验证幂等**：同一个 `draftId` 再 commit 一次，返回同一 `bizId`（不会重复建单）。

### 步骤 3：行程卡片 → 确认快照（防"确认后变价"）

```powershell
curl -s "http://localhost:8080/api/v1/employee/trips/5001/plan-card" -H "Authorization: Bearer $emp"
# 预期：segments + compliance（OVER_LIMIT）+ budget（剩余额度）+ risks + actions

# 超标必须带原因（≥10 字）
curl -s -X POST "http://localhost:8080/api/v1/employee/trips/5001/plan-card/confirm" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"planCardVersion":1,"accepted":true,"acceptedOverLimit":true,"overLimitReason":"客户指定酒店，超出部分个人承担"}'
```

### 步骤 4：提交审批 + 统一动作 + 意见可见性

```powershell
# 4.1 提交（内部自动跑制度校验）
curl -s -X POST "http://localhost:8080/api/v1/employee/trips/5001/submit" -H "Authorization: Bearer $emp"
# 记下 approvalId

# 4.2 审批人看摘要（一次返回申请人/金额/合规/风险/意见/动作）
$appr = (curl -s -X POST http://localhost:8080/api/v1/auth/login -H "Content-Type: application/json" -d '{"phone":"13800000003","code":"123456"}' | ConvertFrom-Json).data.accessToken
curl -s "http://localhost:8080/api/v1/employee/approvals/<approvalId>/summary" -H "Authorization: Bearer $appr"

# 4.3 意见模板推荐（命中规则的高级推荐 score≈0.92）
curl -s "http://localhost:8080/api/v1/employee/approvals/<approvalId>/opinion-suggestions" -H "Authorization: Bearer $appr"

# 4.4 统一动作：驳回（意见必填 ≥5 字；响应直接带 opinions[]）
curl -s -X POST "http://localhost:8080/api/v1/approvals/<approvalId>/actions" `
  -H "Authorization: Bearer $appr" -H "Content-Type: application/json" -H "Idempotency-Key: act-001" `
  -d '{"action":"REJECT","opinion":{"content":"酒店 800 元/晚超过一线城市 600 元标准，请改选或提交特批说明。","visibility":"PUBLIC","templateId":7001},"expectedVersion":0}'

# 4.5 幂等：同 Idempotency-Key 再发一次 → 返回首次结果（不会二次推进流程）
# 4.6 意见列表 + 可见性：用员工 token 查不到 FINANCE_ONLY 意见
curl -s "http://localhost:8080/api/v1/opinions?bizType=TRIP&bizId=5001" -H "Authorization: Bearer $emp"

# 4.7 回复链：对意见回复（depth=1），再回复一次自动折叠到 depth=2
curl -s -X POST http://localhost:8080/api/v1/opinions -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"bizType":"TRIP","bizId":5001,"content":"收到，我改选 580 元房型后重新提交。","parentId":<opinionId>,"visibility":"PUBLIC"}'
```

**可见性验证**：用财务 token 发一条 `visibility=FINANCE_ONLY` 的意见，员工列表里看不到；员工直接按 id 访问返回 `30015`。

### 步骤 5：批量审批 + 自动审批规则

```powershell
# 5.1 规则试跑（不落库，返回命中数与样例）
$rule = (curl -s http://localhost:8080/api/v1/admin/approval-rules -H "Authorization: Bearer $admin" | ConvertFrom-Json).data[0].ruleId
curl -s -X POST "http://localhost:8080/api/v1/admin/approval-rules/$rule/dry-run" -H "Authorization: Bearer $admin" -H "Content-Type: application/json" -d '{"sampleSize":100}'

# 5.2 批量审批（≤100；atomic=true 时全成功或全回滚）
curl -s -X POST http://localhost:8080/api/v1/employee/approvals/batch -H "Authorization: Bearer $appr" -H "Content-Type: application/json" `
  -d '{"atomic":false,"items":[{"approvalId":<id1>,"action":"APPROVE","opinion":{"content":"同意"}},{"approvalId":<id2>,"action":"REJECT","opinion":{"content":"预算不足，请压缩行程"}}]}'
```

**自动审批验证**：新建一笔金额 ≤2000 且合规 PASS 的差旅并提交，`approval_item.status` 应为 `AUTO_APPROVED`、`auto_decided=1`、`rule_id=8001`。

### 步骤 6：搜索 → 比价 → 二次校验 → 下单 → 支付 → 回调

```powershell
# 6.1 搜索（异步：先 PENDING，稍后 GET 取结果）
$s = (curl -s -X POST http://localhost:8080/api/v1/search/flights -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"from":"PEK","to":"SHA","date":"2026-11-24"}' | ConvertFrom-Json).data
Start-Sleep -Milliseconds 800
$r = (curl -s "http://localhost:8080/api/v1/search/$($s.searchId)" -H "Authorization: Bearer $emp" | ConvertFrom-Json).data
# 预期：suppliers 3 家均 OK，options 3 条（含 quoteId）

# 6.2 比价：SUP_B 便宜但不含行李 → comparablePrice 更高 + diffFactors
curl -s -X POST "http://localhost:8080/api/v1/search/$($s.searchId)/compare" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"limitAmount":"1500.00"}'

# 6.3 二次校验
curl -s -X POST "http://localhost:8080/api/v1/quotes/<quoteId>/verify" -H "Authorization: Bearer $emp" -H "Idempotency-Key: v-1"

# 6.4 下单（必须幂等键；差旅需 APPROVED）
curl -s -X POST http://localhost:8080/api/v1/bookings -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -H "Idempotency-Key: bk-001" `
  -d '{"quoteId":"<quoteId>","tripId":5002,"passengers":[{"name":"张三","idNo":"***"}],"contact":{"name":"张三","phone":"138****0004"}}'
# 同 key 再调一次 → 返回同一 orderNo（idempotentReplay=true）

# 6.5 支付（Mock）
curl -s -X POST "http://localhost:8080/api/v1/bookings/<bookingId>/pay" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"channel":"ALIPAY"}'
# 记 tradeNo

# 6.6 生成回调签名并回调（验签 + 金额校验 + tradeNo 幂等）
$sign = (curl -s "http://localhost:8080/api/v1/open/pay/mock-sign?orderNo=<orderNo>&tradeNo=<tradeNo>&amount=<金额>" | ConvertFrom-Json).data.sign
curl -s -X POST http://localhost:8080/api/v1/open/pay/callback -H "Content-Type: application/json" `
  -d "{\"orderNo\":\"<orderNo>\",\"tradeNo\":\"<tradeNo>\",\"amount\":\"<金额>\",\"sign\":\"$sign\"}"
# 再回调一次 → idempotentReplay=true；篡改金额或签名 → 40002
```

**超时释放验证**：下单后不支付，等 60 秒（定时任务）或下次启动后调用 `GET /bookings/{id}`，状态应为 `CANCELLED`，差旅回到 `APPROVED`。

### 步骤 7：报销（一键归集 → 缺票 → 提交 → 补充 → 导出）

```powershell
# 7.1 一键报销预检（dryRun 默认 true，不落库）
curl -s -X POST "http://localhost:8080/api/v1/employee/trips/5001/quick-reimburse" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"dryRun":true}'
# 预期：canSubmit=false + missingInvoices + policyCheck(OVER_LIMIT)

# 7.2 缺票清单
curl -s "http://localhost:8080/api/v1/employee/expenses/missing-invoices?tripId=5001" -H "Authorization: Bearer $emp"

# 7.3 真正生成报销单（同 tripId 幂等）
curl -s -X POST http://localhost:8080/api/v1/expenses/reports -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"tripId":5001,"autoCollect":true}'

# 7.4 加费用项 → 提交（OVER_LIMIT 且无超标说明 → 30002）
curl -s -X POST "http://localhost:8080/api/v1/expenses/reports/<reportId>/items" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" `
  -d '{"category":"MEAL","amount":"380.00","date":"2026-11-25"}'

# 7.5 财务发起补充要求（blocking=true → 报销单 NEED_SUPPLEMENT）
curl -s -X POST "http://localhost:8080/api/v1/expenses/reports/<reportId>/supplement-requests" -H "Authorization: Bearer $fin" -H "Content-Type: application/json" `
  -d '{"blocking":true,"items":[{"category":"MEAL","reason":"缺少餐饮发票","requiredFields":["invoiceId"]}],"opinion":{"content":"请补充 11-25 餐饮发票"}}'

# 7.6 员工提交补充材料 → 回到 APPROVING
curl -s -X POST "http://localhost:8080/api/v1/expenses/reports/<reportId>/supplement-requests/<sid>/submit" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"items":[{"category":"MEAL","attachments":["https://example.com/a.png"]}]}'

# 7.7 导出 XLSX / PDF
curl -s -o report.xlsx "http://localhost:8080/api/v1/expenses/reports/<reportId>/export?format=XLSX" -H "Authorization: Bearer $emp"
curl -s -o report.pdf  "http://localhost:8080/api/v1/expenses/reports/<reportId>/export?format=PDF"  -H "Authorization: Bearer $emp"
```

### 步骤 8：发票（OCR 可降级 + 查重）

```powershell
# 8.1 上传（不传 key 时 OCR 跳过，字段走 manual 参数；有 key 时自动识别）
curl -s -X POST http://localhost:8080/api/v1/invoices/upload -H "Authorization: Bearer $emp" `
  -F "file=@samples/invoice-sample-hotel.png" -F "invoiceCode=033001900111" -F "invoiceNo=01234567" -F "amount=1280.00" -F "taxAmount=72.45"

# 8.2 查验 + 查重（与种子发票同代码同号码 → DUPLICATED）
curl -s -X POST http://localhost:8080/api/v1/invoices/verify -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"invoiceIds":[<新建invoiceId>]}'
```

### 步骤 9：Agent 对话（单飞 / SSE / 断点恢复）

```powershell
# 9.1 建会话
$sess = (curl -s -X POST http://localhost:8080/api/v1/agent/sessions -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -d '{"scene":"TRIP_PLAN"}' | ConvertFrom-Json).data
# 记 sessionId（形如 s_<id>）

# 9.2 发消息（未配置 key 时走确定性降级，仍返回抽取结果与下一步）
curl -s -X POST "http://localhost:8080/api/v1/agent/sessions/$($sess.sessionId)/messages" -H "Authorization: Bearer $emp" -H "Content-Type: application/json" -H "Idempotency-Key: msg-001" `
  -d '{"content":"下周去上海出差三天，预算 3000","clientMsgId":"msg-001"}'

# 9.3 SSE 流（浏览器/curl -N 观察 token 与 done 事件）
curl -N "http://localhost:8080/api/v1/agent/sessions/$($sess.sessionId)/stream?runId=<runId>" -H "Authorization: Bearer $emp"

# 9.4 断点恢复（返回 snapshotVersion + slots + 最近消息数）
curl -s -X POST "http://localhost:8080/api/v1/agent/sessions/$($sess.sessionId)/resume" -H "Authorization: Bearer $emp"

# 9.5 单飞验证：并发连发 3 次同一消息，后两次返回 REPLAYED（同一 runId，不重复扣费）
```

### 步骤 10：MCP（可选）

- 服务端默认开启：`spring.ai.mcp.server.protocol=STREAMABLE`，端点 `POST/GET /mcp`。
- 用 MCP Inspector 或任意 MCP 客户端连接 `http://localhost:8080/mcp`，`tools/list` 应返回 7 个只读工具：
  `policy_check`、`policy_explain`、`search_offers`、`compare_offers`、`get_quote`、`list_my_trips`、`pending_approvals`。
- 客户端接外部 fetch MCP：`TEA_MCP_CLIENT_ENABLED=true`（需本机有 `uvx` 与 `mcp-server-fetch`），配置见 `src/main/resources/mcp-servers.json`。

### 步骤 11：运维观测

```powershell
curl -s http://localhost:8080/api/v1/ops/metrics -H "Authorization: Bearer $admin"
curl -s http://localhost:8080/api/v1/ops/agent/runs -H "Authorization: Bearer $admin"
curl -s http://localhost:8080/api/v1/ops/single-flight -H "Authorization: Bearer $admin"
curl -s http://localhost:8080/api/v1/ops/models -H "Authorization: Bearer $admin"
```

---

## 4.5 真实数据分层与三态（live / record / replay）

把"真实"分成三层，每层都有明确的来源与降级策略：

| 层 | 数据 | 来源 | 真实性 | 降级 |
|---|---|---|---|---|
| 参考数据 | 汇率 | `open.er-api.com` | 生产可用真数据 | 内置汇率 |
| 参考数据 | 机场/城市/等级/时区 | `classpath:data/airports.csv`（公开机场数据集） | 真实静态数据 | 空字典 |
| 交易数据 | 航班报价 | **Duffel test mode**（多航司真实报价，币种自动折算 CNY） | **真实 API + 沙箱库存** | Mock 3 家供应商 |
| 交易数据 | 酒店报价 | Duffel Stays 对该 token 返回 403；OSM 公众接口本机不可达 | ❌ 暂不可得 | Mock 酒店（真实城市/等级来自 airports.csv） |
| 交易数据 | 测试下单/出票 | Duffel test mode（`duffel_test_` token + 航司 sandbox） | **真实 API 调用，不产生费用** | Mock 出票网关 |
| 业务单据 | 制度文件 | 上传真实 docx/pdf（PDF 走文本层） | 真实文档 | 内置样例 |
| 业务单据 | 发票 | 数电票 PDF 文本层解析 / 图片走视觉 OCR | 真实字段 | 人工补录 |
| 业务数据 | 员工/预算/审批/报销 | 自有 MySQL | 真实 | — |

**三态开关**（`tea.data.mode`）适配"演示可重复"与"链路真实"两种诉求：

```yaml
tea:
  data:
    mode: live     # live 真实调用 | record 录制到 fixtures | replay 回放（断网演示）
```

| 模式 | 行为 | 用途 |
|---|---|---|
| `live` | 直接调真实 API | 证明链路真实 |
| `record` | 调真实 API 并落盘 `./data/fixtures/{key}.json` | 采集演示素材 |
| `replay` | 只读 `classpath:fixtures/{key}.json`，零网络 | 面试现场断网/限流兜底 |

已内置回放样本：`fixtures/duffel/offer-requests.json`（**真实录制**：Hong Kong Airlines / Air China 报价）、`fixtures/duffel/orders.json`。
切到 `TEA_DATA_MODE=replay` 后，即使没有任何供应商凭证，搜价/下单链路也能完整跑通。

**接入真实供应商（可选，约 30 分钟）**

```powershell
# Duffel：dashboard → Test mode → Developers → Access tokens 创建 duffel_test_ token
# 已注册为用户级环境变量 Duffel_Test_Key（application.yml 默认 enabled=true）
$env:Duffel_Test_Key='duffel_test_...'

# 自检（启动后）：
#   GET  /api/v1/ops/providers                 → 配置总览（token 脱敏）
#   POST /api/v1/ops/providers/duffel/probe    → 真实发一次最小 offer 请求
```

配置后，Amadeus/Duffel 供应商会**自动加入** `SearchService` 的并行比价列表（与 3 家 Mock 同台），
超时或失败由现有的 `TIMEOUT` 降级逻辑兜底，不影响主链路。

## 4.6 MCP 工具清单（1 个 Server，5 个命名空间）

| 命名空间 | 工具 | 说明 |
|---|---|---|
| `policy_` | `policy_check` / `policy_explain` | 差标判定 / 制度解释（带引用） |
| `supplier_` | `supplier_search` / `supplier_compare` | 多供应商查价 / 归一化比价 |
| `booking_` | `booking_status` | 订单状态与时间线（只读） |
| `expense_` | `expense_preview` / `expense_missing_invoices` | 一键报销预检 / 缺票清单（只读） |
| `invoice_` | `invoice_duplicate_check` | 发票查重（只读） |
| `reconcile_` | `reconcile_report` | 报销单/费用项/发票/订单四方对账（只读） |
| `trip_` | `trip_list` / `pending_approvals` | 差旅列表 / 待办审批（演示员工视角） |

> **为什么只做 1 个 MCP Server 而不是拆 5 个**：拆进程会把自有域的事务、幂等、Saga 拆散，
> 而这些正是本项目的核心设计。对外仍按命名空间暴露 11 个工具，效果一致但保留 ACID。
> MCP 端点不在 `/api` 下（无 JWT），依赖用户上下文的查询用"演示员工"兜底，生产应由 MCP 透传 token。

## 4.7 对账（替代通用 MySQL MCP）

`GET /api/v1/ops/reconciliation?reportNo=EX...` ：报销单金额 ↔ 费用项合计 ↔ 发票合计 ↔ 已支付订单，返回差异明细。
`GET /api/v1/ops/reconciliation/unbalanced` ：未平账清单。

> 不把"通用 SQL 工具"交给模型：一条 prompt injection 就能 `DROP TABLE`。
> 这里只暴露**预定义只读查询**（不接受任意 SQL），是"MySQL MCP"在业务系统里的安全替代。

---

## 5. 面试可讲的 8 个设计点（对应代码位置）

| # | 设计点 | 位置 |
|---|---|---|
| 1 | 判定不进 LLM：规则引擎三态 + 原文引用 | `module/policy/PolicyEngine` |
| 2 | 双模同源草稿：表单/对话写同一 `slots`，`source` 优先级 + CAS | `module/draft/DraftService` |
| 3 | 报价快照 + 二次校验（防下单变价） | `module/search/SearchService#verify` |
| 4 | 下单幂等：Idempotency-Key + SETNX + 结果回放 | `infra/IdempotencyService` |
| 5 | 单飞：同一轮只跑一个 run，抢不到回放 | `infra/SingleFlight` + `ChatService` |
| 6 | 统一动作契约：动作 + 意见 + 意见列表；可见性服务端过滤；回复链 ≤2 | `module/approval/{ApprovalActionService,OpinionService}` |
| 7 | 自动审批可回放：ruleId + version + 判定快照，dry-run 试跑 | `module/approval/ApprovalRuleService` |
| 8 | Saga 补偿 + 超时释放（外部供应商无分布式事务） | `module/booking/BookingService` |

## 6. 已知简化与受阻项（如实说明）

| 功能 | 状态 | 原因 |
|---|---|---|
| 真实短信通道 | Mock | 无短信服务商账号；`SmsSender` 走 Mock，验证码回显 |
| 真实支付 | Mock | 需企业商户号与资质；但验签/金额校验/幂等/状态机与真实一致 |
| 国内真实库存（携程/同程等） | Mock 3 家 + Duffel 沙箱 | 国内需商务合同；国际已接入 Duffel test（真实多航司报价 + 测试订单），Mock 作为降级兜底 |
| Amadeus 真实查价 | 暂停（代码保留） | 官方已暂停自助注册；如已有生产凭证，设置 `TEA_AMADEUS_ENABLED=true` + Key/Secret 即可启用 |
| 酒店真实报价 | 不可得 | Duffel Stays 对该 test token 返回 403（需单独开通）；OSM(Overpass/Nominatim) 本机不可达；商业源（Booking Demand API / 携程商旅）需合同 |
| 发票税局查验 | 未接入 | 需税务/第三方查验服务资质；当前按字段完整度判定 + 本地查重 |
| PDF 制度文件解析 | ✅ 已支持 | PDFBox 3.0.8 文本层提取；扫描件（无文本层）需转 docx/txt 或走视觉 OCR |
| 发票 PDF 解析 | ✅ 已支持 | 数电票文本层正则解析（号码/代码/金额/税额/日期），失败再走视觉 OCR |
| MongoDB 快照 | 未启用（日志有连接拒绝，属预期） | 本机未部署；改为 MySQL JSON + `snapshot_version`，接口语义保留 |
| RabbitMQ | ✅ 已验证（默认关闭） | `TEA_MQ_ENABLED=true` + vhost `/` 实测：自动声明 2 交换机 + 2 队列，`opinion.created` 消息入队；默认走进程内总线 |
| SSE 逐 token 流 | 结果回放式 | 当前先同步执行再分片推送；真实 token 流需改异步 Flux，已在 `ChatController` 留出改造点 |
| 多租户 DB 隔离 | 逻辑隔离 | 单租户 demo，`tenant_id` 字段与上下文已就位，未启用 MP TenantLine 拦截器 |

## 7. 技术栈偏差说明（为什么没直接用 Spring AI Alibaba / MongoDB / MQ）

- **模型接入**：统一用 `spring-ai-starter-model-openai` + OpenAI 兼容协议。理由：DashScope/DeepSeek/Ollama 同一个 `base-url` 切换，避免 `spring-ai-alibaba` 与 Spring AI 1.1.8 的版本错配（其最新对齐 1.1.2.x）。pom 里保留了 Alibaba BOM 的注释块，按需启用。
- **Spring AI Alibaba**：其 Graph 编排在审批场景收益有限（审批流必须确定性），故未引入；MCP 用 Spring AI 官方 starter 实现。
- **MongoDB / RabbitMQ**：代码已按接口抽象（`SnapshotRepository` 语义 / `EventBus`），默认关闭以便无 VM 环境启动，开启即可切回。

---

*接口契约见 `../Md-storage/差旅报销Agent-接口文档-详细版.md`（v1.1，147 个接口）。*