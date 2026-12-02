# tea-agent 前端接口契约（只读导出，基于源码逐字段核对）

> 源码包 `com.tea.agent`，端口 8080，`context-path=/`，全部接口带 `/api/v1`。字段名逐条对照 Controller 的 `record` 组件名与 Service 里 `D.map(...)` 的 key 抄录，**未用 OpenAPI 生成，无臆造字段**。
## 1. 通用约定
### 1.1 统一响应体
`Result<T>` = `record Result<T>(int code, String message, T data, String traceId)`，标注 `@JsonInclude(ALWAYS)` → **四个 key 恒在**，`data` 可为 `null`。

```json
{ "code": 0, "message": "ok", "data": { }, "traceId": "8f3c1a9b2d4e6f70" }
```
- `code=0` 成功且 `message` 固定 `"ok"`；`traceId` 与响应头 `X-Trace-Id` 一致，无 MDC 时为 `"n/a"`。
- **HTTP status ≠ code**：业务失败多数仍是 HTTP 200 + 非 0 code；只有鉴权/权限/限流/系统异常按 `ErrorCode.httpStatus` 返回 401/403/429/500，路由不存在返回 404 + `code=20001`。前端一律先判 `code`。
### 1.2 鉴权
- Header：`Authorization: Bearer <accessToken>`（`AuthInterceptor`，前缀固定 `Bearer ` 带空格）。
- 免鉴权：`POST /api/v1/auth/sms-code`、`POST /api/v1/auth/login`、`/api/v1/open/**`、`/api/v1/public/**`。
- JWT payload：`sub`=userId，另有 `tenantId`/`role`/`name`/`deptId`；access 120 分钟，refresh 10080 分钟。
- 缺 header → 401+`10001`；过期 → 401+`10002`。可选头：`Idempotency-Key`、`X-Trace-Id`。
### 1.3 分页
`PageResult<T>` = `record PageResult<T>(List<T> list, long total, int page, int size)`，`page` 从 **1** 起，`size` 默认 20，多数接口强制 `size<=100`。

```json
{ "code": 0, "message": "ok", "data": { "list": [], "total": 0, "page": 1, "size": 20 }, "traceId": "n/a" }
```
三种形态要分别处理：① 标准 `PageResult`：`/employee/trips`、`/employee/approvals`、`/expenses/reports`、`/invoices`、`/ops/agent/runs`、`/admin/employees`、`/admin/policies/documents`；② 手工 map（字段同名但非 PageResult）：`/employee/trip-templates`、`/agent/sessions/{sid}/messages` → `{list,total,page,size}`；③ 直接返回数组：`/opinions`、`/expenses/reports/{id}/supplement-requests`、`/expenses/reports/{id}/invoice-issues`、多数 `admin/*` 列表。
### 1.4 时间、金额与空值（重要）

| 类型 | 输出形态 | 例子 |
| --- | --- | --- |
| 金额 `BigDecimal` | **字符串**，2 位小数 | `"1280.00"` |
| `LocalDate` | 字符串 | `"2026-11-24"` |
| `LocalDateTime`（实体字段，走 ObjectMapper） | ISO-8601 **带 +08:00** | `"2026-11-20T15:00:00+08:00"` |
| `LocalDateTime`（service 手写 `.toString()`） | **无时区，可能带毫秒** | `"2026-11-20T19:20:31.482"` |

属第四种的手写字段：`drafts.*.expiresAt`、`plan-card.generatedAt`、`plan-card/confirm.confirmedAt`、`actions.actedAt`、`batch.createdAt`、`POST /opinions.createdAt`、`POST supplement-requests.dueAt`、`reconciliation.checkedAt` —— 前端统一宽松解析（容忍有无 `+08:00` 与毫秒）。
空值：`D.map(...)` 是 `LinkedHashMap`，键名固定、值可能为 `null`（如 `options:null`）；实体 POJO 受 `spring.jackson.default-property-inclusion: non_null` 影响会省略 `null` 字段 → **前端所有字段按「可缺省」处理**。
## 2. 枚举字典总表
Tag 配色：`success` 正向完成 / `warning` 待处理需注意 / `danger` 失败禁止拒绝 / `normal` 中性流转。

| 枚举（字段） | 后端值 → 中文标签 | Tag |
| --- | --- | --- |
| 差旅 `TripRequest.status` | `DRAFT`草稿；`COMPLETED`已完成 | normal |
| | `APPROVING`审批中；`BOOKING`预订中 | warning |
| | `APPROVED`已通过；`BOOKED`已预订 | success |
| | `CANCELLED`已取消 | danger |
| 草稿 `Draft.status` | `ACTIVE`编辑中；`DISCARDED`已丢弃 | normal |
| | `COMMITTED`已提交；`EXPIRED`已过期 | success / danger |
| 草稿 `Draft.mode` / `scene` | `FORM`快捷表单；`CHAT`对话录入；`TRIP_APPLY`差旅申请；`EXPENSE_REPORT`报销单 | normal |
| 审批节点 `node` | `MANAGER`部门经理；`FINANCE`财务；`DIRECTOR`总监（加签） | warning |
| 节点状态 `ApprovalItem.status` | `PENDING`待审批；`HOLDING`挂起中；`DELEGATED`代理中 | warning |
| | `APPROVED`已通过；`AUTO_APPROVED`自动通过 | success |
| | `REJECTED`已驳回；`RETURNED`已退回；`AUTO_REJECTED`自动驳回 | danger |
| | `TRANSFERRED`已转交；`CANCELLED`已关闭 | normal |
| 审批动作 `action` | `APPROVE`通过（意见非必填） | success |
| | `REJECT`驳回；`RETURN`退回补正（意见≥5 字必填） | danger |
| | `TRANSFER`转交；`ADD_SIGN`加签（意见必填 + 需 `assigneeId`） | normal |
| | `HOLD`挂起（意见必填）；`RESUME`恢复；`COMMENT`仅留言 | warning / normal / normal |
| 自动规则 `approval_rule.action` | `AUTO_APPROVE` / `AUTO_REJECT` / `SKIP_NODE` | success / danger / normal |
| 报销单 `status` | `DRAFT`草稿；`SUBMITTED`已提交；`APPROVING`审批中；`NEED_SUPPLEMENT`待补材料 | normal / warning×3 |
| | `APPROVED`已通过；`PAID`已打款 | success |
| | `RETURNED`已退回；`SUPPLEMENT_EXPIRED`补材料超期 | danger |
| 费用项 `category` / `source` | `AIRFARE`机票；`HOTEL`住宿；`MEAL`餐费；`TRANSPORT`交通；`OTHER`其他；`TRIP`行程归集；`MANUAL`手工 | normal |
| 发票问题 `issueType` | `MISSING`缺票；`DUPLICATED`重复；`TITLE_MISMATCH`抬头不符；`AMOUNT_MISMATCH`金额不符；`EXPIRED`超期；`FAKE_SUSPECT`疑似虚假 | danger |
| 严重度 `issueSeverity` | `WARN`提醒；`BLOCK`阻断（未 RESOLVED 会阻止提交） | warning / danger |
| 处理状态 `issueStatus` | `OPEN`待处理；`RESOLVED`已解决 | warning / success |
| 补充要求 `status` | `REQUESTED`待补；`SUBMITTED`已交 | warning / success |
| | `CLOSED`已关闭；`CANCELLED`已取消；`EXPIRED`已超期 | normal / normal / danger |
| 发票 `verifyStatus` | `PENDING`待查验；`VALID`有效；`INVALID`无效；`DUPLICATED`重复 | normal/success/danger/danger |
| 发票 `invoiceType` | `VAT_SPECIAL`专票；`VAT_NORMAL`普票；`E_INVOICE`电子发票 | normal |
| 搜索 `search.status` | `PENDING`搜索中；`DONE`已完成 | warning / success |
| 供应商健康 `suppliers[].status` | `OK`正常；`TIMEOUT`超时降级；`FAILED`失败 | success / warning / danger |
| 供应商 `supplier` / 产品 `productType` | `SUP_A`航司直连；`SUP_B`聚合平台；`SUP_C`协议价；`FLIGHT`/`HOTEL`/`CAR` | normal |
| 比价 `policyPass` | `true`符合差标；`false`超标 | success / warning |
| 意见可见性 `visibility` | `PUBLIC`公开（全部可见） | success |
| | `APPROVER_ONLY`仅审批人（APPROVER/FINANCE/管理员） | warning |
| | `FINANCE_ONLY`仅财务（FINANCE/管理员） | warning |
| | `PRIVATE`私密（仅作者/管理员） | normal |
| 槽位来源 `slot.source` | `SYSTEM`系统预填；`TEMPLATE`模板带入 | normal |
| | `FORM`表单填写（优先级最高，AI 不覆盖） | success |
| | `CHAT`对话抽取（带 confidence，<0.75 需确认） | warning |
| 制度 `compliance.result` | `PASS`通过；`OVER_LIMIT`超标；`NEED_APPROVAL`需特批；`FORBIDDEN`禁止 | success/warning/warning/danger |
| 违规 `violations[].severity` | `WARN` / `NEED_APPROVAL` / `DENY` | warning / warning / danger |
| 风险 `risks[].level`、`riskHints[].level` | `HIGH` / `MEDIUM` / `INFO` | danger / warning / normal |
| 行程卡动作 `actions[].action` | `CONFIRM`确认；`EDIT`编辑；`SUBMIT`提交 | success / normal / success |
| 提交后 `nextAction` | `CONFIRM_PLAN_CARD`去确认行程卡片 | warning |
| 制度文件 `PolicyDocument.status` | `EXTRACTING` / `READY` / `PUBLISHED` / `FAILED` | warning/normal/success/danger |
| 行程模板 `visibility` | `PRIVATE`私有；`DEPT`部门；`PUBLIC`公开 | normal |
| 订单 `BookingOrder.status` | `CREATED`/`PAYING`/`PAID`/`CONFIRMED`/`FULFILLED`/`CANCELLED`/`FAILED`/`COMPENSATING`/`COMPENSATED` | 按差旅状态同理 |
| 会话 `scene` / `status` | `TRIP_PLAN`差旅规划；`EXPENSE`报销；`POLICY_QA`制度问答；`ACTIVE`/`CLOSED`/`EXPIRED` | normal / success-normal-danger |
| 运行 `AgentRun.status` | `QUEUED`/`RUNNING`/`REPLAYED`；`SUCCEEDED`；`FAILED`；`TIMEOUT`；`CANCELLED` | normal-warning-success-danger-warning-normal |
| 消息 `role` / 模板 `notifyPolicy` | `USER`/`ASSISTANT`/`TOOL`；`NONE`/`AUTHOR`/`CHAIN` | normal |
| 代理审批 `status` | `ACTIVE` / `CANCELLED` / `EXPIRED` | success / normal / danger |
| 角色 `role` | `EMPLOYEE` / `APPROVER` / `FINANCE` / `TENANT_ADMIN` / `PLATFORM_ADMIN` | normal |
| 城市等级 / 差旅类型 | `TIER_1`一线；`TIER_2`二线；`OTHER`其他；`INTL`国际；`DOMESTIC`国内；`INTERNATIONAL`国际 | normal |
## 3. 接口清单（按业务域）
### 3.1 认证 `/api/v1/auth`
**POST `/api/v1/auth/sms-code`**（免鉴权）· 请求 `{"phone":"13800000004","scene":"LOGIN"}`（phone 需匹配 `^1\d{10}$`，scene 后端忽略）

