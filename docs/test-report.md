# 联调测试报告（2026-11-20）

> 环境：Windows 11 · 本机 MySQL 8.4.8 · VM Redis 8.10 / RabbitMQ 3.13.7 · Duffel test mode（真实 API）· DashScope（qwen-plus / qwen-vl-ocr）
> 结论：**56/56 用例通过**；过程中发现并修复 7 个联调问题（见第 5 节）。

---

## 1. 测试环境

| 组件 | 实际值 | 用途 |
|---|---|---|
| JDK | 编译 target 17；运行 JDK 21.0.8 | 运行 jar |
| MySQL | `127.0.0.1:3306` / `root/********` / 库 `tea_agent` | 20 张表，schema+seed 已导入 |
| Redis | `127.0.0.1:6379` / 密码 `********` | 幂等、限流、单飞、Duffel 报价缓存、搜索/报价缓存 |
| RabbitMQ | `127.0.0.1:5672`（vhost `/`，用户 guest） | MQ 模式验证（交换机/队列声明 + 消息投递） |
| Duffel | test mode（`duffel_test_...`，环境变量 `Duffel_Test_Key`） | 真实航班报价 + 测试订单（hold） |
| DashScope | `qwen-plus`（兼容模式）+ `qwen-vl-ocr` | 制度抽取/解释、草稿槽位抽取、发票 OCR |
| JVM 参数 | `-Djava.net.preferIPv4Stack=true` | **必须**：否则访问 Duffel 会因 IPv6 解析超时 |
| 供应商超时 | `TEA_SUPPLIER_TIMEOUT_MS=25000` | 沙箱报价接口首包约 6s |

启动命令（实测）：

```powershell
$env:TEA_DB_PASSWORD='********'
$env:TEA_REDIS_ENABLED='true'; $env:TEA_REDIS_HOST='127.0.0.1'; $env:TEA_REDIS_PASSWORD='********'
$env:TEA_DATA_MODE='live'; $env:TEA_DUFFEL_ENABLED='true'; $env:TEA_SUPPLIER_TIMEOUT_MS='25000'
$env:Duffel_Test_Key=[Environment]::GetEnvironmentVariable('Duffel_Test_Key','User')
$env:AI_DASHSCOPE_API_KEY=[Environment]::GetEnvironmentVariable('AI_DASHSCOPE_API_KEY','Machine')
java "-Djava.net.preferIPv4Stack=true" -jar target/tea-agent-1.1.0.jar --server.port=8080
```

---

## 2. 测试方法

