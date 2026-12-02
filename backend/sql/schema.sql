-- =====================================================================
-- 差旅报销 Agent（tea-agent）数据库结构
-- MySQL 8.0+ / utf8mb4；金额 DECIMAL(18,2)；JSON 字段用 TEXT 存（服务层 Jackson 转换）
-- =====================================================================

CREATE DATABASE IF NOT EXISTS tea_agent DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE tea_agent;

SET NAMES utf8mb4;

DROP TABLE IF EXISTS agent_run;
DROP TABLE IF EXISTS agent_message;
DROP TABLE IF EXISTS agent_session;
DROP TABLE IF EXISTS invoice;
DROP TABLE IF EXISTS supplement_request;
DROP TABLE IF EXISTS expense_item;
DROP TABLE IF EXISTS expense_report;
DROP TABLE IF EXISTS booking_order;
DROP TABLE IF EXISTS approval_delegation;
DROP TABLE IF EXISTS approval_rule;
DROP TABLE IF EXISTS opinion_template;
DROP TABLE IF EXISTS approval_opinion;
DROP TABLE IF EXISTS approval_item;
DROP TABLE IF EXISTS draft;
DROP TABLE IF EXISTS trip_template;
DROP TABLE IF EXISTS trip_request;
DROP TABLE IF EXISTS policy_clause;
DROP TABLE IF EXISTS policy_document;
DROP TABLE IF EXISTS department;
DROP TABLE IF EXISTS employee;