```json
{ "code": 0, "message": "ok", "traceId": "a1b2c3d4e5f6a7b8", "data": { "expireIn": 300, "retryAfter": 60, "mockCode": "123456" } }
```
`mockCode` 仅 `tea.sms.mock=true` 时出现（默认 true）；60 秒内重复发送 → `30022`。

**POST `/api/v1/auth/login`**（免鉴权）· 请求 `{"phone":"13800000004","code":"123456","device":"web"}`（device 未使用）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "accessToken": "eyJhbGciOiJIUzI1NiJ9.xxx", "refreshToken": "eyJhbGciOiJIUzI1NiJ9.yyy", "expiresIn": 7200,
            "user": { "id": 1004, "name": "张三", "phone": "13800000004", "role": "EMPLOYEE", "level": "P6", "deptId": 10, "tenantId": 1 } } }
```
手机号不存在时自动建员工（role=`EMPLOYEE`、level=`P5`、tenantId=1）；验证码错/过期 → `20001`。

**GET `/api/v1/auth/me`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "id": 1004, "name": "张三", "phone": "13800000004", "role": "EMPLOYEE", "level": "P6", "deptId": 10, "tenantId": 1,
            "permissions": ["trip:create", "expense:create", "opinion:create"] } }
```
`permissions`：`TENANT_ADMIN`→`["*"]`；`FINANCE`→`["expense:approve","invoice:issue","supplement:create","policy:read"]`；`APPROVER`→`["approval:act","policy:read","trip:read"]`；其它→`["trip:create","expense:create","opinion:create"]`。另有 `POST /auth/logout`（data=null）、`GET /auth/demo-accounts`（免鉴权）。
### 3.2 双模入口与草稿 `/api/v1/employee`
**GET `/api/v1/employee/forms/{scene}`** · `scene` = `TRIP_APPLY`（默认，`schemaVersion=3`）或 `EXPENSE_REPORT`（`schemaVersion=1`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "scene": "TRIP_APPLY", "schemaVersion": 3,
    "steps": [
      { "step": 1, "title": "行程信息", "fields": [
        { "key": "trip.purpose", "label": "出差事由", "type": "TEXT", "required": true, "options": null, "defaultValue": null, "placeholder": "", "help": "", "visibleWhen": null, "sourceHints": [] },
        { "key": "trip.destination", "label": "目的城市", "type": "CITY", "required": true, "options": null, "defaultValue": null, "placeholder": "", "help": "", "visibleWhen": null, "sourceHints": [] } ] },
      { "step": 2, "title": "预算与行程段", "fields": [
        { "key": "trip.budgetAmount", "label": "预算（元）", "type": "AMOUNT", "required": false, "options": null, "defaultValue": null, "placeholder": "", "help": "", "visibleWhen": null, "sourceHints": [] },
        { "key": "trip.segments", "label": "行程段", "type": "SEGMENTS", "required": false, "options": null, "defaultValue": null, "placeholder": "", "help": "", "visibleWhen": null, "sourceHints": [] } ] } ],
    "requiredKeys": ["trip.purpose", "trip.startDate", "trip.endDate", "trip.origin", "trip.destination"],
    "optionalKeys": ["trip.budgetAmount", "trip.currency", "trip.segments"],
    "templates": [ { "templateId": 6001, "name": "上海客户现场（3 天）", "usageCount": 7 } ] } }
```
`field` 完整 key：`key,label,type,required,options,defaultValue,placeholder,help,visibleWhen,sourceHints`；`type ∈ TEXT/CITY/DATE/AMOUNT/SEGMENTS/NUMBER`。`EXPENSE_REPORT`：`steps[0].fields=[expense.tripId(NUMBER,required),expense.items(SEGMENTS)]`，`requiredKeys=["expense.tripId"]`，`optionalKeys=["expense.items"]`，`templates=[]`；`templates` 为当前用户使用次数 Top5 行程模板。

**POST `/api/v1/employee/drafts`** · 请求 `{"scene":"TRIP_APPLY","mode":"FORM","templateId":6001,"tripId":5001}`（全可选）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "draftId": 1800000000000001, "version": 0, "status": "ACTIVE", "expiresAt": "2026-11-21T19:20:31.482",
    "prefilled": {
      "trip.currency": { "value": "CNY", "source": "SYSTEM", "confidence": 1.0, "updatedAt": "2026-11-20T19:20:31.482" },
      "trip.purpose":  { "value": "客户现场实施", "source": "TEMPLATE", "confidence": 1.0, "updatedAt": "2026-11-20T19:20:31.482" } },
    "missingKeys": ["trip.origin", "trip.destination", "trip.startDate", "trip.endDate"] } }
```
预填槽位字段名是 **`prefilled`**（不是 `slots`）。ACTIVE 草稿上限 5，超限自动把最旧的置 `DISCARDED`。

**GET `/api/v1/employee/drafts/{id}`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "draftId": 1800000000000001, "scene": "TRIP_APPLY", "mode": "FORM", "version": 2, "status": "ACTIVE",
    "slots": {
      "trip.currency":    { "value": "CNY", "source": "SYSTEM", "confidence": 1.0,  "updatedAt": "2026-11-20T19:20:31.482" },
      "trip.destination": { "value": "上海", "source": "CHAT",  "confidence": 0.95, "updatedAt": "2026-11-20T19:21:02.113" },
      "trip.purpose":     { "value": "客户现场实施", "source": "FORM", "confidence": 1.0, "updatedAt": "2026-11-20T19:21:40.007" } },
    "filledKeys": ["trip.currency", "trip.destination", "trip.purpose"],
    "missingKeys": ["trip.origin", "trip.startDate", "trip.endDate"],
    "lowConfidenceKeys": ["trip.destination"], "conflicts": [], "suggestions": [],
    "expiresAt": "2026-11-21T19:21:40.007" } }
```
槽位元素固定 `{value,source,confidence,updatedAt}`；`conflicts`/`suggestions` 恒 `[]`；`missingKeys` 由 `DraftService.missing()` 算（`EXPENSE_REPORT` 只要 `expense.tripId`）。

**PATCH `/api/v1/employee/drafts/{id}/slots`** · 请求 `{"expectedVersion":1,"slots":[{"key":"trip.purpose","value":"客户现场实施"}],"removeKeys":["trip.segments"]}`

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "version": 2, "filledKeys": ["trip.currency", "trip.purpose"],
            "missingKeys": ["trip.origin", "trip.destination", "trip.startDate", "trip.endDate"],
            "conflicts": [], "warnings": [] } }
```
`slots[]` 元素只需 `key`/`value`（写入 `source=FORM, confidence=1.0`）；`expectedVersion` 与当前不符 → `30023`。**不回槽位明细**，写完必须重新 `GET /drafts/{id}`。

