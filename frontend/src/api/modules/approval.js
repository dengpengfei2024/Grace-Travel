import { http } from '@/api/request'

/* =====================================================================
 * 审批域接口（对应后端 module/approval · 契约文档 3.4）
 * 约定：url 不含 /api/v1 前缀，http.* 已解包业务 data；业务错误由 request.js
 * 统一 toast 并 throw，页面 try/catch 处理即可。
 * ===================================================================== */

/**
 * 待办审批列表（分页，按 SLA 到期时间升序）
 * @param {object} params - { page, size, bizType?, node?, status?, keyword? }
 * @returns {Promise<{list:Array, total:number, page:number, size:number}>}
 */
export function listApprovals(params = {}) {
  return http.get('/employee/approvals', params)
}

/**
 * 审批摘要（申请人 / 金额明细 / 制度校验 / 预算 / 历史 / 风险提示 / 建议意见）
 * @param {number|string} approvalId 审批节点 ID
 */
export function getSummary(approvalId) {
  return http.get(`/employee/approvals/${approvalId}/summary`)
}

/**
 * 意见建议推荐（模板排序 + 变量渲染，degraded 恒 false）
 * @param {number|string} approvalId 审批节点 ID
 * @returns {Promise<{suggestions:Array, degraded:boolean}>}
 */
export function getOpinionSuggestions(approvalId) {
  return http.get(`/employee/approvals/${approvalId}/opinion-suggestions`)
}

/**
 * 统一审批动作
 * @param {number|string} approvalId 审批节点 ID
 * @param {object} payload - { action, opinion:{content,visibility,templateId,mentionUserIds}, assigneeId? }
 *   action 取值见 utils/status.js 的 approvalAction：APPROVE/REJECT/RETURN/TRANSFER/ADD_SIGN/HOLD/RESUME/COMMENT
 */
export function actApproval(approvalId, payload) {
  return http.post(`/approvals/${approvalId}/actions`, payload)
}

/**
 * 快捷通过（后端兼容别名，body 为 { remark }）
 * @param {number|string} approvalId 审批节点 ID
 * @param {string} [remark='同意'] 通过意见
 */
export function approveApproval(approvalId, remark = '同意') {
  return http.post(`/employee/approvals/${approvalId}/approve`, { remark })
}

/**
 * 快捷驳回（后端兼容别名，body 为 { reason }，reason ≥5 字）
 * @param {number|string} approvalId 审批节点 ID
 * @param {string} reason 驳回原因
 */
export function rejectApproval(approvalId, reason) {
  return http.post(`/employee/approvals/${approvalId}/reject`, { reason })
}

/**
 * 批量审批（单次 ≤100 条，逐条独立判定）
 * @param {object} payload - { ids:[], action, opinion } 或契约形态 { atomic, items:[{approvalId,action,opinion}] }
 * @returns {Promise<{batchId, total, success, failed, results:Array}>}
 */
export function batchApprove(payload) {
  return http.post('/employee/approvals/batch', payload)
}

/**
 * 查询批量审批批次结果
 * @param {string} batchId 批次号（POST 批量接口返回）
 */
export function getBatchResult(batchId) {
  return http.get(`/employee/approvals/batch/${batchId}`)
}

/**
 * 审批时效看板（待办数 / 超时数 / 即将到期 / 平均处理时长 / 节点分布 / 超时清单）
 */
export function getSla() {
  return http.get('/employee/approvals/sla')
}

/**
 * 催办（同一审批单 4 小时内只能催办一次，超频返回 30022）
 * @param {number|string} approvalId 审批节点 ID
 * @param {string} [message] 催办留言
 */
export function urgeApproval(approvalId, message) {
  return http.post(`/employee/approvals/${approvalId}/urge`, { message })
}

/**
 * 员工通讯录（转交 / 加签选人、意见 @提及共用；契约 3.12 /admin/employees）
 * @param {object} [params] - { deptId?, keyword?, page, size }
 * @returns {Promise<{list:Array, total:number}>} 列表项含 employeeId/name/deptId/deptName/role
 */
export function listEmployees(params = {}) {
  return http.get('/admin/employees', params)
}