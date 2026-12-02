/* =====================================================================
 * 审批域种子数据（Mock）
 * 字段依据：docs/API-CONTRACT-FRONTEND.md 3.4 审批 / 3.5 意见 + utils/status.js 枚举
 * 造数原则：
 *   1) 待办 10 条（TRIP/EXPENSE 混合，含 1 条挂起）+ 今日已处理 4 条，用于状态筛选与统计卡演示；
 *   2) 时间点全部相对"当前时刻"生成，等待时长 / SLA 超时不会随演示日期推移而失效；
 *   3) 金额用字符串（与后端 BigDecimal 序列化一致），单号沿用 TR2026xxxx / EX2026xxxx 规范；
 *   4) 列表项在契约字段（approvalId/bizId/bizNo/node/status/slaDueAt...）之上补充
 *      title/applicantName/amount/waitingHours/overdue/riskTags 等展示字段，
 *      让前端一次请求即可渲染待办表格（真实后端由 summary 接口补齐，见交付说明）。
 * ===================================================================== */

/** 生成"本地时区 ISO 时间"，如 2026-11-20T15:00:00+08:00；offsetMinutes 为负表示过去 */
export function isoTime(offsetMinutes = 0) {
  const d = new Date(Date.now() + offsetMinutes * 60 * 1000)
  const p = (n) => String(n).padStart(2, '0')
  const tz = -d.getTimezoneOffset()
  const sign = tz >= 0 ? '+' : '-'
  const abs = Math.abs(tz)
  return (
    `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}` +
    `T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}` +
    `${sign}${p(Math.floor(abs / 60))}:${p(abs % 60)}`
  )
}