| 脚本 | 用例数 | 覆盖 |
|---|---|---|
| `scripts/api-test-1.ps1` | 23 | 认证、城市字典、制度判定/解释、行程卡片/确认/提交、审批摘要/意见/动作、草稿双模 |
| `scripts/api-test-2.ps1` | 33 | 搜索/比价/二次校验、下单/支付/回调/出票、报销全链路、发票 OCR/查重、运维/对账/供应商自检、Agent 会话/SSE/恢复 |

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\api-test-1.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\api-test-2.ps1
```

脚本通过 `curl.exe + 临时文件` 发送 UTF-8 JSON（规避 PowerShell 5.1 中文/引号问题），每条用例打印 `PASS/FAIL + 关键字段`。

---

## 3. 结果汇总

| 分组 | 用例 | 结果 |
|---|---|---|
| A 认证（4 角色登录、JWT、401） | 5 | 5/5 |
| B 城市/机场字典（真实静态数据） | 2 | 2/2 |
| C 制度判定与解释（规则引擎 + RAG） | 3 | 3/3 |
| D 行程卡片 / 确认快照 / 提交审批 | 3 | 3/3 |
| E 审批摘要 / 意见可见性 / 统一动作 | 6 | 6/6 |
| F 双模草稿（表单+自然语言同源） | 3 | 3/3 |
| G 搜索 / 比价 / 报价二次校验 | 7 | 7/7 |
| H 下单 / 支付 / 回调 / 出票 | 7 | 7/7 |
| I 报销（归集/明细/提交/两级审批） | 7 | 7/7 |
| J 发票（OCR/查验/查重） | 3 | 3/3 |
| K 运维 / 对账 / 供应商自检 | 4 | 4/4 |
| L Agent 会话 / SSE / 断点恢复 | 5 | 5/5 |
| **合计** | **56** | **56/56** |

---

## 4. 关键证据（实测返回值）

| 场景 | 实际结果 |
|---|---|
| 合规预检（HOTEL 800，TIER_1） | `result=OVER_LIMIT, excess=200.00, citations=1` |
| 合规预检（HOTEL 580） | `result=PASS` |
| 制度解释（AI 可用） | `degraded=False, citations=4`（修复前为 True——AI 404） |
| 行程卡片 | `result=PASS, version=1, segments=2` |
| 提交审批 | `approvalId` 生成，`status=APPROVING` |
| 审批待办/摘要 | `count=1`，`total=2480.00` |
| 意见可见性 | 财务发 `FINANCE_ONLY`：员工列表 `0` 条、财务 `1` 条 |
| 统一动作 | `itemStatus=APPROVED, bizStatus=APPROVED` |
| 草稿抽取 | `dest=上海`，缺失 `trip.purpose,trip.origin`（AI 真实抽取） |
| 搜索（4 家并行） | `SUP_DUFFEL=OK, SUP_A=OK, SUP_B=OK, SUP_C=OK` |
| 比价 | `normalized=3`，Duffel `price=884.53 CNY`（原始 `100.82 GBP`，按实时汇率折算） |
| 二次校验 | `valid=True, priceChanged=False`（同 Idempotency-Key 回放） |
| 下单幂等 | 同 key 重复调用返回同一 `orderNo` |
| 支付→回调→出票 | 时间线 `CREATED>PAYING>PAID>TICKETED`，**Duffel 测试订单（hold）创建成功** |
| 报销 | 归集 `1880.00`，缺票 `1` 项，超标提交先 `30002`；补说明后 `APPROVING` |
| 两级审批 | 经理通过后进入财务节点，财务通过后 `bizStatus=APPROVED` |
| 发票 OCR | `verifyStatus=PENDING`、`ocrUsed=True`；查验 `VALID` |
| 发票查重 | 重复上传返回 `30009`（`invoiceId=9001`） |
| 对账 | `balanced=False, diffs=3`（缺票/金额不符，符合预期） |
| 供应商自检 | `/ops/providers` 显示 `duffelConfigured=true`；probe 返回 `offers=98, currency=GBP` |
| Agent 对话 | `runId` 生成、`status=SUCCEEDED`；SSE 收到 `token/done` 事件；`snapshotVersion=2` |
| RabbitMQ（另测） | 交换机 `tea.events`/`tea.events.dlx` + 队列 `tea.events.queue`/`tea.events.dlq` 自动声明；发布一条 `opinion.created` 后队列 `messages=1` |

---

## 5. 联调中发现并修复的问题

| # | 现象 | 根因 | 修复 |
|---|---|---|---|
| 1 | 凡响应含时间字段的接口 500：`Unsupported field: OffsetSeconds` | `LocalDateTime` 用 `XXX`（带时区）格式序列化，但 `LocalDateTime` 没有 offset | 自定义序列化器：补 `+08:00` 后再格式化（`common/Json.java`） |
| 2 | AI 调用 404，`policy_explain` 一直 `degraded=true` | `base-url` 已含 `/compatible-mode/v1`，Spring AI 又拼 `/v1/chat/completions` → 双重 `/v1` | `base-url` 只留 host，新增 `spring.ai.openai.chat.completions-path`；OCR 用完整 `vision-endpoint` |
| 3 | 发票重复上传 500 | 唯一索引冲突未捕获 | 上传前查重返回 `30009`，并兜底 `DuplicateKeyException` |
| 4 | Duffel 搜索 `TIMEOUT`（12s） | 沙箱报价首包 ~6s + Java 走 IPv6 解析额外耗时 | `-Djava.net.preferIPv4Stack=true`；请求加 `supplier_timeout=4000`；超时 25s；报价缓存 2min；只取前 10 条 offer |
| 5 | Duffel 下单 422 `given_name/family_name invalid format` | 测试环境只接受拉丁字符姓名 | 中文名回退 `San/Zhang`（`latin()` 判断） |
| 6 | Duffel 下单 422 `offer_no_longer_available` | 报价缓存命中旧 offer / 沙箱 offer 过期 | 捕获后**刷新报价并重试一次**（生产同款做法） |
| 7 | 测试脚本假 PASS / 中文乱码 | PowerShell 5.1 按 ANSI 读脚本；curl 参数被引号吞掉；失败时残留上次响应文件 | 脚本存 UTF-8 BOM；改用 `curl.exe` + `--data-binary @file`；每次调用前删除响应文件 |

---

## 6. 未覆盖 / 受限项

| 项 | 状态 | 说明 |
|---|---|---|
| 酒店真实报价 | 受限 | Duffel Stays 对该 test token 返回 403（未开通）；OSM(Overpass/Nominatim) 本机不可达 → 酒店继续 Mock（城市/等级真实） |
| Amadeus | 停用 | 官方暂停自助注册；代码保留、默认关闭 |
| 税局发票查验 | 未接入 | 需资质；当前文本层解析 + 本地查重 |
| MongoDB | 未使用 | 启动日志出现 Mongo `Connection refused` 属预期（快照走 MySQL JSON） |
| MCP 协议级 | 未断言 | 仅确认 MCP Server 启动、工具 Bean 注册；未做 MCP 客户端 `tools/list` 全流程 |
| 并发/压测 | 未做 | 单飞与幂等只做功能级验证（同 key 回放、重复下单不重复建单） |
| 前端 | 无 | 本项目仅后端 |

---

## 7. 一键复现

```powershell
# 1) 初始化库（幂等，会 DROP 重建）
mysql -uroot -p<密码> --default-character-set=utf8mb4 -e "source sql/schema.sql"
mysql -uroot -p<密码> --default-character-set=utf8mb4 -e "source sql/seed.sql"
# 2) 启动（见第 1 节命令）
# 3) 冒烟
curl http://127.0.0.1:8080/actuator/health
# 4) 跑用例
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\api-test-1.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\api-test-2.ps1
```