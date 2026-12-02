-- =====================================================================
-- 差旅报销 Agent（tea-agent）演示数据
-- 执行顺序：先 schema.sql，再本文件；可重复执行（INSERT IGNORE）
-- =====================================================================
USE tea_agent;
SET NAMES utf8mb4;

-- ------------------------- 部门 -------------------------
INSERT IGNORE INTO department (id, tenant_id, name, parent_id, budget_amount, budget_used, period, created_at, updated_at) VALUES
 (10, 1, '交付部', NULL, 50000.00, 32000.00, '2026', NOW(), NOW()),
 (20, 1, '市场部', NULL, 30000.00, 12000.00, '2026', NOW(), NOW());

-- ------------------------- 员工（验证码登录，mock 固定 123456） -------------------------
INSERT IGNORE INTO employee (id, tenant_id, name, phone, dept_id, level, role, status, email, created_at, updated_at) VALUES
 (1001, 1, '王管理', '13800000001', 10, 'M2', 'TENANT_ADMIN', 1, 'admin@tea.demo', NOW(), NOW()),
 (1002, 1, '赵财务', '13800000002', 10, 'P7', 'FINANCE',      1, 'finance@tea.demo', NOW(), NOW()),
 (1003, 1, '李经理', '13800000003', 10, 'M1', 'APPROVER',     1, 'manager@tea.demo', NOW(), NOW()),
 (1004, 1, '张三',   '13800000004', 10, 'P6', 'EMPLOYEE',     1, 'zhangsan@tea.demo', NOW(), NOW()),
 (1005, 1, '李四',   '13800000005', 20, 'P5', 'EMPLOYEE',     1, 'lisi@tea.demo', NOW(), NOW());

-- ------------------------- 制度（已发布 v1，8 条条款） -------------------------
INSERT IGNORE INTO policy_document (id, tenant_id, title, file_name, file_url, status, current_version, effective_from, scope, extracted_at, clause_count, created_at, updated_at) VALUES
 (3001, 1, '2026 年差旅费用管理办法', '差旅费用管理办法.md', './data/uploads/policy/demo.md', 'PUBLISHED', 1, '2026-01-01', 'ALL', NOW(), 8, NOW(), NOW());

INSERT IGNORE INTO policy_clause (id, tenant_id, doc_id, version_no, seq, `text`, rule_dsl, confidence, source_ref, enabled, needs_review, category, created_at, updated_at) VALUES
 (501, 1, 3001, 1, 1, '一线城市（北京、上海、广州、深圳）住宿标准不超过 600 元/晚，超标部分不予报销。',
  '{"code":"HOTEL_LIMIT","category":"HOTEL","when":{"cityLevel":["TIER_1"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":600,"currency":"CNY"},"action":"DENY_EXCESS","message":"一线城市住宿标准不超过 600 元/晚，超标部分不予报销"}',
  0.930, '{"page":1,"paragraph":1}', 1, 0, 'HOTEL', NOW(), NOW()),
 (502, 1, 3001, 1, 2, '二线城市住宿标准不超过 450 元/晚。',
  '{"code":"HOTEL_LIMIT_T2","category":"HOTEL","when":{"cityLevel":["TIER_2"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":450,"currency":"CNY"},"action":"DENY_EXCESS","message":"二线城市住宿标准不超过 450 元/晚"}',
  0.900, '{"page":1,"paragraph":2}', 1, 0, 'HOTEL', NOW(), NOW()),
 (503, 1, 3001, 1, 3, '其他城市住宿标准不超过 350 元/晚。',
  '{"code":"HOTEL_LIMIT_OTHER","category":"HOTEL","when":{"cityLevel":["OTHER"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":350,"currency":"CNY"},"action":"DENY_EXCESS","message":"其他城市住宿标准不超过 350 元/晚"}',
  0.900, '{"page":1,"paragraph":3}', 1, 0, 'HOTEL', NOW(), NOW()),
 (504, 1, 3001, 1, 4, '国内航班原则上乘坐经济舱，单程票价不超过 2000 元；超过部分需部门负责人特批。',
  '{"code":"FLIGHT_LIMIT","category":"AIRFARE","when":{"cityLevel":["*"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":2000,"currency":"CNY"},"action":"NEED_APPROVAL","message":"国内航班单程不超过 2000 元，超出需特批"}',
  0.880, '{"page":2,"paragraph":1}', 1, 0, 'AIRFARE', NOW(), NOW()),
 (505, 1, 3001, 1, 5, '出差期间餐补按 100 元/天标准执行。',
  '{"code":"MEAL_LIMIT","category":"MEAL","when":{"cityLevel":["*"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":100,"currency":"CNY"},"action":"DENY_EXCESS","message":"餐补标准 100 元/天"}',
  0.860, '{"page":2,"paragraph":2}', 1, 0, 'MEAL', NOW(), NOW()),
 (506, 1, 3001, 1, 6, '市内交通（打车、地铁）单次不超过 200 元。',
  '{"code":"TRANSPORT_LIMIT","category":"TRANSPORT","when":{"cityLevel":["*"],"tripType":["DOMESTIC"]},"limit":{"field":"amount","op":"<=","value":200,"currency":"CNY"},"action":"DENY_EXCESS","message":"市内交通单次不超过 200 元"}',
  0.840, '{"page":2,"paragraph":3}', 1, 0, 'TRANSPORT', NOW(), NOW()),
 (507, 1, 3001, 1, 7, '所有差旅费用须在出差结束后 30 日内报销，逾期需说明原因。',
  NULL, 0.950, '{"page":3,"paragraph":1}', 1, 0, NULL, NOW(), NOW()),
 (508, 1, 3001, 1, 8, '严禁虚开发票、重复报销，一经查实按公司制度处理。',
  NULL, 0.970, '{"page":3,"paragraph":2}', 1, 0, NULL, NOW(), NOW());