**POST `/api/v1/employee/drafts/{id}/extract`** · 请求 `{"text":"下周从北京去上海，3 天，预算 3000","mergeStrategy":"FILL_ONLY"}`（`FILL_ONLY` 默认 / `OVERWRITE_CONFIRMED` 全量覆盖）· 限流 10/min，超限 `30026`

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "version": 3,
    "slots": {
      "trip.destination":  { "value": "上海", "source": "CHAT", "confidence": 0.95, "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.origin":       { "value": "北京", "source": "CHAT", "confidence": 0.9,  "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.budgetAmount": { "value": "3000.00", "source": "CHAT", "confidence": 0.95, "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.startDate":    { "value": "2026-11-23", "source": "CHAT", "confidence": 0.82, "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.endDate":      { "value": "2026-11-25", "source": "CHAT", "confidence": 0.7,  "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.purpose":      { "value": "出差", "source": "CHAT", "confidence": 0.5,  "updatedAt": "2026-11-20T19:22:10.201" },
      "trip.currency":     { "value": "CNY", "source": "SYSTEM", "confidence": 1.0, "updatedAt": "2026-11-20T19:20:31.482" } },
    "filledKeys": ["trip.destination", "trip.origin", "trip.budgetAmount", "trip.startDate", "trip.endDate", "trip.purpose", "trip.currency"],
    "missingKeys": [], "lowConfidenceKeys": ["trip.endDate", "trip.purpose"],
    "needConfirmKeys": ["trip.startDate", "trip.endDate", "trip.purpose"], "conflicts": [], "citations": [] } }
```
`lowConfidenceKeys` = `confidence<0.75`；`needConfirmKeys` = `confidence<0.9 且 source=CHAT`。无 LLM key 时走规则兜底（城市词典 /「N 天」/「预算 N」/ 下周·明天·后天），且**总会写 `trip.purpose="出差"`、`confidence=0.5`**。

**POST `/api/v1/employee/drafts/{id}/commit`** · 请求 `{"expectedVersion":3,"target":"TRIP","confirmLowConfidence":true}`（`target`：`TRIP`默认/`EXPENSE`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "tripId": 5003, "tripNo": "TR202611200087", "status": "DRAFT", "bizType": "TRIP", "bizId": 5003, "nextAction": "CONFIRM_PLAN_CARD" } }
```
已提交过则回 `{"bizType":"TRIP","bizId":5003,"idempotentReplay":true}`（无 status/nextAction）。失败：缺必填 → `20001`（message 含 `缺少必填字段：...`）；低置信未确认 → `30025`；过期 → `30024`。`target=EXPENSE` 时 `data` 是报销单详情（`reportId/reportNo/items/supplements/invoiceIssues/approvals`）并追加同样四个 key。另 `DELETE /employee/drafts/{id}` 丢弃草稿。
### 3.3 差旅 `/api/v1/employee/trips`
**POST `/api/v1/employee/trips`** · 请求 `{"purpose":"客户现场实施","tripType":"DOMESTIC","origin":"北京","destination":"上海","startDate":"2026-11-24","endDate":"2026-11-26","budgetAmount":"3000.00","currency":"CNY","segments":[{...}]}` → `{"tripId":5003,"tripNo":"TR202611200123","status":"DRAFT"}`

**GET `/api/v1/employee/trips?status=&page=1&size=20`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "list": [ {
      "tripId": 5001, "tripNo": "TR20261119001", "purpose": "客户现场实施", "tripType": "DOMESTIC",
      "origin": "北京", "destination": "上海", "cityLevel": "TIER_1", "startDate": "2026-11-24", "endDate": "2026-11-26",
      "budgetAmount": "3000.00", "currency": "CNY", "status": "DRAFT", "totalAmount": "2480.00", "confirmedAt": null, "planCardVersion": 1, "overLimitReason": null,
      "segments": [
        { "type": "FLIGHT", "from": "PEK", "to": "SHA", "startTime": "2026-11-24T08:30:00", "price": "1280.00", "quoteId": "q_demo01", "supplier": "SUP_A" },
        { "type": "HOTEL", "city": "上海", "checkIn": "2026-11-24", "checkOut": "2026-11-26", "price": "600.00", "quoteId": "q_demo02", "supplier": "SUP_C" } ] } ],
    "total": 2, "page": 1, "size": 20 } }
```
`segments[]` 是自由 JSON，后端只读 `type`/`price`/`currency`/`supplier`/`quoteId`；`type ∈ FLIGHT/HOTEL/CAR/TRAIN`（映射费用类目 `AIRFARE`/`HOTEL`/`TRANSPORT`/`OTHER`）。

**GET `/api/v1/employee/trips/{id}`** = 列表项全部字段 + 三个聚合

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "tripId": 5001, "tripNo": "TR20261119001", "...": "同列表项 view 全部字段",
    "approvals": [ { "approvalId": 9101, "bizType": "TRIP", "bizId": 5001, "bizNo": "TR20261119001", "node": "MANAGER",
                     "assigneeId": 1003, "status": "PENDING", "autoDecided": false, "ruleId": null, "onBehalfOf": null,
                     "slaDueAt": "2026-11-20T23:00:00+08:00", "decidedAt": null, "createdAt": "2026-11-20T15:00:00+08:00" } ],
    "bookings": [ { "id": 12001, "tenantId": 1, "orderNo": "BK20261120193000001", "tripId": 5001, "quoteId": "q_demo01", "employeeId": 1004,
                    "amount": "1280.00", "currency": "CNY", "status": "PAID", "idempotencyKey": null, "itemsJson": "[...]", "timelineJson": "[...]",
                    "expiresAt": "2026-11-20T20:00:00+08:00", "paidAt": "2026-11-20T19:31:00+08:00", "payTradeNo": "T1763...", "createdAt": "...", "updatedAt": "..." } ],
    "reports": [ { "reportId": 13001, "reportNo": "EX20261120001", "status": "DRAFT", "totalAmount": "1240.00" } ] } }
```
`bookings` 是**裸实体**（主键 `id` 而非 `bookingId`，且带未解析的 `itemsJson`/`timelineJson` 字符串）。

**GET `/api/v1/employee/trips/{id}/plan-card`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "tripId": 5001, "tripNo": "TR20261119001", "status": "DRAFT", "planCardVersion": 1, "generatedAt": "2026-11-20T19:30:12.078",
    "summary": { "origin": "北京", "destination": "上海", "cityLevel": "TIER_1", "startDate": "2026-11-24", "endDate": "2026-11-26", "days": 3, "purpose": "客户现场实施" },
    "segments": [
      { "type": "FLIGHT", "from": "PEK", "to": "SHA", "startTime": "2026-11-24T08:30:00", "price": "1280.00", "quoteId": "q_demo01", "supplier": "SUP_A" },
      { "type": "HOTEL", "city": "上海", "checkIn": "2026-11-24", "checkOut": "2026-11-26", "price": "600.00", "quoteId": "q_demo02", "supplier": "SUP_C" } ],
    "offers": { "selected": { "type": "FLIGHT", "from": "PEK", "to": "SHA", "startTime": "2026-11-24T08:30:00", "price": "1280.00", "quoteId": "q_demo01", "supplier": "SUP_A" }, "alternatives": [] },
    "compliance": { "result": "PASS", "totalAmount": "1880.00", "allowedAmount": "1880.00", "currency": "CNY", "violations": [],
      "citations": [ { "clauseId": 504, "docId": 3001, "versionNo": 1, "page": 2, "paragraph": 1, "text": "国内航班原则上乘坐经济舱，单程票价不超过 2000 元；超过部分需部门负责人特批。" },
                     { "clauseId": 501, "docId": 3001, "versionNo": 1, "page": 1, "paragraph": 1, "text": "一线城市（北京、上海、广州、深圳）住宿标准不超过 600 元/晚，超标部分不予报销。" } ],
      "ruleVersion": 1, "employeeId": 1004 },
    "budget": { "budget": "50000.00", "used": "32000.00", "remaining": "18000.00", "afterThisTrip": "16120.00" },
    "risks": [ { "level": "INFO", "code": "NOT_CONFIRMED", "message": "尚未确认行程卡片" } ],
    "actions": [ { "action": "CONFIRM", "enabled": true, "requiresOpinion": false }, { "action": "EDIT", "enabled": true, "requiresOpinion": false },
                 { "action": "SUBMIT", "enabled": false, "requiresOpinion": false, "reason": "需先确认行程卡片" } ] } }
```
- `compliance` 出自 `PolicyEngine.check`：`violations[]` = `{category,actual,limit,excess,ruleCode,severity,message}`；`citations[]` = `{clauseId,docId,versionNo,page,paragraph,text}`；`PASS` 时也可能多条 citations（命中即记）。
- `OVER_LIMIT` 追加 risk `{level:"HIGH",code:"OVER_LIMIT",message:"存在超标项，需说明理由或改选",suggestion:"改选合规报价，或提交特批理由"}`；`NEED_APPROVAL` 追加 `{level:"MEDIUM",code:"NEED_APPROVAL",message:"需上级特批"}`；预算不足追加 `{level:"MEDIUM",code:"BUDGET_TIGHT",message:"部门预算余额不足（剩 xxx）"}`。
- `offers.selected` 取第一条带 `quoteId` 的 segment，可能为 `null`；`alternatives` 恒 `[]`。

**POST `/api/v1/employee/trips/{id}/plan-card/confirm`** · 请求 `{"planCardVersion":1,"acceptedOverLimit":false,"overLimitReason":""}`

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "tripId": 5001, "status": "DRAFT", "snapshotId": "s_5001", "confirmedAt": "2026-11-20T19:31:02.335", "planCardVersion": 1 } }
```
`planCardVersion>0` 且不匹配 → `30007`；`result=FORBIDDEN` → `30002`；`result=OVER_LIMIT` 必须 `acceptedOverLimit=true` 且 `overLimitReason`≥10 字，否则 `30002`/`20001`。

