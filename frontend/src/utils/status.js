/* =====================================================================
 * 业务枚举字典（唯一事实来源）
 * 依据后端源码逐字段核对：docs/API-CONTRACT-FRONTEND.md 第 2 章
 * 每个枚举：backendValue -> { label, color }
 *   color 语义：success 正向完成 / warning 待处理需注意 / danger 失败拒绝 / normal 中性流转
 * ===================================================================== */

export const STATUS = {
  /* ---------- 差旅 ---------- */
  trip: {
    DRAFT: { label: '草稿', color: 'normal' },
    APPROVING: { label: '审批中', color: 'warning' },
    BOOKING: { label: '预订中', color: 'warning' },
    APPROVED: { label: '已通过', color: 'success' },
    BOOKED: { label: '已预订', color: 'success' },
    COMPLETED: { label: '已完成', color: 'normal' },
    CANCELLED: { label: '已取消', color: 'danger' },
  },
  /* ---------- 草稿 ---------- */
  draft: {
    ACTIVE: { label: '编辑中', color: 'normal' },
    COMMITTED: { label: '已提交', color: 'success' },
    DISCARDED: { label: '已丢弃', color: 'normal' },
    EXPIRED: { label: '已过期', color: 'danger' },
  },
  draftMode: {
    FORM: { label: '快捷表单', color: 'normal' },
    CHAT: { label: '对话录入', color: 'warning' },
  },
  draftScene: {
    TRIP_APPLY: { label: '差旅申请', color: 'normal' },
    EXPENSE_REPORT: { label: '报销单', color: 'normal' },
  },
  /* ---------- 槽位来源 ---------- */
  slotSource: {
    SYSTEM: { label: '系统预填', color: 'normal' },
    TEMPLATE: { label: '模板带入', color: 'normal' },
    FORM: { label: '表单填写', color: 'success' },
    CHAT: { label: '对话抽取', color: 'warning' },
  },
  /* ---------- 审批 ---------- */
  approvalNode: {
    MANAGER: { label: '部门经理', color: 'warning' },
    FINANCE: { label: '财务', color: 'warning' },
    DIRECTOR: { label: '总监（加签）', color: 'warning' },
  },
  approvalItem: {
    PENDING: { label: '待审批', color: 'warning' },
    HOLDING: { label: '挂起中', color: 'warning' },
    DELEGATED: { label: '代理中', color: 'warning' },
    APPROVED: { label: '已通过', color: 'success' },
    AUTO_APPROVED: { label: '自动通过', color: 'success' },
    REJECTED: { label: '已驳回', color: 'danger' },
    RETURNED: { label: '已退回', color: 'danger' },
    AUTO_REJECTED: { label: '自动驳回', color: 'danger' },
    TRANSFERRED: { label: '已转交', color: 'normal' },
    CANCELLED: { label: '已关闭', color: 'normal' },
  },
  approvalAction: {
    APPROVE: { label: '通过', color: 'success' },
    REJECT: { label: '驳回', color: 'danger' },
    RETURN: { label: '退回补正', color: 'danger' },
    TRANSFER: { label: '转交', color: 'normal' },
    ADD_SIGN: { label: '加签', color: 'normal' },
    HOLD: { label: '挂起', color: 'warning' },
    RESUME: { label: '恢复', color: 'normal' },
    COMMENT: { label: '仅留言', color: 'normal' },
  },
  /* ---------- 报销 ---------- */
  report: {
    DRAFT: { label: '草稿', color: 'normal' },
    SUBMITTED: { label: '已提交', color: 'warning' },
    APPROVING: { label: '审批中', color: 'warning' },
    NEED_SUPPLEMENT: { label: '待补材料', color: 'warning' },
    APPROVED: { label: '已通过', color: 'success' },
    PAID: { label: '已打款', color: 'success' },
    RETURNED: { label: '已退回', color: 'danger' },
    SUPPLEMENT_EXPIRED: { label: '补材料超期', color: 'danger' },
  },
  expenseCategory: {
    AIRFARE: { label: '机票', color: 'normal' },
    HOTEL: { label: '住宿', color: 'normal' },
    MEAL: { label: '餐费', color: 'normal' },
    TRANSPORT: { label: '交通', color: 'normal' },
    OTHER: { label: '其他', color: 'normal' },
  },
  expenseSource: {
    TRIP: { label: '行程归集', color: 'normal' },
    MANUAL: { label: '手工录入', color: 'normal' },
  },
  /* ---------- 发票 ---------- */
  invoiceIssueType: {
    MISSING: { label: '缺票', color: 'danger' },
    DUPLICATED: { label: '重复报销', color: 'danger' },
    TITLE_MISMATCH: { label: '抬头不符', color: 'danger' },
    AMOUNT_MISMATCH: { label: '金额不符', color: 'danger' },
    EXPIRED: { label: '超过抵扣期', color: 'danger' },
    FAKE_SUSPECT: { label: '疑似虚假', color: 'danger' },
  },
  issueSeverity: {
    WARN: { label: '提醒', color: 'warning' },
    BLOCK: { label: '阻断', color: 'danger' },
  },
  issueStatus: {
    OPEN: { label: '待处理', color: 'warning' },
    RESOLVED: { label: '已解决', color: 'success' },
  },
  supplementStatus: {
    REQUESTED: { label: '待补', color: 'warning' },
    SUBMITTED: { label: '已交', color: 'success' },
    CLOSED: { label: '已关闭', color: 'normal' },
    CANCELLED: { label: '已取消', color: 'normal' },
    EXPIRED: { label: '已超期', color: 'danger' },
  },
  invoiceVerify: {
    PENDING: { label: '待查验', color: 'normal' },
    VALID: { label: '有效', color: 'success' },
    INVALID: { label: '无效', color: 'danger' },
    DUPLICATED: { label: '重复', color: 'danger' },
  },
  invoiceType: {
    VAT_SPECIAL: { label: '增值税专票', color: 'normal' },
    VAT_NORMAL: { label: '增值税普票', color: 'normal' },
    E_INVOICE: { label: '电子发票', color: 'normal' },
  },
  /* ---------- 搜索 / 比价 ---------- */
  searchStatus: {
    PENDING: { label: '搜索中', color: 'warning' },
    DONE: { label: '已完成', color: 'success' },
    FAILED: { label: '失败', color: 'danger' },
  },
  supplierStatus: {
    OK: { label: '正常', color: 'success' },
    TIMEOUT: { label: '超时降级', color: 'warning' },
    FAILED: { label: '失败', color: 'danger' },
  },
  supplier: {
    SUP_A: { label: '航司直连', color: 'normal' },
    SUP_B: { label: '聚合平台', color: 'normal' },
    SUP_C: { label: '协议价', color: 'normal' },
    SUP_DUFFEL: { label: 'Duffel', color: 'normal' },
    SUP_AMADEUS: { label: 'Amadeus', color: 'normal' },
  },
  productType: {
    FLIGHT: { label: '机票', color: 'normal' },
    HOTEL: { label: '酒店', color: 'normal' },
    CAR: { label: '用车', color: 'normal' },
  },
  /* ---------- 意见 ---------- */
  visibility: {
    PUBLIC: { label: '公开', color: 'success' },
    APPROVER_ONLY: { label: '仅审批人可见', color: 'warning' },
    FINANCE_ONLY: { label: '仅财务可见', color: 'warning' },
    PRIVATE: { label: '私密', color: 'normal' },
  },
  /* ---------- 制度 / 风险 ---------- */
  compliance: {
    PASS: { label: '符合制度', color: 'success' },
    OVER_LIMIT: { label: '超标', color: 'warning' },
    NEED_APPROVAL: { label: '需特批', color: 'warning' },
    FORBIDDEN: { label: '制度禁止', color: 'danger' },
  },
  riskLevel: {
    HIGH: { label: '高风险', color: 'danger' },
    MEDIUM: { label: '中风险', color: 'warning' },
    INFO: { label: '提示', color: 'normal' },
  },
  planAction: {
    CONFIRM: { label: '确认', color: 'success' },
    EDIT: { label: '编辑', color: 'normal' },
    SUBMIT: { label: '提交', color: 'success' },
  },
  /* ---------- 模板 / 制度文件 ---------- */
  templateVisibility: {
    PRIVATE: { label: '私有', color: 'normal' },
    DEPT: { label: '部门可见', color: 'normal' },
    PUBLIC: { label: '公开', color: 'success' },
  },
  policyDoc: {
    EXTRACTING: { label: '抽取中', color: 'warning' },
    READY: { label: '待发布', color: 'normal' },
    PUBLISHED: { label: '已发布', color: 'success' },
    FAILED: { label: '抽取失败', color: 'danger' },
  },
  /* ---------- 订单 ---------- */
  booking: {
    CREATED: { label: '已创建', color: 'normal' },
    PAYING: { label: '支付中', color: 'warning' },
    PAID: { label: '已支付', color: 'warning' },
    CONFIRMED: { label: '已出票', color: 'success' },
    FULFILLED: { label: '已完成', color: 'success' },
    CANCELLED: { label: '已取消', color: 'normal' },
    FAILED: { label: '失败', color: 'danger' },
    COMPENSATING: { label: '补偿中', color: 'warning' },
    COMPENSATED: { label: '已补偿', color: 'normal' },
  },
  /* ---------- Agent ---------- */
  sessionScene: {
    TRIP_PLAN: { label: '差旅规划', color: 'normal' },
    EXPENSE: { label: '报销', color: 'normal' },
    POLICY_QA: { label: '制度问答', color: 'normal' },
  },
  sessionStatus: {
    ACTIVE: { label: '进行中', color: 'success' },
    CLOSED: { label: '已关闭', color: 'normal' },
    EXPIRED: { label: '已过期', color: 'danger' },
  },
  runStatus: {
    QUEUED: { label: '排队中', color: 'normal' },
    RUNNING: { label: '执行中', color: 'warning' },
    REPLAYED: { label: '回放中', color: 'warning' },
    SUCCEEDED: { label: '成功', color: 'success' },
    FAILED: { label: '失败', color: 'danger' },
    TIMEOUT: { label: '超时', color: 'warning' },
    CANCELLED: { label: '已取消', color: 'normal' },
  },
  messageRole: {
    USER: { label: '用户', color: 'normal' },
    ASSISTANT: { label: 'Agent', color: 'success' },
    TOOL: { label: '工具', color: 'warning' },
  },
  /* ---------- 字典 ---------- */
  cityLevel: {
    TIER_1: { label: '一线城市', color: 'normal' },
    TIER_2: { label: '二线城市', color: 'normal' },
    OTHER: { label: '其他城市', color: 'normal' },
    INTL: { label: '国际', color: 'normal' },
  },
  tripType: {
    DOMESTIC: { label: '国内', color: 'normal' },
    INTERNATIONAL: { label: '国际', color: 'normal' },
  },
  role: {
    EMPLOYEE: { label: '员工', color: 'normal' },
    APPROVER: { label: '审批人', color: 'warning' },
    FINANCE: { label: '财务', color: 'warning' },
    TENANT_ADMIN: { label: '租户管理员', color: 'success' },
    PLATFORM_ADMIN: { label: '平台管理员', color: 'success' },
  },
}

/** 取某个枚举的 { label, color }，未知值原样兜底，避免页面出现空白 */
export function tagOf(kind, value) {
  if (value === null || value === undefined || value === '') return { label: '-', color: 'normal' }
  const map = STATUS[kind]
  if (!map) return { label: String(value), color: 'normal' }
  return map[value] || { label: String(value), color: 'normal' }
}

/** 是否属于"需要注意"的中间态（用于行高亮等） */
export function isPending(kind, value) {
  return tagOf(kind, value).color === 'warning'
}

/** 是否触及风险（危险态） */
export function isDanger(kind, value) {
  return tagOf(kind, value).color === 'danger'
}

export default STATUS