/** 取 ISO 时间的本地日期 YYYY-MM-DD（"今日已处理"统计用） */
export function localDate(iso) {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

/** 当前账期，如 2026-11 */
function currentPeriod() {
  return isoTime().slice(0, 7)
}

/* ---------------------------------------------------------------------
 * 1. 员工通讯录（/admin/employees 用的 mock 数据；同时供 @提及 / 转交对象选择）
 * ------------------------------------------------------------------- */
const EMPLOYEES = [
  { employeeId: 1001, name: '王管理', phone: '13800000001', deptId: 10, deptName: '综合管理部', level: 'M2', role: 'TENANT_ADMIN', status: 1 },
  { employeeId: 1002, name: '赵财务', phone: '13800000002', deptId: 20, deptName: '财务部', level: 'P7', role: 'FINANCE', status: 1 },
  { employeeId: 1003, name: '李经理', phone: '13800000003', deptId: 30, deptName: '研发一部', level: 'M1', role: 'APPROVER', status: 1 },
  { employeeId: 1004, name: '张三', phone: '13800000004', deptId: 30, deptName: '研发一部', level: 'P6', role: 'EMPLOYEE', status: 1 },
  { employeeId: 1005, name: '李四', phone: '13800000005', deptId: 40, deptName: '市场部', level: 'P5', role: 'EMPLOYEE', status: 0 },
  { employeeId: 1006, name: '孙悦', phone: '13800000006', deptId: 40, deptName: '市场部', level: 'P6', role: 'EMPLOYEE', status: 1 },
]

/** 部门预算（quota 额度 / used 已用），与后端 seeds 的部门预算量级保持一致 */
const DEPT_BUDGETS = {
  10: { deptId: 10, deptName: '综合管理部', quota: '50000.00', used: '32000.00' },
  20: { deptId: 20, deptName: '财务部', quota: '30000.00', used: '12000.00' },
  30: { deptId: 30, deptName: '研发一部', quota: '50000.00', used: '32600.00' },
  40: { deptId: 40, deptName: '市场部', quota: '30000.00', used: '27600.00' },
}

function buildBudget(deptId) {
  const base = DEPT_BUDGETS[deptId] || DEPT_BUDGETS[30]
  const quota = Number(base.quota)
  const used = Number(base.used)
  return {
    deptId: base.deptId,
    deptName: base.deptName,
    period: currentPeriod(),
    quota: base.quota,
    used: base.used,
    remaining: (quota - used).toFixed(2),
    usageRatio: Math.round((used / quota) * 100) / 100,
    currency: 'CNY',
  }
}

/* ---------------------------------------------------------------------
 * 2. 审批摘要明细（制度校验 / 预算 / 历史 / 风险 / 建议）
 *    键为 approvalId；未配置的单据由 buildSummary 用默认值兜底
 * ------------------------------------------------------------------- */
const SUMMARY_DETAILS = {
  9101: {
    compliance: {
      result: 'PASS',
      totalAmount: '2480.00',
      allowedAmount: '2480.00',
      violations: [],
      citations: [
        { docId: 3001, clauseId: 502, title: '住宿费标准', quote: '一线城市 600 元/晚，二线城市 450 元/晚' },
        { docId: 3001, clauseId: 505, title: '交通费标准', quote: '高铁二等座 / 经济舱，超标需特批' },
      ],
      ruleVersion: 1,
    },
    breakdown: [{ category: 'TRIP_BUDGET', amount: '2480.00' }],
    history: {
      sameEmployeeLast90d: 3,
      rejectedLast90d: 0,
      avgAmount: '2180.00',
      items: [
        { date: '2026-09-12', bizNo: 'TR20260912007', amount: '1980.00', conclusion: '通过' },
        { date: '2026-08-03', bizNo: 'EX20260803011', amount: '2360.00', conclusion: '通过' },
        { date: '2026-07-21', bizNo: 'TR20260721003', amount: '2200.00', conclusion: '通过' },
      ],
    },
    risks: [
      { level: 'INFO', code: 'BUDGET', message: '研发一部本月预算已使用 65%，本单占总预算约 4.96%，风险可控。' },
    ],
    suggestions: [
      { templateId: 7002, title: '标准内通过', action: 'APPROVE', visibility: 'PUBLIC', content: '行程与差标核对无误，同意。', score: 0.78, reason: '历史同类 3 单全部通过' },
    ],
  },
  9102: {
    compliance: {
      result: 'OVER_LIMIT',
      totalAmount: '3860.00',
      allowedAmount: '3260.00',
      violations: [
        { category: 'HOTEL', label: '住宿费', actual: '600.00', standard: '450.00', diff: '150.00', severity: 'WARN', message: '二线城市住宿标准 450 元/晚，超标 150 元/晚' },
      ],
      citations: [{ docId: 3001, clauseId: 502, title: '住宿费标准', quote: '一线城市 600 元/晚，二线城市 450 元/晚' }],
      ruleVersion: 1,
    },
    breakdown: [
      { category: 'AIRFARE', amount: '2480.00' },
      { category: 'HOTEL', amount: '600.00' },
      { category: 'MEAL', amount: '380.00' },
      { category: 'TRANSPORT', amount: '400.00' },
    ],
    history: {
      sameEmployeeLast90d: 2,
      rejectedLast90d: 1,
      avgAmount: '2760.00',
      items: [
        { date: '2026-10-08', bizNo: 'EX20261008021', amount: '3120.00', conclusion: '通过' },
        { date: '2026-08-19', bizNo: 'EX20260819007', amount: '2400.00', conclusion: '退回' },
      ],
    },
    risks: [
      { level: 'HIGH', code: 'MISSING_INVOICE', message: '住宿费类目缺少发票（600.00），财务节点会被阻断，建议先补票。' },
      { level: 'MEDIUM', code: 'OVER_LIMIT', message: '住宿超标 150 元/晚，需补充特批说明。' },
    ],
    suggestions: [
      { templateId: 7003, title: '缺票退回补正', action: 'RETURN', visibility: 'PUBLIC', content: '当前报销单缺少住宿发票，请补票后重新提交。', score: 0.92, reason: '命中缺票规则' },
      { templateId: 7001, title: '住宿超标驳回', action: 'REJECT', visibility: 'APPROVER_ONLY', content: '住宿 600.00 元/晚超出标准 450.00 元/晚，请改选或提交特批说明。', score: 0.86, reason: '命中超标规则' },
    ],
  },
  9103: {
    compliance: {
      result: 'OVER_LIMIT',
      totalAmount: '12680.00',
      allowedAmount: '10800.00',
      violations: [
        { category: 'AIRFARE', label: '机票', actual: '5680.00', standard: '2000.00', diff: '3680.00', severity: 'NEED_APPROVAL', message: '国际航线机票超 2000 元，需总监特批' },
        { category: 'MEAL', label: '餐费', actual: '1200.00', standard: '700.00', diff: '500.00', severity: 'WARN', message: '餐费超标 500.00，请补充说明' },
      ],
      citations: [{ docId: 3001, clauseId: 506, title: '国际差旅标准', quote: '国际机票需总监审批，餐费按天限额' }],
      ruleVersion: 2,
    },
    breakdown: [
      { category: 'AIRFARE', amount: '5680.00' },
      { category: 'HOTEL', amount: '4800.00' },
      { category: 'MEAL', amount: '1200.00' },
      { category: 'TRANSPORT', amount: '1000.00' },
    ],
    history: {
      sameEmployeeLast90d: 1,
      rejectedLast90d: 0,
      avgAmount: '8600.00',
      items: [{ date: '2026-10-22', bizNo: 'EX20261022015', amount: '8600.00', conclusion: '通过' }],
    },
    risks: [
      { level: 'HIGH', code: 'MISSING_INVOICE', message: '餐费类目缺少发票（1200.00），需补齐后再打款。' },
      { level: 'HIGH', code: 'OVER_LIMIT', message: '机票超标 3680.00，需总监加签。' },
    ],
    suggestions: [
      { templateId: 7004, title: '缺票退回补正', action: 'RETURN', visibility: 'PUBLIC', content: '餐费类目缺少发票，请补齐后重新提交。', score: 0.9, reason: '命中缺票规则' },
    ],
  },
  9104: {
    compliance: {
      result: 'NEED_APPROVAL',
      totalAmount: '6120.00',
      allowedAmount: '4060.00',
      violations: [
        { category: 'AIRFARE', label: '机票', actual: '3280.00', standard: '2000.00', diff: '1280.00', severity: 'NEED_APPROVAL', message: '机票超 2000 元需特批' },
      ],
      citations: [{ docId: 3001, clauseId: 505, title: '交通费标准', quote: '经济舱单程不超过 2000 元，超标需特批' }],
      ruleVersion: 1,
    },
    breakdown: [{ category: 'TRIP_BUDGET', amount: '6120.00' }],
    history: {
      sameEmployeeLast90d: 3,
      rejectedLast90d: 0,
      avgAmount: '2180.00',
      items: [
        { date: '2026-09-12', bizNo: 'TR20260912007', amount: '1980.00', conclusion: '通过' },
        { date: '2026-08-03', bizNo: 'EX20260803011', amount: '2360.00', conclusion: '通过' },
      ],
    },
    risks: [
      { level: 'MEDIUM', code: 'NEED_APPROVAL', message: '机票超标需特批，经理通过后将自动流转财务 + 总监。' },
    ],
    suggestions: [
      { templateId: 7001, title: '超标驳回', action: 'REJECT', visibility: 'APPROVER_ONLY', content: '机票 3280.00 元超出标准 2000.00 元，请补充特批说明或改选航班。', score: 0.84, reason: '命中超标规则' },
    ],
  },
  9105: {
    compliance: {
      result: 'OVER_LIMIT',
      totalAmount: '15800.00',
      allowedAmount: '11200.00',
      violations: [
        { category: 'AIRFARE', label: '机票', actual: '6800.00', standard: '2000.00', diff: '4800.00', severity: 'NEED_APPROVAL', message: '国际机票超标准，需总监特批' },
        { category: 'HOTEL', label: '住宿费', actual: '1500.00', standard: '900.00', diff: '600.00', severity: 'WARN', message: '海外住宿超标准 600.00/晚' },
      ],
      citations: [{ docId: 3001, clauseId: 506, title: '国际差旅标准', quote: '海外住宿 900 元/晚，超标需特批' }],
      ruleVersion: 2,
    },
    breakdown: [{ category: 'TRIP_BUDGET', amount: '15800.00' }],
    history: {
      sameEmployeeLast90d: 1,
      rejectedLast90d: 0,
      avgAmount: '9200.00',
      items: [{ date: '2026-07-15', bizNo: 'TR20260715009', amount: '9200.00', conclusion: '通过' }],
    },
    risks: [
      { level: 'HIGH', code: 'OVER_LIMIT', message: '机票与住宿双超标，累计 5400.00，总监审批前请确认特批材料。' },
      { level: 'INFO', code: 'SLA', message: '该节点 SLA 24 小时，已超时，请注意时效。' },
    ],
    suggestions: [
      { templateId: 7001, title: '超标退回补正', action: 'RETURN', visibility: 'APPROVER_ONLY', content: '机票与住宿均超出差标，请退回补正并附特批说明。', score: 0.88, reason: '命中双超标规则' },
    ],
  },
  9107: {
    compliance: {
      result: 'PASS',
      totalAmount: '980.00',
      allowedAmount: '980.00',
      violations: [],
      citations: [{ docId: 3001, clauseId: 504, title: '市内交通', quote: '市内交通凭票实报实销' }],
      ruleVersion: 1,
    },
    breakdown: [
      { category: 'TRANSPORT', amount: '680.00' },
      { category: 'OTHER', amount: '300.00' },
    ],
    history: {
      sameEmployeeLast90d: 1,
      rejectedLast90d: 0,
      avgAmount: '2760.00',
      items: [{ date: '2026-10-08', bizNo: 'EX20261008021', amount: '3120.00', conclusion: '通过' }],
    },
    risks: [],
    suggestions: [
      { templateId: 7004, title: '费用无误通过', action: 'APPROVE', visibility: 'PUBLIC', content: '费用明细与发票一致，同意报销。', score: 0.7, reason: '金额小且制度校验通过' },
    ],
  },
}

/* ---------------------------------------------------------------------
 * 3. 待办 / 已处理审批单（8 条待办 + 4 条今日已处理）
 *    createdMinutesAgo / decidedMinutesAgo / slaHours 仅用于推导时间字段
 * ------------------------------------------------------------------- */
const RAW_APPROVALS = [
  {
    approvalId: 9101,
    bizType: 'TRIP',
    bizId: 5001,
    bizNo: 'TR20261118001',
    title: '上海 - 深圳 客户现场交付差旅申请',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '2480.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 300,
    riskTags: ['住宿超标'],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.652, riskCount: 1 },
  },
  {
    approvalId: 9102,
    bizType: 'EXPENSE',
    bizId: 13001,
    bizNo: 'EX20261119002',
    title: '深圳客户现场支持费用报销（4 项）',
    applicantId: 1005,
    applicantName: '李四',
    applicantDept: '市场部',
    applicantLevel: 'P5',
    amount: '3860.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 780,
    riskTags: ['缺票', '住宿超标'],
    summary: { complianceResult: 'OVER_LIMIT', overLimitCount: 1, budgetUsage: 0.92, riskCount: 2 },
  },
  {
    approvalId: 9103,
    bizType: 'EXPENSE',
    bizId: 13002,
    bizNo: 'EX20261119003',
    title: '新加坡国际差旅费用报销（含国际机票）',
    applicantId: 1005,
    applicantName: '李四',
    applicantDept: '市场部',
    applicantLevel: 'P5',
    amount: '12680.00',
    node: 'FINANCE',
    assigneeId: 1002,
    status: 'PENDING',
    slaHours: 4,
    createdMinutesAgo: 540,
    riskTags: ['缺票', '国际机票超标'],
    summary: { complianceResult: 'OVER_LIMIT', overLimitCount: 2, budgetUsage: 0.92, riskCount: 2 },
  },
  {
    approvalId: 9104,
    bizType: 'TRIP',
    bizId: 5002,
    bizNo: 'TR20261120004',
    title: '北京 - 上海 产品评审差旅申请（机票需特批）',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '6120.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 120,
    riskTags: ['机票超标'],
    summary: { complianceResult: 'NEED_APPROVAL', overLimitCount: 1, budgetUsage: 0.652, riskCount: 1 },
  },
  {
    approvalId: 9105,
    bizType: 'TRIP',
    bizId: 5003,
    bizNo: 'TR20261119005',
    title: '德国汉诺威工业展差旅申请（国际）',
    applicantId: 1006,
    applicantName: '孙悦',
    applicantDept: '市场部',
    applicantLevel: 'P6',
    amount: '15800.00',
    node: 'DIRECTOR',
    assigneeId: 1001,
    status: 'PENDING',
    slaHours: 24,
    createdMinutesAgo: 1560,
    riskTags: ['机票超标', '住宿超标'],
    summary: { complianceResult: 'OVER_LIMIT', overLimitCount: 2, budgetUsage: 0.92, riskCount: 2 },
  },
  {
    approvalId: 9106,
    bizType: 'EXPENSE',
    bizId: 13003,
    bizNo: 'EX20261119006',
    title: '部门团建聚餐费用报销（缺餐饮发票）',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '720.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'HOLDING',
    slaHours: 48,
    createdMinutesAgo: 1800,
    riskTags: ['缺票'],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.652, riskCount: 1 },
  },
  {
    approvalId: 9107,
    bizType: 'EXPENSE',
    bizId: 13004,
    bizNo: 'EX20261120007',
    title: '市内客户拜访交通费报销（2 项）',
    applicantId: 1005,
    applicantName: '李四',
    applicantDept: '市场部',
    applicantLevel: 'P5',
    amount: '980.00',
    node: 'FINANCE',
    assigneeId: 1002,
    status: 'PENDING',
    slaHours: 4,
    createdMinutesAgo: 60,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.92, riskCount: 0 },
  },
  {
    approvalId: 9108,
    bizType: 'TRIP',
    bizId: 5004,
    bizNo: 'TR20261120008',
    title: '广州供应商年度评审差旅申请',
    applicantId: 1006,
    applicantName: '孙悦',
    applicantDept: '市场部',
    applicantLevel: 'P6',
    amount: '3200.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 420,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.92, riskCount: 0 },
  },
  {
    approvalId: 9113,
    bizType: 'TRIP',
    bizId: 5007,
    bizNo: 'TR20261120013',
    title: '苏州客户拜访差旅申请（当日往返）',
    applicantId: 1006,
    applicantName: '孙悦',
    applicantDept: '市场部',
    applicantLevel: 'P6',
    amount: '1980.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 180,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.92, riskCount: 0 },
  },
  {
    approvalId: 9114,
    bizType: 'EXPENSE',
    bizId: 13007,
    bizNo: 'EX20261120014',
    title: '研发团队版本发布加班餐费报销（12 人）',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '2160.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'PENDING',
    slaHours: 8,
    createdMinutesAgo: 600,
    riskTags: ['餐费超标'],
    summary: { complianceResult: 'OVER_LIMIT', overLimitCount: 1, budgetUsage: 0.652, riskCount: 1 },
  },
  /* --- 今日已处理（默认不在待办列表出现，通过状态筛选查看） --- */
  {
    approvalId: 9109,
    bizType: 'EXPENSE',
    bizId: 13005,
    bizNo: 'EX20261119009',
    title: '9 月差旅费用补充报销',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '1880.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'APPROVED',
    slaHours: 8,
    createdMinutesAgo: 480,
    decidedMinutesAgo: 120,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.652, riskCount: 0 },
  },
  {
    approvalId: 9110,
    bizType: 'TRIP',
    bizId: 5005,
    bizNo: 'TR20261118010',
    title: '成都团建差旅申请（住宿超标）',
    applicantId: 1005,
    applicantName: '李四',
    applicantDept: '市场部',
    applicantLevel: 'P5',
    amount: '7600.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'REJECTED',
    slaHours: 8,
    createdMinutesAgo: 300,
    decidedMinutesAgo: 240,
    riskTags: ['住宿超标'],
    summary: { complianceResult: 'OVER_LIMIT', overLimitCount: 1, budgetUsage: 0.92, riskCount: 1 },
  },
  {
    approvalId: 9111,
    bizType: 'EXPENSE',
    bizId: 13006,
    bizNo: 'EX20261118011',
    title: '上海展会物料运输费报销',
    applicantId: 1006,
    applicantName: '孙悦',
    applicantDept: '市场部',
    applicantLevel: 'P6',
    amount: '2460.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'APPROVED',
    slaHours: 8,
    createdMinutesAgo: 600,
    decidedMinutesAgo: 90,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.92, riskCount: 0 },
  },
  {
    approvalId: 9112,
    bizType: 'TRIP',
    bizId: 5006,
    bizNo: 'TR20261117012',
    title: '杭州客户回访差旅申请',
    applicantId: 1004,
    applicantName: '张三',
    applicantDept: '研发一部',
    applicantLevel: 'P6',
    amount: '1680.00',
    node: 'MANAGER',
    assigneeId: 1003,
    status: 'APPROVED',
    slaHours: 8,
    createdMinutesAgo: 540,
    decidedMinutesAgo: 200,
    riskTags: [],
    summary: { complianceResult: 'PASS', overLimitCount: 0, budgetUsage: 0.652, riskCount: 0 },
  },
]