-- ------------------------- 差旅与模板 -------------------------
INSERT IGNORE INTO trip_request (id, tenant_id, employee_id, trip_no, purpose, trip_type, origin, destination, city_level, start_date, end_date, budget_amount, currency, status, segments_json, snapshot_json, confirmed_at, plan_card_version, over_limit_reason, total_amount, created_at, updated_at) VALUES
 (5001, 1, 1004, 'TR20261119001', '客户现场实施', 'DOMESTIC', '北京', '上海', 'TIER_1', '2026-11-24', '2026-11-26', 3000.00, 'CNY', 'DRAFT',
  '[{"type":"FLIGHT","from":"PEK","to":"SHA","startTime":"2026-11-24T08:30:00","price":"1280.00","quoteId":"q_demo01","supplier":"SUP_A"},{"type":"HOTEL","city":"上海","checkIn":"2026-11-24","checkOut":"2026-11-26","price":"600.00","quoteId":"q_demo02","supplier":"SUP_C"}]',
  NULL, NULL, 1, NULL, 2480.00, NOW(), NOW()),
 (5002, 1, 1004, 'TR20261101001', '行业展会', 'DOMESTIC', '北京', '杭州', 'TIER_2', '2026-11-05', '2026-11-07', 2000.00, 'CNY', 'APPROVED',
  '[{"type":"FLIGHT","from":"PEK","to":"HGH","startTime":"2026-11-05T09:00:00","price":"980.00","quoteId":"q_demo03","supplier":"SUP_B"}]',
  NULL, NULL, 1, NULL, 980.00, NOW(), NOW());

INSERT IGNORE INTO trip_template (id, tenant_id, owner_id, name, payload_json, visibility, usage_count, deleted, created_at, updated_at) VALUES
 (6001, 1, 1004, '上海客户现场（3 天）',
  '{"trip.purpose":"客户现场实施","trip.origin":"北京","trip.destination":"上海","trip.cityLevel":"TIER_1","trip.tripType":"DOMESTIC"}',
  'PRIVATE', 7, 0, NOW(), NOW());

-- ------------------------- 意见模板 -------------------------
INSERT IGNORE INTO opinion_template (id, tenant_id, scene, role_scope, category, title, content, variables_json, default_action, default_visibility, notify_policy, enabled, sort_order, usage_count, revision, created_at, updated_at) VALUES
 (7001, 1, 'TRIP', 'APPROVER', 'COMPLIANCE', '住宿超标驳回',
  '酒店 {{compliance.violations[0].actual}} 元/晚超出标准 {{compliance.violations[0].limit}} 元，超标 {{compliance.violations[0].excess}} 元，请改选或提交特批说明。',
  '[{"key":"actual","path":"compliance.violations[0].actual","required":true},{"key":"limit","path":"compliance.violations[0].limit","required":true},{"key":"excess","path":"compliance.violations[0].excess","required":true}]',
  'REJECT', 'PUBLIC', 'AUTHOR', 1, 1, 12, 1, NOW(), NOW()),
 (7002, 1, 'EXPENSE', 'FINANCE', 'INVOICE', '发票抬头不符',
  '发票抬头为个人，请更换为公司抬头后重新上传。',
  '[]', 'RETURN', 'PUBLIC', 'AUTHOR', 1, 2, 8, 1, NOW(), NOW()),
 (7003, 1, 'EXPENSE', 'FINANCE', 'MATERIAL', '补充行程单',
  '请补充 {{tripNo}} 的行程单与酒店入住凭证。',
  '[{"key":"tripNo","path":"approval.bizNo","required":true}]',
  'HOLD', 'PUBLIC', 'AUTHOR', 1, 3, 5, 1, NOW(), NOW());

-- ------------------------- 自动审批规则 -------------------------
INSERT IGNORE INTO approval_rule (id, tenant_id, name, priority, scope_json, condition_json, action, target_node, effective_from, effective_to, version, enabled, hit_count, created_at, updated_at) VALUES
 (8001, 1, '小额合规自动通过', 10, '{"levels":["P5","P6"],"tripTypes":["DOMESTIC"]}',
  '{"all":[{"field":"amount","op":"<=","value":"2000.00"},{"field":"policyResult","op":"=","value":"PASS"}]}',
  'AUTO_APPROVE', NULL, '2026-01-01 00:00:00', '2026-12-31 23:59:59', 3, 1, 0, NOW(), NOW()),
 (8002, 1, '严禁类别自动驳回', 5, '{}',
  '{"all":[{"field":"policyResult","op":"=","value":"FORBIDDEN"}]}',
  'AUTO_REJECT', NULL, NULL, NULL, 1, 1, 0, NOW(), NOW());

-- ------------------------- 发票 -------------------------
INSERT IGNORE INTO invoice (id, tenant_id, invoice_code, invoice_no, amount, tax_amount, total_amount, issue_date, invoice_type, file_url, verify_status, ocr_raw_json, duplicate_of, employee_id, created_at, updated_at) VALUES
 (9001, 1, '033001900111', '01234567', 1280.00, 72.45, 1352.45, '2026-11-15', 'VAT_NORMAL', './data/uploads/invoice/demo.png', 'VALID', NULL, NULL, 1004, NOW(), NOW());

-- ------------------------- 完成提示 -------------------------
SELECT 'seed done' AS result,
       (SELECT COUNT(*) FROM employee) AS employees,
       (SELECT COUNT(*) FROM policy_clause) AS clauses,
       (SELECT COUNT(*) FROM trip_request) AS trips;