**差旅其它**：`PUT /employee/trips/{id}`（仅 `DRAFT`；body 支持 `purpose/destination/startDate/endDate/budgetAmount/segments`，返回 view）；`POST /employee/trips/{id}/submit`（可选 `Idempotency-Key`；**必须先 confirm** 否则 `30007`；`FORBIDDEN`→`30002`）→ `{"tripId":5001,"status":"APPROVING","approvalId":9101,"autoApproved":false}`；`POST /employee/trips/{id}/cancel` → `{"tripId":5001,"status":"CANCELLED"}`。

**模板 CRUD `/api/v1/employee/trip-templates`**

| 方法 | 路径 | 请求要点 | 响应 data |
| --- | --- | --- | --- |
| GET | `/employee/trip-templates?scope=MINE&page=1&size=20` | `scope`：`MINE`/`PUBLIC`/其它=全部 | `{list:[templateView],total,page,size}` |
| POST | `/employee/trip-templates` | `{name,payload:{...},visibility:"PRIVATE"}` | `templateView` |
| PUT | `/employee/trip-templates/{id}` | `{name,payload,visibility}` 均可选 | `templateView` |
| DELETE | `/employee/trip-templates/{id}` | — | `null` |
| POST | `/employee/trip-templates/{id}/apply` | — | `{templateId,name,prefilled:{...}}` |
| POST | `/employee/trip-templates/from-trip/{tripId}` | — | `templateView` |

`templateView` = `{"templateId":6001,"name":"上海客户现场（3 天）","visibility":"PRIVATE","usageCount":7,"payload":{"trip.purpose":"客户现场实施","trip.origin":"北京","trip.destination":"上海","trip.cityLevel":"TIER_1","trip.tripType":"DOMESTIC"}}`（`payload` 的 key 与草稿 slot key 同构，可直接用作 `POST /employee/drafts` 的 `templateId`）。
### 3.4 审批 `/api/v1`
**GET `/api/v1/employee/approvals?page=1&size=20`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "list": [ { "approvalId": 9101, "bizType": "TRIP", "bizId": 5001, "bizNo": "TR20261119001", "node": "MANAGER",
                        "assigneeId": 1003, "status": "PENDING", "autoDecided": false, "ruleId": null, "onBehalfOf": null,
                        "slaDueAt": "2026-11-20T23:00:00+08:00", "decidedAt": null, "createdAt": "2026-11-20T15:00:00+08:00" } ],
            "total": 1, "page": 1, "size": 20 } }
```
内存分页（先全量查「指派给我」+「代理期内可代办」再切片），按 `slaDueAt` 升序。

**GET `/api/v1/employee/approvals/{id}/summary`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "approvalId": 9101, "bizType": "TRIP", "bizId": 5001, "bizNo": "TR20261119001",
    "applicant": { "employeeId": 1004, "name": "张三", "deptId": 10, "level": "P6" },
    "amount": { "total": "2480.00", "currency": "CNY", "breakdown": [ { "category": "TRIP_BUDGET", "amount": "2480.00" } ] },
    "compliance": { "result": "PASS", "totalAmount": "1880.00", "allowedAmount": "1880.00", "currency": "CNY", "violations": [], "citations": [], "ruleVersion": 1, "employeeId": 1004 },
    "riskHints": [],
    "history": { "sameEmployeeLast90d": 0, "rejectedLast90d": 0, "avgAmount": "0.00" },
    "opinions": { "total": 2, "unread": 0, "latest": { "authorName": "李经理", "content": "住宿超标，请改选" } },
    "actions": [ { "action": "APPROVE", "enabled": true }, { "action": "REJECT", "enabled": true } ],
    "status": "PENDING", "node": "MANAGER", "slaDueAt": "2026-11-20T23:00:00+08:00" } }
```
`bizType=EXPENSE` 时 `breakdown[]` 为多条 `{category:<费用类目>,amount}`；`applicant` 可能 `null`；`history` 三值当前写死；`opinions.unread` 恒 0；`opinions.latest` 为 `null` 或 `{authorName,content}`；`compliance` 是发起审批时落库快照（可能 `{}`）。

**GET `/api/v1/employee/approvals/{id}/opinion-suggestions`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "suggestions": [ { "templateId": 7001, "title": "住宿超标驳回", "action": "REJECT", "visibility": "PUBLIC",
                               "content": "酒店 600.00 元/晚超出标准 600.00 元，超标 0.00 元，请改选或提交特批说明。",
                               "score": 0.92, "reason": "命中规则超标" } ], "degraded": false } }
```
已按 `score` 倒序；`degraded` 恒 false；LLM 不生成结论，只做模板排序 + 变量渲染。

**POST `/api/v1/approvals/{id}/actions`**（可选 `Idempotency-Key`）· 统一契约 `action` + `opinion` 对象（兼容老版 `remark` 字符串）

```json
{ "action": "APPROVE",
  "opinion": { "content": "同意", "visibility": "PUBLIC", "node": "MANAGER", "parentId": null,
               "templateId": null, "context": {}, "attachments": [], "mentionUserIds": [1004] } }
```
- `APPROVE`：`{"action":"APPROVE","opinion":{"content":"同意"}}`；`REJECT`：`{"action":"REJECT","opinion":{"content":"住宿超标，请改选","visibility":"APPROVER_ONLY"}}`
- `TRANSFER`/`ADD_SIGN`：额外顶层 `assigneeId`，如 `{"action":"TRANSFER","assigneeId":1002,"opinion":{"content":"转财务复核"}}`
- `HOLD`/`RESUME`/`COMMENT`：`COMMENT` 不改状态，`HOLD` 后节点变 `HOLDING`；传 `templateId` 且 `content` 为空时用模板渲染，缺变量 → `30018`

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "approvalId": 9101, "bizType": "TRIP", "bizId": 5001, "action": "APPROVE",
    "itemStatus": "APPROVED", "bizStatus": "APPROVING", "nextNode": "FINANCE", "actedAt": "2026-11-20T19:40:00.921",
    "onBehalfOf": null, "idempotentReplay": false, "opinionId": 77001,
    "opinions": [ { "opinionId": 77001, "bizType": "TRIP", "bizId": 5001, "node": "MANAGER", "authorId": 1003,
                    "authorName": "李经理", "authorRole": "APPROVER", "action": "APPROVE", "content": "同意",
                    "visibility": "PUBLIC", "parentId": null, "rootId": null, "depth": 0, "attachments": [], "mentions": [],
                    "templateId": null, "readByMe": true, "parentDeleted": false, "revision": 1,
                    "createdAt": "2026-11-20T19:40:00+08:00", "updatedAt": "2026-11-20T19:40:00+08:00" } ] } }
```
`itemStatus` 是节点状态、`bizStatus` 是业务单状态。节点推进：`MANAGER` 通过后若「金额>5000 或 `compliance.result != PASS`」→ 追加 `FINANCE`（`nextNode="FINANCE"`），否则直接落终态（`nextNode=null`，`bizStatus=APPROVED`）。错误：非本人节点 `10003`；已处理 `30016`；不支持动作 `20001`；驳回意见<5 字 `20001`。兼容别名（返回体同 actions）：`POST /employee/approvals/{id}/approve`（body `{remark}`）、`POST /employee/approvals/{id}/reject`（body `{reason}`，≥5 字）。

**POST `/api/v1/employee/approvals/batch`**

```json
{ "atomic": false,
  "items": [ { "approvalId": 9101, "action": "APPROVE", "opinion": { "content": "同意" } },
             { "approvalId": 9102, "action": "REJECT",  "opinion": { "content": "发票抬头不符" } } ] }
```
```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "batchId": "b_1763000000123", "total": 2, "success": 1, "failed": 1, "atomic": false,
            "results": [ { "approvalId": 9101, "ok": true,  "code": 0,     "message": "ok" },
                         { "approvalId": 9102, "ok": false, "code": 30016, "message": "审批已被处理（APPROVED）" } ],
            "createdAt": "2026-11-20T19:41:00.512" } }
```
`items` 元素 key：`approvalId`（必填）、`action`（默认 `APPROVE`）、`opinion`（默认 `{"content":"批量审批"}`）。上限 100 条；`atomic=true` 上限 50 且任一失败整体回滚抛错。`GET /employee/approvals/batch/{batchId}` 是桩（恒 `{"batchId":...,"status":"DONE","results":[]}`）。

