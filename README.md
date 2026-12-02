<div align="center">

# ✈️ Grace-Travel

### 差旅与报销智能体平台

**让 AI 负责"理解与解释"，让规则引擎负责"判定与兜底"**

[![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-1.1-6DB33F?logo=spring&logoColor=white)](https://spring.io/projects/spring-ai)
[![MySQL](https://img.shields.io/badge/MySQL-8.4-4479A1?logo=mysql&logoColor=white)](https://www.mysql.com/)
[![Redis](https://img.shields.io/badge/Redis-7%2B-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Vue](https://img.shields.io/badge/Vue-3.5-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Arco Design](https://img.shields.io/badge/Arco%20Design-2.59-165DFF)](https://arco.design/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

</div>

---

## 📖 项目简介

**Grace-Travel** 是一个面向企业差旅与报销场景的一体化智能体平台，覆盖 **出差申请 → 制度合规审批 → 机票比价下单 → 报销归集 → 财务复核** 的完整链路。

员工只需一句话描述出差需求（"下周从北京去上海，三天，预算三千"），系统即可抽取槽位、按制度做差标校验、并发聚合多家供应商报价并生成行程卡片；报销环节再做发票识别、查重与缺票风控。

> 🎯 **设计主旨**：AI 负责"理解自然语言"与"解释条款依据"，**合规判定与金额计算交给确定性的规则引擎与账务数据**——模型换版本、提示词微调都不会影响业务正确性。

### ✨ 六个核心设计

| 设计 | 解决什么问题 |
| --- | --- |
| 🧩 **制度即代码（Policy-as-Code）** | 制度文档解析为可版本化 DSL，规则引擎判定并回链条款原文，杜绝"模型幻觉决定能不能报" |
| 🔀 **双模同源草稿** | 快捷表单与 AI 对话共享同一份槽位状态，字段带来源与置信度，乐观锁解决并发覆盖 |
| 🔌 **供应商防腐层** | 统一 5 家供应商接口，单家超时降级、汇率归一化、报价快照 + 下单前二次校验 |
| 🔐 **写操作一致性** | 幂等键 + 结果缓存 + 唯一索引三层兜底，跨服务失败走 Saga 补偿 |
| ⚡ **Agent 流式治理** | 回复先生成落库、SSE 只做回放；单飞锁防重、运行记录可回放、支持断点恢复 |
| 🛠 **MCP 能力开放** | 11 个只读工具通过 MCP 协议暴露，站内对话与外部 Agent 共用同一套领域能力 |

---

## 🖼️ 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-workbench.png" width="440" alt="工作台"/><br/><sub><b>员工工作台 · 双模同源入口</b></sub></td>
    <td align="center"><img src="docs/screenshots/03-plan-card.png" width="440" alt="行程卡片"/><br/><sub><b>行程卡片 · 多供应商比价</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/10-approvals.png" width="440" alt="审批待办"/><br/><sub><b>审批待办 · 批量审批与摘要</b></sub></td>
    <td align="center"><img src="docs/screenshots/15-flow-agent-sse.png" width="440" alt="SSE 对话"/><br/><sub><b>Agent 对话 · 工具调用 + 打字机</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/07-report-detail.png" width="440" alt="报销详情"/><br/><sub><b>报销详情 · 缺票与补充材料</b></sub></td>
    <td align="center"><img src="docs/screenshots/11-ops-monitor.png" width="440" alt="运维监控"/><br/><sub><b>运维监控 · 指标与对账</b></sub></td>
  </tr>
</table>

> 更多截图见 [`docs/screenshots`](docs/screenshots)。

---

## 🏗️ 系统架构

```mermaid
flowchart TB
    subgraph CLIENT["接入层"]
        WEB["PC 管理端<br/>Vue 3 + Arco Design"]
        MCPC["MCP Client<br/>Claude / IDE"]
        OPEN["OpenAPI / Swagger"]
    end

    subgraph APP["应用层（领域模块）"]
        AUTH["认证与权限"]:::m
        TRIP["差旅申请"]:::m
        DRAFT["双模草稿"]:::m
        APPR["审批流转"]:::m
        EXP["报销与费用项"]:::m
        INV["发票识别"]:::m
        BOOK["比价与预订"]:::m
    end

    subgraph AGENT["Agent 层"]
        CHAT["ChatClient 工具编排"]
        SSE["SSE 流式回放"]
        RUN["运行记录 · 单飞 · 恢复"]
    end

    subgraph RULE["Policy-as-Code 规则引擎"]
        R1["制度文档 → DSL"]
        R2["版本化 · 冲突检测"]
        R3["纯代码判定 · 条款回链"]
    end

    subgraph SUP["供应商防腐层"]
        S1["SupplierClient 统一接口"]
        S2["真实供应商适配器"]
        S3["Mock 供应商"]
        S4["归一化 · 快照 · 重试"]
    end

    subgraph DATA["数据与基础设施"]
        DB[("MySQL 20 表")]
        REDIS[("Redis<br/>缓存/幂等/锁/限流")]
        MQ["RabbitMQ<br/>领域事件（可选）"]
        FS["文件存储"]
    end

    WEB --> APP
    MCPC --> AGENT
    OPEN --> APP
    APP --> AGENT
    APP --> RULE
    APP --> SUP
    AGENT --> RULE
    AGENT --> SUP
    APP --> DATA
    RULE --> DB
    SUP --> FS

    classDef m fill:#e8f3ff,stroke:#165DFF,color:#1d2129;
```

**六个技术判断**：判定不交给模型 · 表单与对话不对立 · 外部供应商不可信 · 写操作必须可重放 · 长任务必须可控 · 能力要能被复用。

详见 [docs/architecture.md](docs/architecture.md)。

---

## 🧰 技术栈

| 层次 | 选型 | 说明 |
| --- | --- | --- |
| 语言 / 运行时 | Java 17 | 编译目标 17，运行 JDK 17+ |
| 后端框架 | Spring Boot 3.5、Spring Framework 6 | Web、校验、事务、配置 |
| AI 编排 | Spring AI 1.1 | ChatClient、Function Calling、MCP Server |
| 数据访问 | MyBatis-Plus 3.5 | CRUD、分页、自动填充 |
| 数据库 | MySQL 8 | 业务主数据 + 唯一约束兜底 |
| 缓存 / 协调 | Redis 7+ | 缓存、幂等结果、单飞锁、限流 |
| 消息 | RabbitMQ 3.13（可选） | 领域事件解耦，可降级为进程内事件总线 |
| 文档 / 票据 | PDFBox、Apache POI、OpenPDF | PDF 文本抽取、报销单导出（中文字体嵌入） |
| 安全 | JJWT | JWT + 角色 + 版本号失效 |
| 前端 | Vue 3.5、Vite 7、Arco Design Vue 2.59、Pinia、Axios | PC 管理端 12 个页面 |
| 工程化 | Maven、pnpm、Vitest、CDP 端到端自检、内置 Nginx | 构建、测试、一键演示 |

> 说明：MongoDB 仅做预留（Agent 上下文存储候选），当前版本**不依赖**。

---

## 📂 仓库结构

```text
Grace-Travel/
├── backend/                    # Spring Boot 后端（tea-agent）
│   ├── src/main/java/com/tea/agent/
│   │   ├── module/             # auth / trip / draft / approval / opinion /
│   │   │                       # expense / invoice / policy / search / booking /
│   │   │                       # chat / mcp / ops / org
│   │   ├── infra/              # 缓存、幂等、单飞、事件、数据网关、限流
│   │   ├── config/ security/ common/
│   │   └── resources/          # application.yml、字体、MCP 配置
│   ├── sql/                    # schema.sql（20 表）+ seed.sql（演示数据）
│   ├── postman/                # 48 个请求的联调集合
│   ├── scripts/                # 56 个接口自动化用例（PowerShell + curl）
│   └── README.md
├── frontend/                   # Vue 3 管理端（tea-agent-web）
│   ├── src/
│   │   ├── api/                # 统一请求层 + SSE 客户端 + 10 个业务域接口
│   │   ├── mock/               # 8 域种子 + 10 域 handlers（91 条路由）
│   │   ├── components/         # 双模入口 / 行程卡片 / 意见链 / 对话面板
│   │   ├── views/              # 12 个页面
│   │   ├── composables/        # useDraft 双模草稿状态机
│   │   └── router/ stores/ utils/
│   ├── tests/                  # Vitest 单测（23 项）
│   ├── scripts/                # CDP 端到端自检
│   ├── deploy/                 # 内置便携版 Nginx（一键静态部署）
│   └── README.md
├── docs/                       # 架构、接口契约、测试报告、部署、截图
├── .github/workflows/ci.yml    # CI：后端编译 + 前端构建/单测
├── LICENSE  CHANGELOG.md  CONTRIBUTING.md  THIRD-PARTY-NOTICES.md
└── README.md
```

---

## 🚀 快速开始

### 环境要求

| 依赖 | 版本 | 是否必需 |
| --- | --- | --- |
| JDK | 17+ | ✅ |
| Maven | 3.8+ | ✅ |
| MySQL | 8.x | ✅ |
| Node.js | 20.19+ / 22.12+（推荐 22） | ✅ |
| pnpm | 8+ | ✅ |
| Redis | 7+ | 可选（不启用则走进程内缓存） |
| RabbitMQ | 3.13+ | 可选（默认关闭） |

### 1️⃣ 初始化数据库

```bash
mysql -uroot -p < backend/sql/schema.sql
mysql -uroot -p < backend/sql/seed.sql
```

演示账号（验证码固定 `123456`）：

| 手机号 | 姓名 | 角色 |
| --- | --- | --- |
| 13800000001 | 王管理 | 租户管理员 |
| 13800000002 | 赵财务 | 财务 |
| 13800000003 | 李经理 | 审批人 |
| 13800000004 | 张三 | 员工 |

### 2️⃣ 启动后端

```bash
cd backend
# 必填环境变量（其余有默认值，见 docs/deployment.md）
export TEA_DB_PASSWORD=<your-db-password>
export AI_DASHSCOPE_API_KEY=<your-dashscope-key>      # 可选：不填则 AI 能力降级
export Duffel_Test_Key=<your-duffel-test-token>       # 可选：不填则供应商走 Mock

mvn -q -DskipTests package
java -jar target/tea-agent-*.jar
```

后端启动后：

- API 文档：<http://localhost:8080/swagger-ui.html>
- 健康检查：<http://localhost:8080/actuator/health>

### 3️⃣ 启动前端（两种方式）

**方式 A：开发模式（默认纯 Mock，无需后端即可完整体验）**

```bash
cd frontend
pnpm install
pnpm dev          # → http://127.0.0.1:5173

pnpm dev:real     # 连真实后端（需后端已启动）
```

**方式 B：静态部署（内置便携版 Nginx，双击即用）**

```bash
cd frontend
pnpm build        # 构建静态包（自带 Mock，可脱离后端演示）

cd deploy
.\start-nginx.ps1        # Windows：构建 + 启动 nginx → http://127.0.0.1:8088
.\stop-nginx.ps1
```

> 也可直接双击 `frontend/deploy/启动前端.bat`。详见 [frontend/deploy/README.md](frontend/deploy/README.md)。

---

## ⚙️ 配置说明

所有敏感配置均通过**环境变量**注入，仓库内不含任何真实凭据。常用变量：

| 变量 | 说明 | 默认 |
| --- | --- | --- |
| `TEA_DB_HOST` / `TEA_DB_PORT` / `TEA_DB_NAME` | MySQL 连接 | `127.0.0.1` / `3306` / `tea_agent` |
| `TEA_DB_USER` / `TEA_DB_PASSWORD` | MySQL 账号 | `root` / 空 |
| `TEA_REDIS_ENABLED` / `TEA_REDIS_HOST` / `TEA_REDIS_PASSWORD` | Redis（不启用则走本地缓存） | `true` / `127.0.0.1` / 空 |
| `TEA_MQ_ENABLED` / `TEA_MQ_HOST` / `TEA_MQ_USER` / `TEA_MQ_PASSWORD` | RabbitMQ（默认关闭） | `false` / `127.0.0.1` / `guest` / `guest` |
| `AI_DASHSCOPE_API_KEY` | 大模型 Key（OpenAI 兼容协议） | `sk-placeholder`（不填即降级） |
| `AI_BASE_URL` / `AI_CHAT_MODEL` | 模型地址与名称 | `https://dashscope.aliyuncs.com` / `qwen-plus` |
| `Duffel_Test_Key` | 真实航班供应商沙箱 Token | 空（走 Mock 供应商） |
| `TEA_JWT_SECRET` | JWT 签名密钥（**生产必改**） | 占位值 |
| `TEA_DATA_MODE` | 外部数据三态 `live` / `record` / `replay` | `live` |
| `TEA_SMS_MOCK` / `TEA_PAY_MOCK` | 短信 / 支付 Mock 开关 | `true` |

完整清单见 [docs/deployment.md](docs/deployment.md)。

---

## ✅ 测试与验证

| 类型 | 范围 | 结果 |
| --- | --- | --- |
| 接口自动化 | 后端 56 个用例（登录、草稿、审批、报销、发票、比价、Agent、运维） | **56 / 56 通过** |
| 单元 / 组件测试 | 前端 23 项（Mock 全链路、状态标签、表单渲染、鉴权 store） | **23 / 23 通过** |
| 端到端自检 | CDP 驱动真实 Chrome，13 个页面 + 4 条交互链路 | **全部通过，控制台 0 错误** |
| 真实外部调用 | 供应商沙箱真实报价与出票 | 单次返回 98~101 条真实报价 |

```bash
# 后端接口用例
cd backend && powershell -File scripts/api-test-1.ps1

# 前端单测 / 构建
cd frontend && pnpm test && pnpm build
```

详细记录见 [docs/test-report.md](docs/test-report.md)，手工联调流程见 [docs/manual-test-guide.md](docs/manual-test-guide.md)。

---

## 📚 文档

| 文档 | 内容 |
| --- | --- |
| [docs/architecture.md](docs/architecture.md) | 分层架构、领域模型、核心链路与关键设计取舍 |
| [docs/api-contract.md](docs/api-contract.md) | 前后端接口契约（按业务域，含真实字段与枚举） |
| [docs/deployment.md](docs/deployment.md) | 环境变量、启动顺序、部署方式、常见问题 |
| [docs/test-report.md](docs/test-report.md) | 测试范围、覆盖率、修复记录与已知限制 |
| [docs/manual-test-guide.md](docs/manual-test-guide.md) | IDEA + 浏览器 + Postman 全流程手操指南 |
| [backend/README.md](backend/README.md) | 后端模块、接口清单、调试与排障 |
| [frontend/README.md](frontend/README.md) | 前端工程结构、Mock 架构、页面与组件 |

---

## 🗺️ Roadmap

- [ ] **事件 outbox**：保证"事件发布"与"业务事务"强一致（当前为已知缺口）
- [ ] **发票唯一索引空值治理**：`invoice_code` 空值改用文件哈希或空串唯一约束
- [ ] **供应商并行聚合**：由"逐家等待"升级为全量并发 + 超时聚合，压缩比价总耗时
- [ ] **OCR 降级条件修正**：扫描版 PDF 自动触发视觉模型识别
- [ ] **工具调用可视化**：把工具执行过程通过 SSE 事件暴露（当前仅前端 Mock 展示）
- [ ] **可观测性**：接入 Micrometer + Prometheus，补充 Agent 运行指标看板
- [ ] **容器化**：提供 `docker-compose.yml` 一键拉起 MySQL / Redis / 后端 / Nginx

---

## 🤝 参与贡献

欢迎提交 Issue 与 Pull Request，请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。
提交前请确保本地 `mvn -DskipTests package` 与 `pnpm build` 通过。

---

## 📄 License

本项目基于 [MIT License](LICENSE) 开源。第三方组件许可见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

> ⚠️ **免责声明**：项目中的短信、支付、部分供应商报价均为**模拟实现**，仅用于学习与演示，不可直接用于生产环境。真实供应商（Duffel）为**沙箱环境**，请勿用于真实交易。