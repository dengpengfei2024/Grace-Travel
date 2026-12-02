# 架构设计说明

> 本文说明 Grace-Travel 的分层、领域模型、核心链路与关键设计取舍。配合 [README](../README.md) 与 [接口契约](api-contract.md) 阅读。

## 一、设计目标

| 目标 | 落地方式 |
| --- | --- |
| **判定可审计** | 制度 → 可版本化 DSL → 纯代码规则引擎判定 → 回链条款原文 |
| **AI 可替换** | 所有模型调用收敛在 `AiService`/`Spring AI` 抽象层，换模型只改配置 |
| **外部可降级** | 供应商防腐层 + 单家超时降级 + 报价快照 + 下单前二次校验 |
| **写操作可重放** | 幂等键 + 结果缓存 + 唯一索引；跨服务失败走 Saga 补偿 |
| **长任务可控** | 回复先生成落库、SSE 只做回放；单飞锁防重、运行记录可恢复 |
| **能力可复用** | 领域能力同时以 Function Calling（站内）与 MCP（对外）暴露 |

## 二、分层架构

```mermaid
flowchart TB
    subgraph L1["① 接入层"]
        WEB["PC 管理端"]
        MCPC["MCP Client"]
        SWAGGER["OpenAPI / Swagger"]
    end
    subgraph L2["② 应用层（领域状态机）"]
        A["认证"] --- T["差旅"] --- D["草稿"] --- P["审批"] --- E["报销"] --- I["发票"] --- B["比价预订"]
    end
    subgraph L3["③ Agent 层（只编排不判定）"]
        C1["ChatClient"] --- C2["工具注册"] --- C3["SSE 回放"] --- C4["运行记录/单飞"]
    end
    subgraph L4["④ 规则层"]
        R1["文档解析 → DSL"] --- R2["版本/冲突"] --- R3["判定 + 回链"]
    end
    subgraph L5["⑤ 供应商适配层"]
        S1["SupplierClient"] --- S2["真实适配"] --- S3["Mock 供应商"] --- S4["归一化/快照"]
    end
    subgraph L6["⑥ 数据层"]
        DB[("MySQL")] --- RD[("Redis")] --- MQ["MQ(可选)"] --- FS["文件存储"]
    end
    L1 --> L2
    L2 --> L3
    L2 --> L4
    L2 --> L5
    L3 --> L4
    L3 --> L5
    L2 --> L6
```

**跨层规则**：只允许上层调用下层；`module/*` 内 Controller → Service → Mapper 单向依赖；供应商与模型只出现在适配层与 Agent 层。

## 三、领域模块

| 模块 | 职责 | 关键设计 |
| --- | --- | --- |
| `auth` | 登录、JWT、角色权限 | 验证码限流；token 版本号实现"登出即失效" |
| `trip` | 差旅申请、行程段、行程卡片 | plan-card 聚合比价/合规/预算 |
| `draft` | 双模草稿、槽位、提交 | 槽位来源 + 置信度 + CAS 版本号 |
| `approval` | 审批节点、批量、加签、代理 | 统一动作契约 `action + opinion + opinions[]` |
| `opinion` | 意见链、可见性、@提醒 | 服务端可见性过滤、2 层折叠 |
| `expense` | 报销单、费用项、补充材料 | 阻断项闸门、状态机与超时 |
| `invoice` | 上传、PDF/OCR 识别、查重 | PDFBox 优先、唯一索引兜底 |
| `policy` | 制度解析、规则版本、合规预检 | 冲突检测、版本回滚、条款回链 |
| `search` | 异步搜索、多供应商比价 | 单家超时降级、报价快照 |
| `booking` | 下单、支付回调、补偿 | 幂等键、Saga、失效重搜重试 |
| `chat` | 会话、工具编排、SSE | 单飞锁、run 记录、断点恢复 |
| `mcp` | MCP Server 工具 | 11 个只读工具 |
| `ops` | 指标、运行记录、探活、对账 | 只读对账、模型热切换 |

## 四、数据模型（20 表按域分组）