/** 由"创建时刻 + SLA 小时"推导契约时间字段与展示字段（等待时长 / 超时） */
function buildApproval(raw) {
  const { createdMinutesAgo, decidedMinutesAgo, slaHours, ...rest } = raw
  const createdAt = isoTime(-createdMinutesAgo)
  const slaDueAt = isoTime(-createdMinutesAgo + slaHours * 60)
  const due = new Date(slaDueAt).getTime()
  const now = Date.now()
  const pending = rest.status === 'PENDING' || rest.status === 'HOLDING'
  const overdue = pending && due < now
  const decidedAt = decidedMinutesAgo == null ? null : isoTime(-decidedMinutesAgo)
  return {
    ...rest,
    autoDecided: false,
    ruleId: null,
    ruleVersion: null,
    onBehalfOf: null,
    slaHours,
    slaDueAt,
    createdAt,
    submittedAt: createdAt,
    decidedAt,
    waitingHours: pending ? Math.max(0.1, Math.round(((now - new Date(createdAt).getTime()) / 3600000) * 10) / 10) : 0,
    overdue,
    overdueHours: overdue ? Math.round(((now - due) / 3600000) * 10) / 10 : 0,
    handledMinutes: decidedMinutesAgo == null ? null : createdMinutesAgo - decidedMinutesAgo,
  }
}