**审批其它**：`GET /employee/approvals/sla` → `{pendingCount,overdueCount,dueSoonCount,avgHandleMinutes,p95HandleMinutes,byNode:[{node,pending,avgMinutes,slaMinutes,breachRate}],breaches:[{approvalId,bizType,bizId,dueAt,overdueHours}]}`；`POST /employee/approvals/{id}/urge`（body 可选 `{message}`，同单 4h 一次否则 `30022`）→ `{urgeId,sentTo:[],sentAt,nextAllowedAt}`；代理审批 `GET|POST /admin/approval-delegations`、`DELETE /admin/approval-delegations/{id}` → `{delegationId,principalId,delegateId,startAt,endAt,status,opinionVisibility,scope}`（`scope` 形如 `{bizTypes:[],deptIds:[],maxAmount:"5000.00"}`）；自动规则 `GET|POST /admin/approval-rules`、`PUT|DELETE /admin/approval-rules/{id}`、`POST /admin/approval-rules/{id}/dry-run`、`GET /admin/approval-rules/{id}/hits` → `{ruleId,name,priority,action,targetNode,enabled,version,hitCount,scope,condition}`；SLA 配置 `GET|POST /admin/approval-sla` → `{MANAGER:480,FINANCE:240,warningRatio:0.8}`。
### 3.5 意见 `/api/v1/opinions`
**POST `/api/v1/opinions`** · 请求 `{"bizType":"TRIP","bizId":5001,"node":"MANAGER","content":"同意，注意超标","action":"COMMENT","visibility":"PUBLIC","parentId":null,"templateId":null,"context":{},"attachments":[],"mentionUserIds":[1004]}`（`bizType` 默认 `TRIP`，`bizId` 必填，`content ≤1000` 字）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "opinionId": 77002, "rootId": 77002, "depth": 0, "visibility": "PUBLIC", "createdAt": "2026-11-20T19:42:00.208" } }
```
回复（`parentId` 指向已有意见）：`{"bizType":"TRIP","bizId":5001,"parentId":77002,"content":"收到，马上改"}` → `{"opinionId":77003,"rootId":77002,"depth":1,"visibility":"PUBLIC",...}`。**深度上限 2**：`depth = min(2, parent.depth+1)`；可见性只能继承或收窄（`PUBLIC→APPROVER_ONLY→FINANCE_ONLY→PRIVATE`），放宽 → `30015`；`mentionUserIds` 会触发 `OPINION_MENTION` 事件（无站内信接口）。

**GET `/api/v1/opinions?bizType=TRIP&bizId=5001&visibility=&page=1&size=20`** — **直接返回数组**（非 PageResult），已按可见性过滤，`createdAt` 升序

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": [ { "opinionId": 77002, "bizType": "TRIP", "bizId": 5001, "node": "MANAGER", "authorId": 1003,
              "authorName": "李经理", "authorRole": "APPROVER", "action": "COMMENT", "content": "同意，注意超标",
              "visibility": "PUBLIC", "parentId": null, "rootId": null, "depth": 0, "attachments": [], "mentions": [1004],
              "templateId": null, "readByMe": false, "parentDeleted": false, "revision": 1,
              "createdAt": "2026-11-20T19:42:00+08:00", "updatedAt": "2026-11-20T19:42:00+08:00" } ] }
```
`mentions` 是 `mentionUserIds` 原样数组（只有 userId，无姓名）；`readByMe` 对作者恒 true；`parentDeleted` 用于显示「原评论已删除」。

**GET `/api/v1/opinions/{id}/thread`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "rootId": 77002,
            "items": [ { "opinionId": 77002, "depth": 0, "parentId": null, "...": "同 views 全部字段" },
                       { "opinionId": 77003, "depth": 1, "parentId": 77002, "rootId": 77002, "...": "..." } ] } }
```
`items` 是**扁平数组**（非树），前端用 `parentId`/`depth` 自行缩进；`id` 传任意节点都会解析到 `rootId` 整链；不存在/已删 → `30014`；无权查看 → `30015`。

**意见其它**：`PUT /opinions/{id}`（`{content}`，作者 15 分钟内否则 `30007`）、`DELETE /opinions/{id}`（软删，作者 15 分钟内或管理员）、`POST /opinions/{id}/read`（data=null）、`GET /opinions/unread-count?bizType=&bizId=` → `{unread:3}`；管理端 `GET|POST /admin/opinion-templates`、`PUT|DELETE /admin/opinion-templates/{id}`、`POST /admin/opinion-templates/{id}/preview` → `{templateId,scene,roleScope,category,title,content,variables:[{key,path,required}],defaultAction,defaultVisibility,notifyPolicy,enabled,revision,usageCount}`。
### 3.6 报销 `/api/v1/expenses`
**GET `/api/v1/expenses/reports?status=&page=1&size=20`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "list": [ { "reportId": 13001, "reportNo": "EX20261120001", "employeeId": 1004, "tripId": 5001,
                        "totalAmount": "1880.00", "currency": "CNY", "status": "DRAFT",
                        "overLimitReason": null, "submittedAt": null, "approvedAt": null } ],
            "total": 1, "page": 1, "size": 20 } }
```
**GET `/api/v1/expenses/reports/{id}`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "reportId": 13001, "reportNo": "EX20261120001", "employeeId": 1004, "tripId": 5001,
    "totalAmount": "1880.00", "currency": "CNY", "status": "DRAFT", "overLimitReason": null, "submittedAt": null, "approvedAt": null,
    "items": [
      { "itemId": 14001, "category": "AIRFARE", "amount": "1280.00", "currency": "CNY", "expenseDate": "2026-11-24", "invoiceId": 9001, "source": "TRIP", "issueType": null, "issueSeverity": null, "issueStatus": null, "remark": "自动归集：SUP_A" },
      { "itemId": 14002, "category": "HOTEL", "amount": "600.00", "currency": "CNY", "expenseDate": "2026-11-24", "invoiceId": null, "source": "TRIP", "issueType": null, "issueSeverity": null, "issueStatus": null, "remark": "自动归集：SUP_C" } ],
    "supplements": [
      { "supplementId": 15001, "items": [ { "category": "HOTEL", "reason": "缺少酒店发票", "requiredFields": ["invoiceId"] } ],
        "dueAt": "2026-11-23T19:45:00+08:00", "status": "REQUESTED", "createdAt": "2026-11-20T19:45:00+08:00", "submittedAt": null } ],
    "invoiceIssues": [
      { "issueId": 14002, "itemId": 14002, "invoiceId": null, "issueType": "MISSING", "severity": "BLOCK",
        "remark": "缺票", "status": "OPEN", "createdAt": "2026-11-20T19:46:00+08:00" } ],
    "approvals": [ { "approvalId": 9201, "bizType": "EXPENSE", "bizId": 13001, "...": "同 itemView" } ] } }
```
**GET `/api/v1/employee/expenses/missing-invoices?tripId=5001&reportId=13001`**（`tripId` 必填）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "tripId": 5001, "reportId": 13001, "generatedAt": "2026-11-20T19:47:00.662",
    "items": [ { "category": "AIRFARE", "expectedAmount": "1280.00", "matchedAmount": "0.00", "gapAmount": "1280.00",
                 "reason": "行程期内未匹配到发票", "suggestion": "补传发票或说明不可开票原因", "invoicable": true } ],
    "summary": { "totalGap": "1280.00", "blocking": true, "currency": "CNY" } } }
```
`HOTEL` 类目被视为已匹配发票（`invoiceMatched=true`），不会出现在缺票清单。

**补充材料 GET/POST `/api/v1/expenses/reports/{id}/supplement-requests`** · POST 请求 `{"items":[{"category":"HOTEL","reason":"缺少酒店发票","requiredFields":["invoiceId"]}],"remark":"请补充","blocking":true}`（`blocking` 默认 true → 报销单变 `NEED_SUPPLEMENT`；同单 `REQUESTED` 上限 3 条）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "supplementId": 15001, "reportStatus": "NEED_SUPPLEMENT", "dueAt": "2026-11-23T19:45:00.120", "notified": [1004] } }
```
GET 返回**数组** `[{supplementId,items,dueAt,status,createdAt,submittedAt}]`。提交材料 `POST /expenses/reports/{id}/supplement-requests/{sid}/submit`（body 任意）→ `{supplementId,status:"SUBMITTED",reportStatus:"APPROVING",resubmittedAt,policyRecheck:{...}}`；超期 → `30019`。

**发票问题 GET/POST `/api/v1/expenses/reports/{id}/invoice-issues`** · POST 请求 `{"itemId":14002,"issueType":"MISSING","severity":"BLOCK","remark":"缺票"}`（`issueType` 默认 `MISSING`，`severity` 默认 `WARN`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "issueId": 14002, "reportStatus": "NEED_SUPPLEMENT", "severity": "BLOCK", "notified": [1004] } }
```
GET 返回**数组** `[{issueId,itemId,invoiceId,issueType,severity,remark,status,createdAt}]`（`issueId` 与 `itemId` 是同一个值——问题内嵌在费用项上）。