| 域 | 表 | 说明 |
| --- | --- | --- |
| 组织权限 | `employee`、`department`、`budget` | 员工、部门、部门预算 |
| 差旅 | `trip_request`、`trip_template` | 差旅单与行程模板 |
| 草稿 | `draft` | 槽位 JSON、版本号、过期时间 |
| 审批 | `approval_item`、`approval_rule`、`approval_opinion`、`opinion_template_`、`approval_delegation`、`approval_sla` | 节点、规则、意见链、模板、代理、时效 |
| 报销 | `expense_report`、`expense_item`、`supplement_request` | 单据、费用项（内嵌票据问题）、补充材料 |
| 发票 | `invoice` | 发票号唯一索引、查验状态 |
| 制度 | `policy_document`、`policy_clause` | 文档版本、条款（含 `rule_dsl`、`source_ref`） |
| 搜价 | `search`、`quote`（缓存为主，落库为辅） | 搜索结果与报价快照 |
| 订单 | `booking_order` | 状态机、时间线 JSON |
| Agent | `agent_session`、`agent_message`、`agent_run` | 会话、消息、运行记录 |

> 本项目**不使用物理外键**：便于迁移与避免级联锁，一致性由应用层校验 + 唯一索引 + 对账兜住。

## 五、三条核心链路

### 5.1 一句话 → 差旅单

```mermaid
sequenceDiagram
    participant U as 员工
    participant W as 前端
    participant D as DraftService
    participant P as PolicyEngine
    participant T as TripService

    U->>W: 输入"下周从北京去上海，3 天，预算 3000"
    W->>D: POST /drafts/{id}/extract
    D-->>W: 槽位（source=CHAT + confidence）
    W->>P: POST /policies/check
    P-->>W: result/violations/citations
    W->>D: PATCH /drafts/{id}/slots（表单改动，source=FORM）
    W->>D: POST /drafts/{id}/commit
    D->>T: 生成 trip_request（幂等）
    T-->>W: tripId + nextAction=CONFIRM_PLAN_CARD
```

### 5.2 比价 → 下单 → 出票

```mermaid
sequenceDiagram
    participant W as 前端
    participant S as SearchService
    participant C as SupplierClient
    participant B as BookingService
    participant P as 供应商

    W->>S: POST /search/flights（立即返回 PENDING）
    S->>C: 逐家调用（独立超时）
    C->>P: 报价请求
    P-->>C: 报价
    C-->>S: 归一化（含汇率）
    S-->>W: 轮询到 DONE + 快照
    W->>B: 创建订单（Idempotency-Key）
    B->>P: 下单前二次校验
    P-->>B: 有效 / 过期
    B-->>W: CONFIRMED 或 30004
```

### 5.3 报销 → 风控 → 财务

```mermaid
flowchart LR
    A["费用项归集"] --> B["发票上传/识别"]
    B --> C["查重（30009）"]
    C --> D["问题分级 WARN / BLOCK"]
    D -->|有 BLOCK 未解决| E["拒绝提交（30002）"]
    D -->|无阻断| F["提交 → 审批 → 财务复核"]
    F --> G["补充材料（NEED_SUPPLEMENT）"]
    G --> F
    F --> H["PAID 已打款"]
```

## 六、关键设计取舍

| 问题 | 选择 | 代价 | 不选替代方案的原因 |
| --- | --- | --- | --- |
| 合规判定 | 自研 DSL + 纯代码引擎 | 表达力有限，仅覆盖限额类 | Drools/QLExpress 学习与运维成本高，规则简单时反而黑盒 |
| 规则存储 | MySQL JSON 字段 | 无法用 SQL 高效筛选 | 拆多表会导致每次加维度都改表结构 |
| 表单与对话 | 共享槽位 + 来源/置信度 | 需维护合并策略 | 二选一都会丢确定性或效率 |
| 并发控制 | 版本号 CAS | 冲突需重试 | 悲观锁会让"同时编辑"不可用 |
| 流式传输 | 手写 SSE 解析 | 需自行处理分帧与中断 | EventSource 无法携带鉴权头；WebSocket 双向能力用不上 |
| 幂等 | 三层（键/缓存/唯一索引） | 实现成本高 | 单层都会在特定失效场景漏掉 |
| 跨服务事务 | Saga 补偿 | 存在可见中间态 | 2PC 外部系统不支持；TCC 成本过高 |
| 供应商聚合 | 逐家等待 + 单家超时 | 总耗时≈各家之和 | 完全并行需要更强的超时与结果聚合设计（Roadmap） |

## 七、非目标与已知边界

- **不做**真实短信、真实支付；相关能力为 Mock。
- **不做**生产级多租户隔离（仅保留 `tenantId` 字段）。
- **不做**分库分表与读写分离（演示量级）。
- **已知缺口**：事件无 outbox、发票唯一索引对 NULL 不去重、供应商串行等待、扫描版 PDF 不自动降级 OCR。
- 详细记录见 [test-report.md](test-report.md) 与仓库 Issue。