/** 组装 summary 接口返回体：契约字段 + budget/risks/suggestions 扩展字段 */
function buildSummary(item, detail) {
  const applicant = EMPLOYEES.find((e) => e.employeeId === item.applicantId)
  const budget = buildBudget(applicant ? applicant.deptId : 30)
  const compliance = detail.compliance || {
    result: 'PASS',
    totalAmount: item.amount,
    allowedAmount: item.amount,
    violations: [],
    citations: [],
    ruleVersion: 1,
  }
  const risks = detail.risks || []
  const decided = item.status !== 'PENDING' && item.status !== 'HOLDING'
  return {
    approvalId: item.approvalId,
    bizType: item.bizType,
    bizId: item.bizId,
    bizNo: item.bizNo,
    title: item.title,
    applicant: applicant
      ? {
          employeeId: applicant.employeeId,
          name: applicant.name,
          deptId: applicant.deptId,
          deptName: applicant.deptName,
          level: applicant.level,
        }
      : null,
    amount: {
      total: item.amount,
      currency: 'CNY',
      breakdown: detail.breakdown || [{ category: 'TRIP_BUDGET', amount: item.amount }],
    },
    compliance: { ...compliance, employeeId: item.applicantId, currency: 'CNY' },
    budget,
    history: detail.history || { sameEmployeeLast90d: 0, rejectedLast90d: 0, avgAmount: '0.00', items: [] },
    /** 风险提示（契约里叫 riskHints，需求里叫 risks，两者同源，便于前端任取） */
    risks,
    riskHints: risks,
    suggestions: detail.suggestions || [],
    /** 意见统计与最新意见由 handler 按实时数据覆盖 */
    opinions: { total: 0, unread: 0, latest: null },
    actions: [
      { action: 'APPROVE', enabled: !decided },
      { action: 'REJECT', enabled: !decided },
      { action: 'RETURN', enabled: !decided },
      { action: 'TRANSFER', enabled: !decided },
      { action: 'ADD_SIGN', enabled: !decided },
      { action: 'HOLD', enabled: !decided && item.status === 'PENDING' },
    ],
    status: item.status,
    node: item.node,
    slaDueAt: item.slaDueAt,
  }
}