**报销其它**：`POST /expenses/reports`（`{tripId,autoCollect,invoiceIds}`，按 `tripId` 幂等，返回详情）；`PUT /expenses/reports/{id}`（仅 `DRAFT`，只接受 `{overLimitReason}`）；`POST /expenses/reports/{id}/items`（`{category,amount,currency,date,invoiceId,remark}` → `itemView`）；`PUT /expenses/items/{id}`（`{amount,category,remark,invoiceId}`）、`DELETE /expenses/items/{id}`；`POST /expenses/reports/{id}/submit` → `{reportId,status:"APPROVING",approvalId,autoApproved,policyCheck:{...}}`（有 `BLOCK` 未解决 → `30002`；`OVER_LIMIT` 且无超标说明 → `30002`；无费用项 → `20001`）；`POST /expenses/reports/{id}/withdraw` → `{reportId,status:"DRAFT"}`；`GET /expenses/reports/{id}/export?format=XLSX|PDF` → **二进制流**（非 Result，`Content-Disposition: attachment`）；`POST /employee/trips/{tripId}/quick-reimburse`（`{dryRun:true}` 默认预检）→ `{tripId,reportId,dryRun,canSubmit,totalAmount,currency,items:[{category,amount,source,invoiceMatched}],missingInvoices:[...],blockers:[{code,message}],policyCheck:{...}}`；`POST /expenses/reports/{id}/remind`（`{channels:["INAPP"],message}`，4h 一次否则 `30022`）→ `{remindId,channels,sentAt,nextAllowedAt}`。
### 3.7 发票 `/api/v1/invoices`
- `POST /invoices/upload`：`multipart/form-data`，`file` 必填 + 可选 `invoiceType/invoiceCode/invoiceNo/amount/taxAmount/totalAmount/issueDate` → `{invoiceId,invoiceNo,invoiceCode,amount,taxAmount,totalAmount,issueDate,verifyStatus:"PENDING",ocrUsed:true}`；重复发票 → `30009`。
- `POST /invoices/verify`：`{"invoiceIds":[9001,9002]}` → `{"results":[{"invoiceId":9001,"status":"VALID","duplicated":false},{"invoiceId":9002,"status":"DUPLICATED","duplicated":true,"refInvoiceId":9001,"message":"发票重复，已存在同代码同号码记录"}]}`
- `GET /invoices?page=1&size=20` → `PageResult<{invoiceId,invoiceCode,invoiceNo,amount,taxAmount,totalAmount,issueDate,invoiceType,verifyStatus,fileUrl}>`
### 3.8 搜索与比价 `/api/v1`
**POST `/api/v1/search/flights`**（另有 `/hotels`、`/cars`）· 请求为自由 JSON（原样合并进每条 option）：`{"from":"PEK","to":"SHA","date":"2026-11-24","city":"上海"}` · 响应是**异步占位**（限流 60/min）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "searchId": "sr_1a2b3c4d", "status": "PENDING", "estimateMs": 12000 } }
```
**GET `/api/v1/search/{searchId}`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "searchId": "sr_1a2b3c4d", "status": "DONE", "productType": "FLIGHT", "query": { "from": "PEK", "to": "SHA", "date": "2026-11-24" },
    "suppliers": [ { "code": "SUP_A", "name": "供应商A（航司直连）", "costMs": 12, "status": "OK" }, { "code": "SUP_B", "name": "供应商B（聚合平台）", "costMs": 9, "status": "OK" },
                   { "code": "SUP_C", "name": "供应商C（协议价）", "costMs": 12001, "status": "TIMEOUT" } ],
    "options": [
      { "supplier": "SUP_A", "productType": "FLIGHT", "price": "1180.00", "currency": "CNY", "taxIncluded": true,
        "baggage": "20kg", "refundPolicy": "起飞前 2h 可退，手续费 200", "breakfast": true,
        "from": "PEK", "to": "SHA", "date": "2026-11-24", "quoteId": "q_9f8e7d6c", "searchId": "sr_1a2b3c4d",
        "expiresAt": "2026-11-20T19:57:00", "quoteHash": "3f8a2c1d9e4b7a60" },
      { "supplier": "SUP_B", "productType": "FLIGHT", "price": "1050.00", "currency": "CNY", "taxIncluded": true,
        "baggage": null, "refundPolicy": "不可退改", "breakfast": false, "cancelFee": 200,
        "from": "PEK", "to": "SHA", "date": "2026-11-24", "quoteId": "q_1a2b3c4d", "searchId": "sr_1a2b3c4d",
        "expiresAt": "2026-11-20T19:57:00", "quoteHash": "8c1e..." } ],
    "costMs": 12030 } }
```
缓存在 Cache/Redis 10 分钟，过期或不存在 → `30005`；`status=PENDING` 时**没有** `options/suppliers` 字段，需轮询。option 组成：供应商业务字段 `supplier/productType/price/currency/taxIncluded/baggage/refundPolicy/breakfast`（`SUP_B` 额外 `cancelFee` 数字，`SUP_C` 额外 `corporateRate:true`）+ 查询条件原样字段 + 平台字段 `quoteId/searchId/expiresAt/quoteHash`。

**POST `/api/v1/search/{searchId}/compare`** · 请求 `{"limitAmount":"2000.00","sortBy":"PRICE"}`（`sortBy` 仅回显）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "comparisonId": "cmp_a1b2c3", "searchId": "sr_1a2b3c4d",
    "normalized": [
      { "quoteId": "q_1a2b3c4d", "supplier": "SUP_B", "price": "1050.00", "comparablePrice": "1400.00",
        "diffFactors": ["不含行李额(+200.00)", "不可退改(风险折算+150.00)"], "policyPass": true },
      { "quoteId": "q_9f8e7d6c", "supplier": "SUP_A", "price": "1180.00", "comparablePrice": "1180.00",
        "diffFactors": ["退改手续费更高"], "policyPass": true } ],
    "bestByPrice": "q_9f8e7d6c", "bestByPolicy": "q_9f8e7d6c",
    "incomparable": [ { "quoteId": "q_zzz", "supplier": "SUP_C", "reason": "缺失价格或币种，不参与比较" } ],
    "sortBy": "PRICE" } }
```
归一化加价：`taxIncluded=false` → +6%；`baggage=null` → +200.00；`refundPolicy` 含「不可退」→ +150.00；含「手续费」只记录文字不加价。`normalized` 固定按 `comparablePrice` 升序，`bestByPrice` 恒为第一条；`searchId` 仍 `PENDING` 时返回 `{"searchId":...,"status":"PENDING","normalized":[],"incomparable":[]}`（**无 bestBy\*** 字段）。

**报价校验**：`GET /quotes/{quoteId}` → 单条 option 原样（过期 → `30004`）；`POST /quotes/{quoteId}/verify`（可选 `Idempotency-Key`）→ `{"valid":true,"priceChanged":false,"available":true,"currentPrice":"1180.00","currency":"CNY","expiresAt":"2026-11-20T20:07:00","quoteHash":"3f8a..."}`。
### 3.9 Agent 会话 `/api/v1/agent/sessions`
**POST `/api/v1/agent/sessions`** · 请求 `{"scene":"TRIP_PLAN","tripId":5001}`（`scene`：`TRIP_PLAN`/`EXPENSE`/`POLICY_QA`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "sessionId": "s_1900000000000001", "id": 1900000000000001, "status": "ACTIVE", "expiresAt": "2026-11-20T23:50:00.100" } }
```
路径 `sid` 接受 `"s_1900000000000001"` 或纯数字 `"1900000000000001"`。

**POST `/api/v1/agent/sessions/{sid}/messages`** · 请求 `{"content":"帮我订下周去上海的机票","clientMsgId":"c-001"}`（限流 6/min，超限 `30026`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "messageId": 20001, "runId": "r_3001", "status": "SUCCEEDED",
            "streamUrl": "/api/v1/agent/sessions/s_1900000000000001/stream?runId=r_3001" } }
```
单飞冲突（同轮已有执行者）：`{"messageId":null,"runId":"r_3001","status":"REPLAYED","streamUrl":"...","note":"同一轮已有执行者，直接回放已有 run"}`。该接口**同步阻塞**，返回时回复已生成完毕；SSE 只是「回放打字机效果」。会话非 ACTIVE → `30010`；模型异常 → `40003`。

**GET `/api/v1/agent/sessions/{sid}/stream`（SSE）** · `Content-Type: text/event-stream`，超时 120s，**只有 4 种 event**

| event name | data JSON | 说明 |
| --- | --- | --- |
| `plan_update` | `{"step":1,"total":2}` | 固定只发一次，进度条用 |
| `token` | `{"delta":"这段是 24 个字符的回复切片"}` | 回复切片，每片 24 字符，多次 |
| `done` | `{"runId":"r_3001","status":"SUCCEEDED"}` | 正常结束 |
| `error` | `{"code":40003,"message":"..."}` | 异常时替代 done |

```
event:plan_update / data:{"step":1,"total":2}
event:token       / data:{"delta":"我从你的描述里抽到：{trip.city"}
event:token       / data:{"delta":"上海...}"}
event:done        / data:{"runId":"r_3001","status":"SUCCEEDED"}
```
**注意**：`@Operation` 注释写的 `tool_call` 事件**代码并未发送**；工具调用只在 `GET /{sid}/messages` 的 `toolCalls` 字段（当前恒 `[]`）。`EventSource` 无法带 `Authorization` 头，需用 `fetch + ReadableStream` 自行解析 `event:`/`data:`。

**GET `/api/v1/agent/sessions/{sid}/messages?page=1&size=20`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "list": [
      { "messageId": 20000, "role": "USER", "content": "帮我订下周去上海的机票", "toolCalls": [],
        "runId": "r_3001", "createdAt": "2026-11-20T19:50:00+08:00" },
      { "messageId": 20001, "role": "ASSISTANT", "content": "我从你的描述里抽到：...", "toolCalls": [],
        "runId": "r_3001", "createdAt": "2026-11-20T19:50:01+08:00" } ],
    "total": 2, "page": 1, "size": 20 } }
```
**会话其它**：`GET /{sid}` → `{sessionId,scene,status,tripId,snapshotVersion,slots,expiresAt}`（`slots` 目前恒 `{}`）；`DELETE /{sid}`（置 `CLOSED`）；`POST /{sid}/resume` → `{sessionId,snapshotVersion,restoredAt,pendingToolCalls:[],context:{slots,recentMessages:<int>},status}`；`POST /{sid}/cancel` → `{runId,status:"CANCELLED"}`（无运行中 run 时 `runId=null`）。
### 3.10 制度 `/api/v1/policies` + 管理端
**POST `/api/v1/policies/check`**（限流 30/min）· 请求 `{"employeeId":1004,"tripType":"DOMESTIC","cityLevel":"TIER_1","items":[{"category":"HOTEL","amount":"600.00","currency":"CNY","date":"2026-11-24"}]}`（`employeeId` 缺省=当前用户；`category ∈ AIRFARE/HOTEL/MEAL/TRANSPORT/OTHER`）

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "result": "PASS", "totalAmount": "600.00", "allowedAmount": "600.00", "currency": "CNY", "violations": [],
    "citations": [ { "clauseId": 501, "docId": 3001, "versionNo": 1, "page": 1, "paragraph": 1,
                     "text": "一线城市（北京、上海、广州、深圳）住宿标准不超过 600 元/晚，超标部分不予报销。" } ],
    "ruleVersion": 1, "employeeId": 1004 } }
