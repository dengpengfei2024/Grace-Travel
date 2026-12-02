# 第三方组件与许可声明

本项目采用 **MIT License**（见 [LICENSE](LICENSE)）。以下为运行或构建所依赖的第三方组件及其许可说明，仅用于合规披露。

## 1. 后端依赖（主要）

| 组件 | 许可 | 用途 |
| --- | --- | --- |
| Spring Boot / Spring Framework | Apache License 2.0 | Web、依赖注入、事务 |
| Spring AI | Apache License 2.0 | 模型调用、工具编排、MCP Server |
| MyBatis-Plus | Apache License 2.0 | 数据访问 |
| MySQL Connector/J | GPL v2 + FOSS Exception | MySQL 驱动 |
| JJWT | Apache License 2.0 | JWT 签发与校验 |
| Apache PDFBox | Apache License 2.0 | PDF 文本抽取 |
| Apache POI | Apache License 2.0 | Office 文档解析 |
| OpenPDF | LGPL 2.1 / MPL 2.0 双许可 | 报销单 PDF 导出 |
| HikariCP | Apache License 2.0 | 数据库连接池 |
| Lombok | MIT | 编译期代码生成 |
| springdoc-openapi | Apache License 2.0 | OpenAPI 文档 |

## 2. 前端依赖（主要）

| 组件 | 许可 | 用途 |
| --- | --- | --- |
| Vue 3 | MIT | 前端框架 |
| Vite | MIT | 构建工具 |
| Arco Design Vue | MIT | UI 组件库 |
| Pinia | MIT | 状态管理 |
| Axios | MIT | HTTP 客户端 |
| Day.js | MIT | 日期处理 |
| Vitest / @vue/test-utils | MIT | 单元测试 |

## 3. 内置二进制与字体

| 资源 | 许可 | 说明 |
| --- | --- | --- |
| **Nginx for Windows**（`frontend/deploy/nginx/nginx.exe`） | BSD-2-Clause | 便携版静态托管，版本见 `nginx -v`；源码与许可见 <https://nginx.org/> |
| **Noto Sans SC**（`backend/src/main/resources/fonts/*.ttf`） | SIL Open Font License 1.1 | 报销单 PDF 中文字体嵌入；许可见 <https://fonts.google.com/noto> |

## 4. 外部服务（非代码依赖）

| 服务 | 说明 |
| --- | --- |
| Duffel API | 真实航班报价与测试出票，仅使用**沙箱环境**，不涉及真实资金 |
| 阿里云百炼 / DashScope | 大模型与多模态 OCR（OpenAI 兼容协议），需自备 API Key |
| ExchangeRate API | 汇率数据（可关闭） |

## 5. 数据声明

- 仓库内 `backend/sql/seed.sql` 中的员工、手机号、发票、报价等数据**全部为虚构演示数据**。
- 仓库不包含任何真实用户数据、真实发票图片或个人身份信息。

---

如你是某个组件的权利人并认为本项目使用方式不当，请提交 Issue，我们会及时处理。