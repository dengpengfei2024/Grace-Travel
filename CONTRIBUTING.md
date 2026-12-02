# 贡献指南

感谢你对 **Grace-Travel** 的关注！本文说明如何参与开发与提交改动。

## 一、开始之前

1. 先阅读 [README.md](README.md) 与 [docs/architecture.md](docs/architecture.md)，了解分层与核心设计。
2. 检查本机依赖：JDK 17+、Maven 3.8+、MySQL 8、Node.js 18+、pnpm 8+。
3. 数据库初始化：

   ```bash
   mysql -uroot -p < backend/sql/schema.sql
   mysql -uroot -p < backend/sql/seed.sql
   ```

## 二、本地开发

### 后端

```bash
cd backend
mvn -q -DskipTests package
java -jar target/tea-agent-*.jar
```

- 关键环境变量见 [docs/deployment.md](docs/deployment.md)，**不要**把本地密码写进 `application.yml`。
- 新增接口请遵循统一返回体 `{code,message,data,traceId}` 与业务错误码规范。

### 前端

```bash
cd frontend
pnpm install
pnpm dev        # 纯 Mock，无需后端
pnpm dev:real   # 连真实后端
```

- 业务接口放 `src/api/modules/`，Mock 实现放 `src/mock/`，两者需保持路径一致。
- 新增页面请同步 `src/router/index.js` 与 `src/mock/handlers/`。

## 三、提交规范

采用 [Conventional Commits](https://www.conventionalcommits.org/)：

```text
feat(backend): 新增供应商报价快照校验
fix(frontend): 修复报销单状态标签缺失
docs: 补充部署文档
refactor(policy): 抽取规则冲突检测方法
test: 增加草稿并发用例
```

## 四、提交前检查清单

- [ ] `cd backend && mvn -q -DskipTests package` 通过
- [ ] `cd frontend && pnpm build` 通过
- [ ] `cd frontend && pnpm test` 通过
- [ ] 没有提交任何**真实凭据**（数据库密码、模型 Key、供应商 Token）
- [ ] 没有提交 `target/`、`node_modules/`、`dist/`、`data/`、日志文件
- [ ] 新增的配置项写入 `application.yml` 时使用 `${ENV_VAR:默认值}` 形式

## 五、安全约定（重要）

本项目**不接受**包含以下内容的 PR：

- 真实数据库 / 中间件账号密码
- 大模型 API Key、供应商 Token
- 真实用户手机号、发票图片等个人数据
- 内网 IP、个人机器路径

如需在本机验证，请使用环境变量或 `.env.local`（已被 `.gitignore` 忽略）。

## 六、Issue 建议格式

```text
【类型】Bug / Feature / Docs / Question
【模块】backend-policy / frontend-draft / ...
【复现步骤】1. 2. 3.
【期望结果】
【实际结果】
【环境】OS / JDK / Node 版本
```