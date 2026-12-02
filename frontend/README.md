# 前端工程 · 差旅费用管理 Agent 平台（PC 管理端）

配套后端：[`../backend`](../backend)（Spring Boot 3 + Spring AI + MyBatis-Plus）。
前端技术栈：**Vue 3.5 + Vite 7 + Arco Design Vue 2.59 + Pinia + Axios**（无其他 UI 库）。
主色调：静谧蓝 `#165DFF`（与 Arco 默认 `arcoblue-6` 一致，无需覆盖色板）；成功绿 / 警告橙 / 危险红仅用于状态语义。

> 关键设计：**开发态默认走内置 Mock**，不启动后端也能把全部业务交互跑通；
> 业务接口（`src/api`）与 Mock 数据（`src/mock`）完全分离，切换真实后端只改一个环境变量。

---

## 1. 快速开始

```bash
cd frontend
pnpm install

# --- 开发模式（热更新） ---
pnpm dev        # 纯 Mock 模式（推荐开发/演示）→ http://127.0.0.1:5173
pnpm dev:real   # 真实后端模式（需先启动 tea-agent，默认 127.0.0.1:8080）

# --- 静态部署模式（内置便携版 Nginx，双击即用）---
#   Windows: 双击 deploy\启动前端.bat  → 构建 + 起 nginx → http://127.0.0.1:8088
#   停止：双击 deploy\停止前端.bat
pnpm build      # 生产构建（.env.production：VITE_USE_MOCK=true，静态包自带 Mock）
pnpm build:real # 连真实后端用的构建（VITE_USE_MOCK=false，走 nginx /api 反代）

# --- 质量验证 ---
pnpm test       # vitest：23 项接口/组件/状态机测试
pnpm e2e        # CDP 驱动 headless Chrome：13 页面 + 4 条交互链路
```

> Nginx 一键托管说明见 [deploy/README.md](./deploy/README.md)（含中文路径带来的 ASCII 运行目录方案、SSE 反代不缓冲等细节）。

演示账号（Mock 验证码固定 `123456`）：

| 手机号 | 姓名 | 角色 | 可见能力 |
| --- | --- | --- | --- |
| 13800000004 | 张三 | EMPLOYEE | 工作台、我的差旅、报销、制度问答 |
| 13800000003 | 李经理 | APPROVER | + 审批待办 |
| 13800000002 | 赵财务 | FINANCE | + 审批待办、补充材料 |
| 13800000001 | 王管理 | TENANT_ADMIN | + 运维监控 |

登录页提供「演示账号一键填充」，右上角「切换身份」可在演示中免登录切换角色。

---

## 2. 目录结构

```
frontend/
├── index.html
├── vite.config.js            # @ 别名、/api 代理、SSE 缓冲关闭
├── vitest.config.js          # 单测配置（jsdom + .vue 编译）
├── .env / .env.development   # Mock 开关、api base
├── .env.real / .env.test
├── docs/screenshots/         # 自检截图（13 页面 + 4 链路）
├── scripts/
│   ├── e2e-check.mjs         # CDP 端到端自检（断言文案 + 采集控制台错误）
│   └── inspect-page.mjs      # 单页调试工具
├── tests/
│   ├── smoke.spec.js         # 接口/状态机/SSE 事件序列
│   ├── components.spec.js    # 状态标签、表单渲染器
│   └── setup.js
└── src/
    ├── main.js / App.vue
    ├── router/index.js       # 路由表 + 登录态/角色守卫
    ├── stores/
    │   ├── index.js          # Pinia 实例
    │   └── auth.js           # 全局鉴权 store（token/用户/角色/权限）
    ├── api/
    │   ├── request.js        # Axios 封装：统一响应解包 + 全局错误 + 幂等键
    │   ├── sse.js            # SSE 客户端（fetch + ReadableStream 手工解析）
    │   └── modules/          # 10 个业务域接口（auth/draft/trip/approval/opinion/
    │                         #   expense/policy/agent/template/ops）
    ├── mock/
    │   ├── index.js          # Mock 引擎：import.meta.glob 自动聚合路由
    │   ├── db.js             # 内存库 + 种子工厂 + resetDb()
    │   ├── helpers.js        # ok/fail/MockError/paginate/currentUser
    │   ├── agentStream.js    # Mock SSE（4 种事件 + tool 事件）
    │   ├── seed/             # 8 个业务域种子（真实中文业务数据）
    │   └── handlers/         # 10 个业务域接口实现（约 90 个路由）
    ├── composables/useDraft.js   # 双模草稿状态机（乐观更新 + CAS + 防抖）
    ├── layouts/BasicLayout.vue   # 侧边栏 + 顶部栏 + 内容区
    ├── components/
    │   ├── StatusTag.vue         # 全枚举状态标签（唯一出口）
    │   ├── DualModeEntry.vue     # ★ 双模同源入口
    │   ├── FormRenderer.vue      # schema 驱动表单（含行程段编辑器）
    │   ├── AgentChatPanel.vue    # ★ SSE 流式对话（工具调用可视化）
    │   ├── PlanCard.vue          # ★ 行程聚合卡（比价/合规/预算）
    │   ├── OpinionThread.vue     # ★ 审批意见回复链（可见性/@/2 层折叠）
    │   ├── MissingInvoicePanel.vue # 缺票提醒模块
    │   └── RiskAlert.vue
    ├── utils/
    │   ├── status.js         # 枚举字典：值 → 中文 + Tag 语义色
    │   └── format.js         # 金额/日期/相对时间
    └── views/                # 11 个页面（见下表）
```