/* ---------------------------------------------------------------------
 * 4. 审批意见（7 条：两条对话链 + 一条私密意见 + 一条报销单意见，覆盖
 *    PUBLIC/APPROVER_ONLY/FINANCE_ONLY/PRIVATE 四种可见性与 depth 0/1/2 三层结构）
 *    id 从 3801 起，避免与 db.__seq.opinion(4001) 的自增区间冲突
 * ------------------------------------------------------------------- */
function buildOpinions() {
  const base = {
    bizType: 'TRIP',
    bizId: 5001,
    attachments: [],
    mentions: [],
    templateId: null,
    readByMe: false,
    parentDeleted: false,
    revision: 1,
  }
  return [
    {
      ...base,
      opinionId: 3801,
      parentId: null,
      rootId: null,
      depth: 0,
      node: 'MANAGER',
      authorId: 1003,
      authorName: '李经理',
      authorRole: 'APPROVER',
      action: 'COMMENT',
      content: '客户现场支持，行程与住宿都在差标内，注意保留登机牌和发票。',
      visibility: 'PUBLIC',
      createdAt: isoTime(-260),
      updatedAt: isoTime(-260),
      deletedAt: null,
    },
    {
      ...base,
      opinionId: 3802,
      parentId: 3801,
      rootId: 3801,
      depth: 1,
      node: 'MANAGER',
      authorId: 1004,
      authorName: '张三',
      authorRole: 'EMPLOYEE',
      action: 'COMMENT',
      content: '收到，登机牌和酒店水单都已留存，回公司后一并提交报销。',
      visibility: 'PUBLIC',
      createdAt: isoTime(-240),
      updatedAt: isoTime(-240),
      deletedAt: null,
    },
    {
      ...base,
      opinionId: 3803,
      parentId: null,
      rootId: null,
      depth: 0,
      node: 'FINANCE',
      authorId: 1002,
      authorName: '赵财务',
      authorRole: 'FINANCE',
      action: 'COMMENT',
      content: '住宿 600 元/晚为一线城市标准上限，本次可批；下次请优先锁定协议价酒店。',
      visibility: 'APPROVER_ONLY',
      createdAt: isoTime(-220),
      updatedAt: isoTime(-220),
      deletedAt: null,
    },
    {
      ...base,
      opinionId: 3804,
      parentId: 3803,
      rootId: 3803,
      depth: 1,
      node: 'FINANCE',
      authorId: 1001,
      authorName: '王管理',
      authorRole: 'TENANT_ADMIN',
      action: 'COMMENT',
      content: '财务口径确认，按 600 元/晚上限执行，超出自付。',
      visibility: 'FINANCE_ONLY',
      createdAt: isoTime(-200),
      updatedAt: isoTime(-200),
      deletedAt: null,
    },
    {
      ...base,
      opinionId: 3805,
      parentId: null,
      rootId: null,
      depth: 0,
      node: 'MANAGER',
      authorId: 1004,
      authorName: '张三',
      authorRole: 'EMPLOYEE',
      action: 'COMMENT',
      content: '个人记录：本次住宿先自行垫付，回公司后统一报销。',
      visibility: 'PRIVATE',
      createdAt: isoTime(-180),
      updatedAt: isoTime(-180),
      deletedAt: null,
    },
    {
      ...base,
      opinionId: 3807,
      parentId: 3802,
      rootId: 3801,
      depth: 2,
      node: 'MANAGER',
      authorId: 1003,
      authorName: '李经理',
      authorRole: 'APPROVER',
      action: 'COMMENT',
      content: '补充：报销时请附上差旅审批单号，财务会核对行程与发票一致性。',
      visibility: 'PUBLIC',
      createdAt: isoTime(-230),
      updatedAt: isoTime(-230),
      deletedAt: null,
    },
    {
      ...base,
      bizType: 'EXPENSE',
      bizId: 13001,
      opinionId: 3806,
      parentId: null,
      rootId: null,
      depth: 0,
      node: 'MANAGER',
      authorId: 1002,
      authorName: '赵财务',
      authorRole: 'FINANCE',
      action: 'COMMENT',
      content: '住宿发票缺失（600.00），请补充发票后再提交报销单。',
      visibility: 'APPROVER_ONLY',
      createdAt: isoTime(-200),
      updatedAt: isoTime(-200),
      deletedAt: null,
    },
  ]
}

