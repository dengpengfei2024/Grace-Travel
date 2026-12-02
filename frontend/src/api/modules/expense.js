import { http } from '@/api/request'

/* =====================================================================
 * 报销域接口（对应后端 module/expense：ExpenseController）
 * 约定：
 *  - url 不含 /api/v1，由 request.js 的 baseURL 统一拼接
 *  - http 已解包后端统一响应体 { code, message, data }，这里直接返回 data
 *  - 缺票 / 补充材料 / 发票问题 属于 v1.1 新增能力，和报销单共用 /expenses 前缀
 * ===================================================================== */

/* ------------------------------ 报销单 ------------------------------ */

/**
 * 报销单分页列表
 * @param {object} [params] 查询参数
 * @param {string} [params.status] 状态，多个用逗号分隔（如 'SUBMITTED,APPROVING'）
 * @param {string} [params.keyword] 关键字（单号 / 事由），Mock 扩展字段
 * @param {string} [params.startDate] 提交起始日（YYYY-MM-DD），Mock 扩展字段
 * @param {string} [params.endDate] 提交截止日（YYYY-MM-DD），Mock 扩展字段
 * @param {number} [params.page=1] 页码
 * @param {number} [params.size=20] 每页条数
 * @returns {Promise<{list:Array<object>,total:number,page:number,size:number}>}
 */
export function listReports(params = {}) {
  return http.get('/expenses/reports', params)
}

/**
 * 报销单详情（含费用项、补充要求、发票问题、审批时间线）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<object>} 详情对象
 */
export function getReport(id) {
  return http.get(`/expenses/reports/${id}`)
}

/**
 * 生成报销单（按 tripId 幂等：同一差旅重复调用返回已有单据）
 * @param {object} data 请求体
 * @param {number} data.tripId 差旅 ID
 * @param {boolean} [data.autoCollect=true] 是否自动归集行程费用
 * @param {number[]} [data.invoiceIds] 手动关联的发票 ID
 * @returns {Promise<object>} 报销单详情
 */
export function createReport(data) {
  return http.post('/expenses/reports', data)
}

/**
 * 编辑报销单（后端仅 DRAFT 状态可用，目前只接受超标说明）
 * @param {number|string} id 报销单 ID
 * @param {object} data 请求体，如 { overLimitReason }
 * @returns {Promise<object>} 更新后的详情
 */
export function updateReport(id, data) {
  return http.put(`/expenses/reports/${id}`, data)
}

/* ------------------------------ 费用项 ------------------------------ */

/**
 * 新增费用项（仅草稿状态）
 * @param {number|string} id 报销单 ID
 * @param {object} data 请求体
 * @param {string} data.category 费用类目 AIRFARE/HOTEL/MEAL/TRANSPORT/OTHER
 * @param {string|number} data.amount 金额
 * @param {string} [data.currency=CNY] 币种
 * @param {string} [data.date] 费用日期 YYYY-MM-DD
 * @param {number} [data.invoiceId] 关联发票 ID
 * @param {string} [data.remark] 说明
 * @returns {Promise<object>} 新增后的费用项视图
 */
export function addReportItem(id, data) {
  return http.post(`/expenses/reports/${id}/items`, data)
}

/**
 * 修改费用项（仅草稿状态）
 * @param {number|string} itemId 费用项 ID
 * @param {object} data 请求体，支持 amount/category/remark/invoiceId
 * @returns {Promise<object>} 修改后的费用项视图
 */
export function updateReportItem(itemId, data) {
  return http.put(`/expenses/items/${itemId}`, data)
}

/**
 * 删除费用项（仅草稿状态）
 * @param {number|string} itemId 费用项 ID
 * @returns {Promise<null>}
 */
export function deleteReportItem(itemId) {
  return http.del(`/expenses/items/${itemId}`)
}

/* --------------------------- 提交 / 审批 --------------------------- */

/**
 * 提交报销审批（后端会跑制度校验，缺票 / 超标阻断会返回业务错误）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<{reportId:number,status:string,approvalId:number,autoApproved:boolean,policyCheck:object}>}
 */
export function submitReport(id) {
  return http.post(`/expenses/reports/${id}/submit`)
}

/**
 * 报销审批动作（兼容入口：通过 / 驳回 / 退回）
 * @param {number|string} id 报销单 ID
 * @param {object} [data] 请求体
 * @param {string} [data.action=APPROVE] 动作 APPROVE/REJECT/RETURN
 * @param {string} [data.remark] 审批意见
 * @returns {Promise<object>} 审批结果
 */
export function approveReport(id, data = {}) {
  return http.post(`/expenses/reports/${id}/approve`, data)
}

/**
 * 撤回审批（仅 APPROVING 可撤回，撤回后回到 DRAFT）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<{reportId:number,status:string}>}
 */
export function withdrawReport(id) {
  return http.post(`/expenses/reports/${id}/withdraw`)
}