代码量：`22` 个 Vue 单文件组件（≈10.4k 行）+ `41` 个 JS 模块（≈10k 行）。

---

## 3. 路由与页面

| 路由 | 页面 | 说明 |
| --- | --- | --- |
| `/login` | Login | 手机号 + 验证码，60s 倒计时，演示账号一键填充 |
| `/workbench` | 工作台 | 指标卡 + **双模同源入口** + 最近差旅 |
| `/trips` | 我的差旅 | 状态 Tab（带角标）+ 筛选 + 提交/取消 |
| `/trips/:id` | 差旅详情 | **plan-card 聚合视图** + 行程段 + 审批时间线 + 已有订单 |
| `/drafts/:id` | 草稿编辑 | 表单/对话双 Tab + 槽位检查面板 |
| `/approvals` | 审批待办 | 统计卡 + 批量审批 + 摘要抽屉 + 意见回复链 |
| `/expenses/reports` | 我的报销 | 状态 Tab + 筛选 + 列表 |
| `/expenses/reports/:id` | 报销单详情 | 缺票提醒 + 财务补充材料 + 发票问题 + 审批进度 |
| `/policy-qa` | 制度问答 | RAG 对话 + 引用条款 + 制度自检（规则引擎） |
| `/templates/trip` | 行程模板 | 卡片/表格双视图 + 应用到草稿 |
| `/ops/monitor` | 运维监控 | 指标 + 纯 CSS 趋势图 + 供应商探活 + 对账 |

路由守卫（`src/router/index.js`）：`public` → 免登录；无 token → `/login?redirect=`；
有 token 缺用户信息 → 懒加载 `/auth/me`；`meta.roles` 不匹配 → 提示并回工作台。

---

## 4. 三个关键机制

### 4.1 双模同源（项目核心亮点）

```
                    ┌──────────────────────────────┐
  快捷表单 Tab ─────▶│  useDraft 状态机（唯一数据源）  │◀───── AI 对话 Tab
  FormRenderer       │  draftId + version(CAS)      │      AgentChatPanel
  写 source=FORM     │  slots: {key:{value,source,│      抽取 source=CHAT
  confidence=1.0     │          confidence,ts}}    │      confidence<0.75 需确认
                    └──────────────┬───────────────┘
                                   ▼
                 PATCH /employee/drafts/{id}/slots（表单写）
                 POST  /employee/drafts/{id}/extract（对话抽取）
                 POST  /employee/drafts/{id}/commit（提交，幂等）
```

- **槽位来源**：`SYSTEM 系统预填` / `TEMPLATE 模板带入` / `FORM 表单填写`（优先级最高，AI 不覆盖）/ `CHAT 对话抽取`（带置信度）。
- 表单改动 → `setSlot()` 乐观更新 + 450ms 防抖合并 → CAS 写入（`expectedVersion`，冲突回 `30023` 时自动重载）。
- 对话完成 → `extract(text)` → 后端返回 `slots/needConfirmKeys` → 重新 `GET /drafts/{id}` 刷新两侧。
- 右侧「槽位明细」实时显示每个字段的值、来源、置信度、缺失状态 —— 这就是"同源"的可视化证据。

### 4.2 统一请求层（`src/api/request.js`）