/* ---------------------------------------------------------------------
 * 5. 意见模板（对应后端 opinion_templates 7001-7004，审批页快捷语/建议意见共用）
 * ------------------------------------------------------------------- */
const OPINION_TEMPLATES = [
  {
    templateId: 7001,
    scene: 'TRIP',
    roleScope: 'APPROVER',
    category: 'COMPLIANCE',
    title: '住宿超标驳回',
    content: '住宿 {{compliance.actual}} 元/晚超出标准 {{compliance.standard}} 元/晚，请改选或提交特批说明。',
    variables: [
      { key: 'actual', path: 'compliance.actual', required: true },
      { key: 'standard', path: 'compliance.standard', required: true },
    ],
    defaultAction: 'REJECT',
    defaultVisibility: 'APPROVER_ONLY',
    notifyPolicy: 'AUTHOR',
    enabled: true,
    revision: 1,
    usageCount: 42,
  },
  {
    templateId: 7002,
    scene: 'TRIP',
    roleScope: 'APPROVER',
    category: 'APPROVE',
    title: '标准内通过',
    content: '行程与差标核对无误，同意。',
    variables: [],
    defaultAction: 'APPROVE',
    defaultVisibility: 'PUBLIC',
    notifyPolicy: 'AUTHOR',
    enabled: true,
    revision: 1,
    usageCount: 128,
  },
  {
    templateId: 7003,
    scene: 'EXPENSE',
    roleScope: 'FINANCE',
    category: 'COMPLIANCE',
    title: '缺票退回补正',
    content: '当前报销单缺少 {{compliance.category}} 发票，请补票后重新提交。',
    variables: [{ key: 'category', path: 'compliance.category', required: true }],
    defaultAction: 'RETURN',
    defaultVisibility: 'PUBLIC',
    notifyPolicy: 'CHAIN',
    enabled: true,
    revision: 1,
    usageCount: 76,
  },
  {
    templateId: 7004,
    scene: 'EXPENSE',
    roleScope: 'FINANCE',
    category: 'APPROVE',
    title: '费用无误通过',
    content: '费用明细与发票一致，制度校验通过，同意报销。',
    variables: [],
    defaultAction: 'APPROVE',
    defaultVisibility: 'PUBLIC',
    notifyPolicy: 'AUTHOR',
    enabled: true,
    revision: 1,
    usageCount: 95,
  },
]

/* ---------------------------------------------------------------------
 * 种子工厂：键会被 db.js 自动合并进全局 mock db
 * ------------------------------------------------------------------- */
export default function approvalSeed() {
  const approvals = RAW_APPROVALS.map(buildApproval)
  const approvalSummaries = {}
  approvals.forEach((item) => {
    approvalSummaries[item.approvalId] = buildSummary(item, SUMMARY_DETAILS[item.approvalId] || {})
  })
  return {
    /** 审批节点（一条=一个审批人节点，同一业务单可有多条） */
    approvals,
    /** 审批摘要（按 approvalId 索引，summary 接口直接取用） */
    approvalSummaries,
    /** 审批意见（扁平存储，前端按 parentId 组树） */
    opinions: buildOpinions(),
    /** 意见模板 */
    opinionTemplates: OPINION_TEMPLATES,
    /** 员工通讯录（/admin/employees、@提及、转交/加签对象） */
    employees: EMPLOYEES,
    /** 意见已读标记：`userId:opinionId` -> true */
    opinionReads: {},
    /** 批量审批结果缓存：batchId -> 结果体（GET batch/{batchId} 回放） */
    batches: {},
  }
}