/**
 * 导出报销单 PDF（二进制流；Mock 模式返回占位 Blob）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<Blob|object>} Mock 返回 Blob，真实后端返回 axios 响应
 */
export function exportReportPdf(id) {
  return http.download(`/expenses/reports/${id}/export`, { format: 'PDF' })
}

/* ------------------------------ 缺票 ------------------------------ */

/**
 * 缺票清单（tripId 必填；带上 reportId 时按单据过滤）
 * @param {object} params 查询参数
 * @param {number} params.tripId 差旅 ID
 * @param {number} [params.reportId] 报销单 ID
 * @returns {Promise<{tripId:number,reportId:number,items:Array<object>,summary:object}>}
 */
export function getMissingInvoices(params) {
  return http.get('/employee/expenses/missing-invoices', params)
}

/**
 * 缺票提醒提交人（同一报销单 4 小时节流，超频返回 30022）
 * @param {number|string} id 报销单 ID
 * @param {object} [data] 请求体
 * @param {string[]} [data.channels=['INAPP']] 提醒渠道
 * @param {string} [data.message] 提醒话术
 * @returns {Promise<{remindId:string,channels:string[],sentAt:string,nextAllowedAt:string}>}
 */
export function remindReport(id, data = { channels: ['INAPP'] }) {
  return http.post(`/expenses/reports/${id}/remind`, data)
}

/* --------------------------- 补充材料要求 --------------------------- */

/**
 * 发起补充材料要求（blocking=true 时报销单转为 NEED_SUPPLEMENT）
 * @param {number|string} id 报销单 ID
 * @param {object} data 请求体
 * @param {Array<{category:string,reason:string,requiredFields:string[]}>} data.items 需补充的材料项
 * @param {string} [data.remark] 补充说明
 * @param {boolean} [data.blocking=true] 是否阻断审批
 * @returns {Promise<{supplementId:number,reportStatus:string,dueAt:string,notified:number[]}>}
 */
export function createSupplementRequest(id, data) {
  return http.post(`/expenses/reports/${id}/supplement-requests`, data)
}

/**
 * 提交补充材料（提交后单据状态由 NEED_SUPPLEMENT 回到 APPROVING）
 * @param {number|string} id 报销单 ID
 * @param {number|string} sid 补充要求 ID
 * @param {object} [data] 材料说明 / 附件信息（后端 body 任意）
 * @returns {Promise<{supplementId:number,status:string,reportStatus:string,resubmittedAt:string}>}
 */
export function submitSupplementRequest(id, sid, data = {}) {
  return http.post(`/expenses/reports/${id}/supplement-requests/${sid}/submit`, data)
}

/**
 * 补充材料要求列表（返回数组，非分页对象）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<Array<object>>}
 */
export function getSupplementRequests(id) {
  return http.get(`/expenses/reports/${id}/supplement-requests`)
}

/* --------------------------- 发票问题 --------------------------- */

/**
 * 登记发票问题（BLOCK 严重度会把报销单转为 NEED_SUPPLEMENT）
 * @param {number|string} id 报销单 ID
 * @param {object} data 请求体
 * @param {number} data.itemId 费用项 ID
 * @param {string} [data.issueType=MISSING] 问题类型
 * @param {string} [data.severity=WARN] 严重度 BLOCK/WARN
 * @param {string} [data.remark] 问题说明
 * @returns {Promise<{issueId:number,reportStatus:string,severity:string,notified:number[]}>}
 */
export function createInvoiceIssue(id, data) {
  return http.post(`/expenses/reports/${id}/invoice-issues`, data)
}

/**
 * 发票问题列表（返回数组；issueId 与 itemId 同值）
 * @param {number|string} id 报销单 ID
 * @returns {Promise<Array<object>>}
 */
export function getInvoiceIssues(id) {
  return http.get(`/expenses/reports/${id}/invoice-issues`)
}

/* --------------------------- 一键报销 --------------------------- */

/**
 * 一键报销（dryRun=true 只预检、不落库；false 时生成/复用报销单）
 * @param {number|string} tripId 差旅 ID
 * @param {object} [data] 请求体
 * @param {boolean} [data.dryRun=true] 是否仅预检
 * @returns {Promise<object>} 预检/落库结果（含 reportId、items、missingInvoices、blockers）
 */
export function quickReimburse(tripId, data = { dryRun: true }) {
  return http.post(`/employee/trips/${tripId}/quick-reimburse`, data)
}

/**
 * 已完成的差旅列表（供「新建报销单 / 一键报销」弹窗选择）
 * 说明：数据属于差旅域接口；Mock 未实现该路由时页面会退化为内置演示差旅。
 * @returns {Promise<{list:Array<object>,total:number}>}
 */
export function listCompletedTrips() {
  return http.get('/employee/trips', { status: 'COMPLETED', page: 1, size: 50 }, { silent: true })
}