-- ------------------------- 组织 -------------------------
CREATE TABLE employee (
  id          BIGINT       NOT NULL COMMENT '员工ID',
  tenant_id   BIGINT       NOT NULL DEFAULT 1,
  name        VARCHAR(64)  NOT NULL,
  phone       VARCHAR(20)  NOT NULL,
  dept_id     BIGINT       NULL,
  level       VARCHAR(16)  NULL COMMENT 'P5/P6/M1...',
  role        VARCHAR(24)  NOT NULL DEFAULT 'EMPLOYEE',
  status      TINYINT      NOT NULL DEFAULT 1,
  email       VARCHAR(128) NULL,
  created_at  DATETIME     NULL,
  updated_at  DATETIME     NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_employee_phone (phone),
  KEY idx_employee_dept (dept_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工';

CREATE TABLE department (
  id            BIGINT        NOT NULL,
  tenant_id     BIGINT        NOT NULL DEFAULT 1,
  name          VARCHAR(64)   NOT NULL,
  parent_id     BIGINT        NULL,
  budget_amount DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  budget_used   DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  period        VARCHAR(16)   NULL,
  created_at    DATETIME      NULL,
  updated_at    DATETIME      NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部门与预算';

-- ------------------------- 制度 -------------------------
CREATE TABLE policy_document (
  id              BIGINT       NOT NULL,
  tenant_id       BIGINT       NOT NULL DEFAULT 1,
  title           VARCHAR(128) NOT NULL,
  file_name       VARCHAR(255) NULL,
  file_url        VARCHAR(512) NULL,
  status          VARCHAR(24)  NOT NULL DEFAULT 'EXTRACTING' COMMENT 'EXTRACTING/READY/PUBLISHED/FAILED',
  current_version INT          NOT NULL DEFAULT 0,
  effective_from  DATE         NULL,
  scope           VARCHAR(64)  NULL,
  extracted_at    DATETIME     NULL,
  clause_count    INT          NOT NULL DEFAULT 0,
  created_at      DATETIME     NULL,
  updated_at      DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_policy_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='制度文件';

CREATE TABLE policy_clause (
  id          BIGINT        NOT NULL,
  tenant_id   BIGINT        NOT NULL DEFAULT 1,
  doc_id      BIGINT        NOT NULL,
  version_no  INT           NOT NULL DEFAULT 1,
  seq         INT           NOT NULL DEFAULT 0,
  `text`      TEXT          NOT NULL,
  rule_dsl    TEXT          NULL COMMENT '规则 DSL(JSON)，null=说明性条款',
  confidence  DECIMAL(4,3)  NOT NULL DEFAULT 0.600,
  source_ref  VARCHAR(256)  NULL COMMENT '{page,paragraph}',
  enabled     TINYINT(1)    NOT NULL DEFAULT 1,
  needs_review TINYINT(1)   NOT NULL DEFAULT 0,
  category    VARCHAR(24)   NULL,
  created_at  DATETIME      NULL,
  updated_at  DATETIME      NULL,
  PRIMARY KEY (id),
  KEY idx_clause_doc_ver (doc_id, version_no),
  KEY idx_clause_category (category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='制度条款与规则DSL';

-- ------------------------- 差旅 -------------------------
CREATE TABLE trip_request (
  id               BIGINT        NOT NULL,
  tenant_id        BIGINT        NOT NULL DEFAULT 1,
  employee_id      BIGINT        NOT NULL,
  trip_no          VARCHAR(32)   NOT NULL,
  purpose          VARCHAR(255)  NULL,
  trip_type        VARCHAR(24)   NOT NULL DEFAULT 'DOMESTIC',
  origin           VARCHAR(64)   NULL,
  destination      VARCHAR(64)   NULL,
  city_level       VARCHAR(16)   NULL COMMENT 'TIER_1/TIER_2/OTHER',
  start_date       DATE          NULL,
  end_date         DATE          NULL,
  budget_amount    DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  currency         VARCHAR(8)    NOT NULL DEFAULT 'CNY',
  status           VARCHAR(24)   NOT NULL DEFAULT 'DRAFT',
  segments_json    TEXT          NULL,
  snapshot_json    TEXT          NULL,
  confirmed_at     DATETIME      NULL,
  plan_card_version INT          NOT NULL DEFAULT 1,
  over_limit_reason VARCHAR(512) NULL,
  total_amount     DECIMAL(18,2) NULL,
  created_at       DATETIME      NULL,
  updated_at       DATETIME      NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_trip_no (trip_no),
  KEY idx_trip_emp (employee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='差旅申请';

CREATE TABLE trip_template (
  id           BIGINT       NOT NULL,
  tenant_id    BIGINT       NOT NULL DEFAULT 1,
  owner_id     BIGINT       NOT NULL,
  name         VARCHAR(64)  NOT NULL,
  payload_json TEXT         NULL,
  visibility   VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE',
  usage_count  INT          NOT NULL DEFAULT 0,
  deleted      TINYINT      NOT NULL DEFAULT 0,
  created_at   DATETIME     NULL,
  updated_at   DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_tpl_owner (owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='常用行程模板';

CREATE TABLE draft (
  id          BIGINT       NOT NULL,
  tenant_id   BIGINT       NOT NULL DEFAULT 1,
  employee_id BIGINT       NOT NULL,
  scene       VARCHAR(24)  NOT NULL,
  mode        VARCHAR(8)   NOT NULL DEFAULT 'FORM',
  slots_json  TEXT         NULL,
  version     INT          NOT NULL DEFAULT 0,
  status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  expires_at  DATETIME     NULL,
  biz_type    VARCHAR(16)  NULL,
  biz_id      BIGINT       NULL,
  created_at  DATETIME     NULL,
  updated_at  DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_draft_emp (employee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='双模同源草稿';

-- ------------------------- 审批与意见 -------------------------
CREATE TABLE approval_item (
  id            BIGINT      NOT NULL,
  tenant_id     BIGINT      NOT NULL DEFAULT 1,
  biz_type      VARCHAR(16) NOT NULL,
  biz_id        BIGINT      NOT NULL,
  biz_no        VARCHAR(32) NULL,
  node          VARCHAR(24) NOT NULL,
  assignee_id   BIGINT      NULL,
  status        VARCHAR(24) NOT NULL DEFAULT 'PENDING',
  sla_due_at    DATETIME    NULL,
  urged_at      DATETIME    NULL,
  delegation_id BIGINT      NULL,
  on_behalf_of  BIGINT      NULL,
  auto_decided  TINYINT(1)  NOT NULL DEFAULT 0,
  rule_id       BIGINT      NULL,
  rule_version  INT         NULL,
  decided_at    DATETIME    NULL,
  version       INT         NOT NULL DEFAULT 0,
  summary_json  TEXT        NULL,
  created_at    DATETIME    NULL,
  updated_at    DATETIME    NULL,
  PRIMARY KEY (id),
  KEY idx_item_biz (biz_type, biz_id),
  KEY idx_item_assignee (assignee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批节点';

CREATE TABLE approval_opinion (
  id              BIGINT       NOT NULL,
  tenant_id       BIGINT       NOT NULL DEFAULT 1,
  biz_type        VARCHAR(16)  NOT NULL,
  biz_id          BIGINT       NOT NULL,
  node            VARCHAR(24)  NULL,
  author_id       BIGINT       NOT NULL,
  author_name     VARCHAR(64)  NULL,
  author_role     VARCHAR(24)  NULL,
  action          VARCHAR(24)  NULL,
  content         VARCHAR(1024) NULL,
  visibility      VARCHAR(24)  NOT NULL DEFAULT 'PUBLIC',
  parent_id       BIGINT       NULL,
  root_id         BIGINT       NULL,
  depth           INT          NOT NULL DEFAULT 0,
  attachments_json TEXT        NULL,
  mentions_json   TEXT         NULL,
  template_id     BIGINT       NULL,
  deleted_at      DATETIME     NULL,
  revision        INT          NOT NULL DEFAULT 1,
  created_at      DATETIME     NULL,
  updated_at      DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_op_biz (biz_type, biz_id),
  KEY idx_op_root (root_id),
  KEY idx_op_author (author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批意见（含回复链/可见性）';

CREATE TABLE opinion_template (
  id                 BIGINT       NOT NULL,
  tenant_id          BIGINT       NOT NULL DEFAULT 1,
  scene              VARCHAR(16)  NOT NULL,
  role_scope         VARCHAR(16)  NULL,
  category           VARCHAR(24)  NULL,
  title              VARCHAR(64)  NOT NULL,
  content            VARCHAR(1024) NOT NULL,
  variables_json     TEXT         NULL,
  default_action     VARCHAR(24)  NULL,
  default_visibility VARCHAR(24)  NULL,
  notify_policy      VARCHAR(16)  NULL,
  enabled            TINYINT(1)   NOT NULL DEFAULT 1,
  sort_order         INT          NOT NULL DEFAULT 0,
  usage_count        INT          NOT NULL DEFAULT 0,
  revision           INT          NOT NULL DEFAULT 1,
  created_at         DATETIME     NULL,
  updated_at         DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_tpl_scene (scene, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见模板';

CREATE TABLE approval_rule (
  id             BIGINT       NOT NULL,
  tenant_id      BIGINT       NOT NULL DEFAULT 1,
  name           VARCHAR(64)  NOT NULL,
  priority       INT          NOT NULL DEFAULT 100,
  scope_json     TEXT         NULL,
  condition_json TEXT         NOT NULL,
  action         VARCHAR(24)  NOT NULL,
  target_node    VARCHAR(24)  NULL,
  effective_from DATETIME     NULL,
  effective_to   DATETIME     NULL,
  version        INT          NOT NULL DEFAULT 1,
  enabled        TINYINT(1)   NOT NULL DEFAULT 1,
  hit_count      INT          NOT NULL DEFAULT 0,
  created_at     DATETIME     NULL,
  updated_at     DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_rule_priority (priority, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动审批规则';

CREATE TABLE approval_delegation (
  id                BIGINT      NOT NULL,
  tenant_id         BIGINT      NOT NULL DEFAULT 1,
  principal_id      BIGINT      NOT NULL,
  delegate_id       BIGINT      NOT NULL,
  scope_json        TEXT        NULL,
  start_at          DATETIME    NULL,
  end_at            DATETIME    NULL,
  status            VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  opinion_visibility TINYINT(1) NOT NULL DEFAULT 0,
  remark            VARCHAR(255) NULL,
  created_at        DATETIME    NULL,
  updated_at        DATETIME    NULL,
  PRIMARY KEY (id),
  KEY idx_del_principal (principal_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='代理审批';

-- ------------------------- 预订 -------------------------
CREATE TABLE booking_order (
  id              BIGINT        NOT NULL,
  tenant_id       BIGINT        NOT NULL DEFAULT 1,
  order_no        VARCHAR(32)   NOT NULL,
  trip_id         BIGINT        NOT NULL,
  quote_id        VARCHAR(64)   NULL,
  employee_id     BIGINT        NOT NULL,
  amount          DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  currency        VARCHAR(8)    NOT NULL DEFAULT 'CNY',
  status          VARCHAR(24)   NOT NULL DEFAULT 'CREATED',
  idempotency_key VARCHAR(64)   NULL,
  items_json      TEXT          NULL,
  timeline_json   TEXT          NULL,
  expires_at      DATETIME      NULL,
  paid_at         DATETIME      NULL,
  pay_trade_no    VARCHAR(64)   NULL,
  created_at      DATETIME      NULL,
  updated_at      DATETIME      NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_order_trip (trip_id),
  KEY idx_order_status (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='预订订单';

-- ------------------------- 报销与发票 -------------------------
CREATE TABLE expense_report (
  id               BIGINT        NOT NULL,
  tenant_id        BIGINT        NOT NULL DEFAULT 1,
  report_no        VARCHAR(32)   NOT NULL,
  employee_id      BIGINT        NOT NULL,
  trip_id          BIGINT        NULL,
  total_amount     DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  currency         VARCHAR(8)    NOT NULL DEFAULT 'CNY',
  status           VARCHAR(24)   NOT NULL DEFAULT 'DRAFT',
  submitted_at     DATETIME      NULL,
  approved_at      DATETIME      NULL,
  over_limit_reason VARCHAR(512) NULL,
  created_at       DATETIME      NULL,
  updated_at       DATETIME      NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_report_trip (trip_id),
  UNIQUE KEY uk_report_no (report_no),
  KEY idx_report_emp (employee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='报销单';

CREATE TABLE expense_item (
  id             BIGINT        NOT NULL,
  tenant_id      BIGINT        NOT NULL DEFAULT 1,
  report_id      BIGINT        NOT NULL,
  category       VARCHAR(24)   NOT NULL,
  amount         DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  currency       VARCHAR(8)    NOT NULL DEFAULT 'CNY',
  expense_date   DATE          NULL,
  invoice_id     BIGINT        NULL,
  source         VARCHAR(16)   NOT NULL DEFAULT 'MANUAL',
  issue_type     VARCHAR(32)   NULL,
  issue_severity VARCHAR(16)   NULL,
  issue_remark   VARCHAR(512)  NULL,
  issue_status   VARCHAR(16)   NULL,
  remark         VARCHAR(512)  NULL,
  created_at     DATETIME      NULL,
  updated_at     DATETIME      NULL,
  PRIMARY KEY (id),
  KEY idx_item_report (report_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='费用项（含发票问题）';

CREATE TABLE supplement_request (
  id            BIGINT      NOT NULL,
  tenant_id     BIGINT      NOT NULL DEFAULT 1,
  report_id     BIGINT      NOT NULL,
  items_json    TEXT        NULL,
  due_at        DATETIME    NULL,
  status        VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
  created_by    BIGINT      NULL,
  remark        VARCHAR(512) NULL,
  submitted_at  DATETIME    NULL,
  extend_count  INT         NOT NULL DEFAULT 0,
  created_at    DATETIME    NULL,
  updated_at    DATETIME    NULL,
  PRIMARY KEY (id),
  KEY idx_supp_report (report_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='财务补充要求';

CREATE TABLE invoice (
  id            BIGINT        NOT NULL,
  tenant_id     BIGINT        NOT NULL DEFAULT 1,
  invoice_code  VARCHAR(32)   NULL,
  invoice_no    VARCHAR(32)   NULL,
  amount        DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  tax_amount    DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  total_amount  DECIMAL(18,2) NOT NULL DEFAULT 0.00,
  issue_date    DATE          NULL,
  invoice_type  VARCHAR(24)   NULL,
  file_url      VARCHAR(512)  NULL,
  verify_status VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
  ocr_raw_json  TEXT          NULL,
  duplicate_of  BIGINT        NULL,
  employee_id   BIGINT        NULL,
  created_at    DATETIME      NULL,
  updated_at    DATETIME      NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_invoice_code_no (invoice_code, invoice_no),
  KEY idx_invoice_emp (employee_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='发票';

-- ------------------------- Agent 会话 -------------------------
CREATE TABLE agent_session (
  id               BIGINT       NOT NULL,
  tenant_id        BIGINT       NOT NULL DEFAULT 1,
  user_id          BIGINT       NOT NULL,
  scene            VARCHAR(24)  NOT NULL DEFAULT 'TRIP_PLAN',
  trip_id          BIGINT       NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  snapshot_version INT          NOT NULL DEFAULT 1,
  slots_json       TEXT         NULL,
  context_json     TEXT         NULL,
  last_active_at   DATETIME     NULL,
  expires_at       DATETIME     NULL,
  created_at       DATETIME     NULL,
  updated_at       DATETIME     NULL,
  PRIMARY KEY (id),
  KEY idx_session_user (user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 会话';

CREATE TABLE agent_message (
  id              BIGINT      NOT NULL,
  tenant_id       BIGINT      NOT NULL DEFAULT 1,
  session_id      BIGINT      NOT NULL,
  role            VARCHAR(16) NOT NULL,
  content         TEXT        NULL,
  tool_calls_json TEXT        NULL,
  run_id          VARCHAR(32) NULL,
  created_at      DATETIME    NULL,
  updated_at      DATETIME    NULL,
  PRIMARY KEY (id),
  KEY idx_msg_session (session_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 消息';

CREATE TABLE agent_run (
  id              BIGINT      NOT NULL,
  tenant_id       BIGINT      NOT NULL DEFAULT 1,
  session_id      BIGINT      NOT NULL,
  round_no        BIGINT      NOT NULL DEFAULT 1,
  status          VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  lease_owner     VARCHAR(64) NULL,
  lease_expire_at DATETIME    NULL,
  result_json     TEXT        NULL,
  tokens_in       INT         NULL,
  tokens_out      INT         NULL,
  tool_call_count INT         NULL,
  started_at      DATETIME    NULL,
  finished_at     DATETIME    NULL,
  error_msg       VARCHAR(1024) NULL,
  created_at      DATETIME    NULL,
  updated_at      DATETIME    NULL,
  PRIMARY KEY (id),
  KEY idx_run_session (session_id, round_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 运行（单飞）';