- 响应统一解包 `{code,message,data,traceId}`：`code===0` 返回 `data`，否则抛 `BizError` 并**全局提示一次**（`silent:true` 可关闭）。
- 请求拦截：注入 `Authorization: Bearer <token>`、写操作自动生成 `Idempotency-Key`。
- 错误分层：`10001/401` → 清登录态 + 跳登录（带回跳地址）；网络/超时/5xx → 统一文案。
- Mock 分支：`VITE_USE_MOCK=true` 时动态 `import('@/mock')`，生产构建不会打进 Mock 代码。

### 4.3 SSE 流式（`src/api/sse.js` + `AgentChatPanel.vue`）

浏览器 `EventSource` 无法携带 `Authorization` 头，因此统一用 `fetch + ReadableStream` 手工解析 `event:` / `data:`：

| 事件 | 处理 |
| --- | --- |
| `plan_update` | 顶部进度条（第 N/M 步） |
| `token` | 追加 delta → 打字机效果（光标闪烁） |
| `done` | 结束，触发一次槽位抽取 |
| `error` | 消息级错误 + 重试按钮 |
| `tool`（Mock 额外推送） | 工具调用过程：槽位抽取 / 差标校验 / 多供应商比价 / 生成行程卡片，含 RUNNING→SUCCESS 与耗时 |

支持 `AbortController` 停止生成；切换页面自动中断。

---

## 5. Mock 与真实后端切换

| 模式 | 命令 | 数据来源 |
| --- | --- | --- |
| Mock（默认） | `pnpm dev` | `src/mock`（内存库，刷新页面即重置） |
| 真实后端 | `pnpm dev:real` | Vite 代理 `/api` → `http://127.0.0.1:8080` |

切换只改 `VITE_USE_MOCK`；`src/api/modules/*` 与页面代码零改动。
Mock 引擎特性：`handlers/*.js` 导出路由数组，`import.meta.glob` 自动聚合；未实现的接口会**显式报错并记入 `window.__MOCK_MISSES__`**（自检脚本据此发现缺口），不会静默成功。
种子数据在 `seed/*.js`，每个域导出一个工厂函数，`resetDb()` 可整体重置。

---

## 6. 验证证据

| 项 | 结果 |
| --- | --- |
| 生产构建（Mock / 真实模式） | `vite build` 均 exit 0，产物 ≈2.1 MB |
| vitest | **23/23 通过**（认证/草稿状态机/乐观锁/提交流程/SSE 事件序列/状态标签/表单渲染） |
| CDP 端到端 | **13/13 页面 + 4/4 交互链路通过**，控制台 0 错误、0 未实现接口 |
| 截图 | `docs/screenshots/`（登录、工作台、plan-card、审批抽屉、SSE 对话等 17 张） |

E2E 交互链路：真实点击登录 → 表单写槽位同步到右侧面板 → AI 对话（工具调用 + 打字机）→ 审批列表 + 摘要抽屉。

复跑方式：

```bash
# 1) 启动 dev server
pnpm dev
# 2) 启动带调试端口的 Chrome（一次即可）
"C:\Program Files\Google\Chrome\Application\chrome.exe" --headless=new --remote-debugging-port=9222 --user-data-dir=%TEMP%\tea-cdp about:blank
# 3) 跑自检
pnpm e2e
```

---

## 7. 已知差异与限制（对接真实后端时注意）

1. **`tool` 事件**：真实后端 SSE 只发 `plan_update/token/done/error`，不推工具事件；前端已做兼容（无 tool 事件时只显示进度条），Mock 模式下才展示完整工具调用过程。
2. **缺票接口需 `tripId`**：`GET /employee/expenses/missing-invoices` 必须带 `tripId`（或 `reportId`），工作台的缺票统计按最近一条差旅查询。
3. **表单必填 `trip.origin`**：后端 `TRIP_APPLY` 的 `requiredKeys` 含 `trip.origin`，若真实后端的表单项未提供该字段，纯表单提交会失败（Mock 已在「行程信息」步骤提供出发城市）。
4. **金额与时间格式**：后端金额一律字符串（如 `"3000.00"`），时间存在带/不带 `+08:00` 两种格式，`utils/format.js` 已统一兜底。
5. **真实后端联调**：本次交付未启动后端做联调（后端需 MySQL + Redis），Mock 模式已完整跑通；切换 `pnpm dev:real` 前请确认 8080 已就绪、`/api` 代理可达。
6. **`PlanCard` 字段容错**：契约字段为 `summary/segments/offers.selected/budget.budget`，组件同时兼容 `trip/itinerary/offers.items` 等旧形态，避免后端字段演进导致白屏。