```
超标时 `violations` 元素：`{"category":"HOTEL","actual":"800.00","limit":"600.00","excess":"200.00","ruleCode":"HOTEL_LIMIT","severity":"WARN","message":"一线城市住宿标准不超过 600 元/晚，超标部分不予报销"}`；`severity` 由 DSL `action` 映射（`FORBID→DENY`、`NEED_APPROVAL→NEED_APPROVAL`、其它→`WARN`）。无已发布规则时 `result=PASS`、`ruleVersion=0`、`citations=[]`。

**POST `/api/v1/policies/explain`** · 请求 `{"question":"上海住宿能报多少？","context":{"cityLevel":"TIER_1","amount":"700.00"}}`

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "answer": "一线城市住宿标准不超过 600 元/晚，超标部分不予报销。",
    "citations": [ { "docId": 3001, "versionNo": 1, "page": 1, "paragraph": 1,
                     "text": "一线城市（北京、上海、广州、深圳）住宿标准不超过 600 元/晚，超标部分不予报销。" } ],
    "confidence": 0.6, "degraded": true } }
```
无命中条款：`{"answer":"未在制度中找到依据，建议联系财务或 HR 确认。","citations":[],"confidence":0.0,"degraded":true}`。`explain` 的 citation **没有 `clauseId`**（`check` 的有）。

**管理端制度**：`POST /admin/policies/documents`（multipart `file`+`title`+可选 `effectiveFrom/scope`）→ `{docId,status:"READY",taskId:"ex-3001"}`；`GET /admin/policies/documents` → `PageResult<{docId,title,fileName,fileUrl,status,currentVersion,clauseCount,effectiveFrom,scope,createdAt}>`；`GET /admin/policies/documents/{id}` → 上述 + `clauses[]`；`GET /admin/policies/documents/{id}/extraction` → `{docId,status,versionNo,clauses:[clauseView],stats:{total,autoPassed,needReview}}`；`PUT /admin/policies/documents/{id}/extraction`（`{clauses:[{clauseId,ruleDsl,enabled}]}`）→ `{versionId,status,versionNo}`；`POST /admin/policies/documents/{id}/publish` → `{versionNo,effectiveAt,ruleCount}`（冲突 → `30012`）；`GET /admin/policies/rules` → `{list:[clauseView],total}`；`PUT /admin/policies/rules/{id}` → `clauseView`；`GET /admin/policies/versions` → `{list:[{docId,title,versionNo,ruleCount,status,current,publishedAt}]}`；`POST /admin/policies/versions/{no}/rollback` → `{versionNo,from}`。
`clauseView` = `{clauseId,seq,text,category,sourceRef:{page,paragraph},confidence:0.93,ruleDsl:{...},ruleCode:"HOTEL_LIMIT",needsReview:false,enabled:true,versionNo:1}`；`ruleDsl` = `{code,category,when:{cityLevel:[],tripType:[]},limit:{field,op,value,currency},action,message}`，`action ∈ {DENY_EXCESS,NEED_APPROVAL,FORBID}`。
### 3.11 运维 `/api/v1/ops`
**GET `/api/v1/ops/metrics`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "agentRuns": 12, "failed": 1, "replayed": 2, "replayRate": 0.1667,
            "aiEnabled": true, "redisEnabled": true, "mqEnabled": false,
            "recentEvents": [ { "type": "APPROVAL_DECIDED",
                                "payload": { "approvalId": 9101, "action": "APPROVE", "bizType": "TRIP", "bizId": 5001, "onBehalfOf": null },
                                "at": "2026-11-20T19:40:00.930" } ] } }
```
`recentEvents` 缓存最近 200 条，接口只回 20 条；`payload` 是各事件自定义 map。

**GET `/api/v1/ops/agent/runs?status=&page=1&size=20`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "list": [ { "runId": "r_3001", "sessionId": "s_1900000000000001", "roundNo": 1, "status": "SUCCEEDED",
                        "tokensIn": 14, "tokensOut": 26, "toolCallCount": null,
                        "startedAt": "2026-11-20T19:50:00+08:00", "finishedAt": "2026-11-20T19:50:01+08:00", "costMs": 1023 } ],
            "total": 12, "page": 1, "size": 20 } }
```
另：`GET /ops/agent/runs/{id}` → `{runId,status,result,errorMsg,leaseOwner,leaseExpireAt}`；`GET /ops/single-flight` → `["sf:..."]`；`GET /ops/models` → `{defaultModel,extractionModel,visionModel,timeoutSeconds,aiEnabled}`；`PUT /ops/models/{id}` → `{model,applied,note}`。

**GET `/api/v1/ops/providers`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "dataMode": "live",
            "duffel": { "enabled": true, "configured": false, "tokenPrefix": "", "baseUrl": "https://api.duffel.com" },
            "amadeus": { "enabled": false, "configured": false, "note": "Amadeus 已暂停自助注册，默认关闭" },
            "fx": { "enabled": true, "endpoint": "https://open.er-api.com/v6/latest/CNY" } } }
```
另：`POST /ops/providers/duffel/probe?from=PEK&to=HKG` → `{ok,offers,currency,route,date,dataMode}` 或 `{ok:false,reason,route,date}`；`POST /ops/providers/amadeus/probe` → `{ok,offers}` 或 `{ok:false,reason}`。

**GET `/api/v1/ops/reconciliation?reportNo=EX20261120001`**

```json
{ "code": 0, "message": "ok", "traceId": "8f3c...",
  "data": { "reportNo": "EX20261120001", "reportStatus": "APPROVING", "tripId": 5001,
    "reportTotal": "1880.00", "itemTotal": "1880.00", "invoiceTotal": "1352.45", "bookedTotal": "1280.00",
    "itemCount": 2, "invoiceCoveredCount": 1, "currency": "CNY", "balanced": false,
    "diffs": [ { "type": "MISSING_INVOICE", "itemId": 14002, "category": "HOTEL", "amount": "600.00", "message": "费用项没有关联发票" },
               { "type": "AMOUNT_MISMATCH", "itemId": 14001, "itemAmount": "1280.00", "invoiceAmount": "1280.00", "message": "费用项与发票金额不一致" } ],
    "checkedAt": "2026-11-20T19:55:00.302" } }
```
`diffs[].type ∈ {TOTAL_MISMATCH, MISSING_INVOICE, AMOUNT_MISMATCH, NO_REPORT}`。另：`GET /ops/reconciliation/trip?tripNo=TR20261119001`（无报销单时 `{tripNo,reportNo:null,balanced:false,diffs:[{type:"NO_REPORT",message:...}]}`）、`GET /ops/reconciliation/unbalanced?limit=20` → 数组 `[{reportNo,reportStatus,diffCount,diffs}]`、`GET /ops/reconciliation/schema` → 口径说明。
### 3.12 组织 `/api/v1/admin`、字典与预订
- `GET /admin/employees?deptId=&page=1&size=20` → `PageResult<{employeeId,name,phone,deptId,level,role,status}>`；`POST /admin/employees`（`{name,phone,deptId,level,role}`）、`PUT /admin/employees/{id}`（`{deptId,level,role,status}`）。
- `GET /admin/departments` → `[{deptId,name,parentId,budgetAmount,budgetUsed,period}]`；`POST /admin/departments`（`{name,parentId,budgetAmount,period}`）；`GET /admin/budgets` → `{list:[部门数组]}`；`PUT /admin/budgets/{id}`（`{budgetAmount,period}`）→ `{deptId,budgetAmount,period}`。权限：`employees/departments` 写操作需 `TENANT_ADMIN`，`budgets` 需 `FINANCE`/`TENANT_ADMIN`，否则 `10003`。
- `GET /api/v1/common/airports?keyword=上海&limit=20` → `{list:[...],total,datasetSize}`；`GET /api/v1/common/city-level?city=上海` → `{city,iata:"SHA",cityLevel:"TIER_1",timezone:"Asia/Shanghai"}`。
- 预订：`POST /bookings`（**必填** `Idempotency-Key`，body `{quoteId,tripId,...}`）→ `{bookingId,orderNo,status,amount,currency,expiresAt,idempotentReplay}`；`GET /bookings/{id}`、`GET /bookings/{id}/timeline`、`POST /bookings/{id}/pay`（`{channel:"ALIPAY"}` → `{payUrl,tradeNo,status,mock}`）、`POST /bookings/{id}/cancel`、`POST /bookings/{id}/compensate`。预订要求差旅 `APPROVED`/`BOOKING`，否则 `30008`；报价校验失败 → `30004`。
## 4. 错误码表（`common/ErrorCode.java`）

| code | HTTP | message | 前端处理建议 |
| --- | --- | --- | --- |
| 0 | 200 | ok | 成功 |
| 10001 | 401 | 未登录 | 清 token → 跳登录 |
| 10002 | 401 | token 过期 | 用 refreshToken 续期，失败再登录 |
| 10003 | 403 | 无权限 | Toast，不跳转 |
| 10004 | 403 | 租户不匹配 | 同上 |
| 20001 | 200 | 参数校验失败 | 表单行内报错（message 含字段名）；404 也复用它 |
| 20002 | 200 | 文件类型不支持 | 上传前校验 |
| 20003 | 200 | 文件过大 | 上传前校验（≤20MB） |
| 30001 | 200 | 预算不足 | 提示申请追加预算 |
| 30002 | 200 | 制度不允许（超标/禁止） | 引导改选或走特批 |
| 30003 | 200 | 需特批 | 展示特批入口 |
| **30004** | 200 | **报价已过期** | 强制重新搜索比价 |
| 30005 | 200 | 供应商无可售资源 | 空态 + 重试 |
| 30006 | 200 | 重复提交 | 禁用按钮，复用上次结果 |
| **30007** | 200 | **当前状态不允许该操作** | 刷新详情后重试（最高频） |
| 30008 | 200 | 审批未通过 | 禁止预订 |
| 30009 | 200 | 发票重复 | 高亮已存在发票 |
| 30010 | 200 | 会话已过期 | 重建 Agent 会话 |
| 30011 | 200 | 规则版本未发布 | 管理端引导发布 |
| 30012 | 200 | 规则冲突 | 展示冲突条款 |
| 30013 | 200 | 单飞执行中 | 用返回的已有 runId 回放 |
| 30014 | 200 | 意见不存在或已删除 | 折叠该条意见 |
| 30015 | 200 | 无权查看该意见 | 从列表移除 |
| 30016 | 200 | 审批已被处理 | 刷新待办列表 |
| 30017 | 200 | 批量审批部分失败 | 用 `results[]` 渲染逐条结果 |
| 30018 | 200 | 意见模板变量缺失 | 提示补变量 |
| 30019 | 200 | 补充材料已超期 | 引导重新发起 |
| 30020 | 200 | 代理审批冲突 | 提示时间段重叠 |
| 30021 | 200 | 自动审批规则冲突 | 改优先级/条件 |
| 30022 | 200 | 操作过于频繁 | 倒计时禁用（验证码 60s / 催办 4h） |
| 30023 | 200 | 草稿版本冲突 | 重新拉草稿详情（version 已变） |
| 30024 | 200 | 草稿已过期 | 丢弃并新建 |
| 30025 | 200 | 低置信槽位未确认 | 弹确认框，带 `confirmLowConfidence:true` 重提 |
| 30026 | 429 | 触发限流 | 按 `Retry-After` 退避 |
| 40001 | 200 | 供应商超时 | 降级展示可售结果 |
| 40002 | 200 | 支付回调验签失败 | 仅回调侧 |
| 40003 | 200 | 模型调用失败 | SSE `error` 同码；可重发消息 |
| 40004 | 200 | 消息投递失败 | 静默重试 |
| 50000 | 500 | 系统异常 | 全局兜底 |

未命中枚举的 code 一律按 `50000` 兜底。
## 5. 演示账号与 Mock 验证码
来源：`GET /api/v1/auth/demo-accounts`（免鉴权）+ `sql/seed.sql` 实际落库数据。

| 手机号 | 姓名 | 角色 | level | deptId | employeeId | 说明 |
| --- | --- | --- | --- | --- | --- | --- |
| 13800000001 | 王管理 | `TENANT_ADMIN` | M2 | 10 交付部 | 1001 | 全权限（`permissions=["*"]`） |
| 13800000002 | 赵财务 | `FINANCE` | P7 | 10 | 1002 | 报销/发票/补充材料/制度读 |
| 13800000003 | 李经理 | `APPROVER` | M1 | 10 | 1003 | 审批动作/制度读/差旅读 |
| 13800000004 | 张三 | `EMPLOYEE` | P6 | 10 | 1004 | **主演示员工**：差旅 5001/5002、发票 9001、模板 6001 |
| 13800000005 | 李四 | `EMPLOYEE` | P5 | 20 市场部 | 1005 | seed 有，但**不在 `/demo-accounts` 列表** |

- Mock 验证码：**固定 `123456`**（`tea.sms.mock=true`、`fixed-code=123456`），缓存 5 分钟（`expireIn=300`），同手机号 60 秒限频（`retryAfter=60`）。关闭 mock 后随机 6 位且只打日志，响应里不再有 `mockCode`。
- 未知手机号登录会自动建员工：`tenantId=1`、`role=EMPLOYEE`、`level=P5`、`name="员工"+手机号后 4 位`；`status=0` 登录 → `10003`「账号已停用」。
- seed 关键数据（可直接做 mock 常量）：部门 10（预算 50000，已用 32000）、20（30000/12000）；制度 `docId=3001` 已发布 v1 共 8 条（501-506 带 DSL：HOTEL TIER_1 600 / TIER_2 450 / OTHER 350、AIRFARE 2000 需特批、MEAL 100、TRANSPORT 200；507/508 为说明性条款）；意见模板 7001-7003；自动审批规则 8001（≤2000 且 PASS 自动通过）、8002（FORBIDDEN 自动驳回）；发票 9001（`VALID`，金额 1280.00）。
## 6. 前端必读：源码里发现的不一致与坑
1. **`trip.origin` 是必填但表单没有对应字段**：`forms/TRIP_APPLY.requiredKeys` 与 `DraftService.missing()` 都要求 `trip.origin`，但 `steps[].fields` 只列了 purpose/destination/startDate/endDate/budgetAmount/segments。纯表单流程必然 `20001 缺少必填字段：trip.origin`，前端需自行补一个 `CITY` 输入框（建议放 step 1）。
2. **`PATCH /drafts/{id}/slots` 不返回 `slots`**，只回 `version/filledKeys/missingKeys/conflicts/warnings`，写完必须重 `GET /drafts/{id}`。
3. **低置信确认是二次调用**：`extract` 只标 `needConfirmKeys`，`commit` 不带 `confirmLowConfidence:true` 直接 `30025` 失败。
4. **`commit` 幂等回放不同构**：`{bizType,bizId,idempotentReplay:true}`，无 `tripId/status/nextAction`，需按 `bizId` 兜底跳转。
5. **`plan-card.offers.alternatives` 恒 `[]`、`offers.selected` 可能 `null`**；`compliance.citations` 在 `PASS` 时也可能多条，别当违规证据渲染。
6. **`plan-card.budget` 取租户下「第一个部门」**（`selectOne(tenantId eq).last("limit 1")`），与员工 `deptId` 无关，多部门演示数字会不对。
7. **时间格式两套并存**：同一 `dueAt` 在 `POST supplement-requests` 是 `"2026-11-23T19:45:00.120"`，在 `GET supplement-requests` 是 `"2026-11-23T19:45:00+08:00"`。前端统一按可解析 ISO 本地时间处理，别做字符串比较。
8. **SSE 没有 `tool_call` 事件**（注释写了但代码没发），且 `EventSource` 无法带 `Authorization`；只能用 `fetch+ReadableStream` 解析，或轮询 `GET /{sid}/messages`。
9. **`messages.toolCalls` 恒 `[]`**：`ChatService` 只在 run 结束时整段落库，没有增量工具轨迹。
10. **`GET /employee/approvals` 内存分页且只查 `PENDING`**（不含 `HOLDING`），但 `actions` 允许操作 `HOLDING` → 「被挂起的单子」在待办列表里看不到，只能从详情或其它入口进入。
11. **`GET /employee/approvals/batch/{batchId}` 是桩**（恒 `DONE`、`results:[]`），批量结果只能看 POST 响应体。
12. **`summary.history` 三值写死**（0/0/"0.00"）、`opinions.unread` 恒 0，不要当真实指标展示。
13. **`GET /employee/trips/{id}.bookings` 是裸实体**：主键叫 `id`（不是 `bookingId`），还暴露 `itemsJson`/`timelineJson` 未解析字符串。
14. **搜索是异步的**：`POST /search/*` 立刻返回 `PENDING` 且**无 options**，必须轮询 `GET /search/{searchId}` 到 `DONE`；结果只缓存 10 分钟，过期 `30005`。
15. **`POST /quotes/{quoteId}/verify` 过期时抛 `30004` 而非返回 `valid:false`**，catch 分支要覆盖。
16. **`compare.sortBy` 只回显不生效**，`normalized` 固定按 `comparablePrice` 升序，`bestByPrice` 永远是第一条。
17. **发票问题 `issueId === itemId`**（问题内嵌在费用项），别当独立实体做 CRUD。
18. **`GET /opinions` 返回数组而非分页对象**，内部仍有 `skip/limit`（`page/size` 生效但拿不到 `total`）。
19. **`POST /invoices/verify` 没有真实税局查验**：仅按 `amount>0` 判 `VALID`，演示别承诺「税局联网查验」。
20. **`13800000005`（李四）在 seed 有但不在 `/demo-accounts`**，只按该接口渲染快捷登录会少一个账号。
21. **`POST /drafts` 带 `templateId` 会强制把 `scene` 改成 `TRIP_APPLY`**（即使传了 `EXPENSE_REPORT`）。
22. 预留恒空字段（先留占位别投入联调）：`drafts.conflicts`/`drafts.suggestions`、`extract.citations`、`plan-card.offers.alternatives`、`suggestions.degraded`、`resume.pendingToolCalls`。