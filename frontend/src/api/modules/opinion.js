import { http } from '@/api/request'

/* =====================================================================
 * 意见域接口（对应后端 module/approval · OpinionController，契约文档 3.5）
 * 可见性由后端过滤：PUBLIC / APPROVER_ONLY / FINANCE_ONLY / PRIVATE
 * 深链规则：depth = min(2, parent.depth + 1)，回复只能继承或收窄可见性
 * ===================================================================== */

/**
 * 创建意见 / 回复意见
 * @param {object} data - {
 *   bizType, bizId, content, action?, visibility?, parentId?, templateId?,
 *   mentionUserIds?:[], attachments?:[], node?, context?
 * }
 * @returns {Promise<{opinionId, rootId, depth, visibility, createdAt}>}
 */
export function createOpinion(data) {
  return http.post('/opinions', data)
}

/**
 * 意见列表（注意：后端直接返回数组，不是分页对象）
 * @param {object} params - { bizType, bizId, visibility?, page, size }
 * @returns {Promise<Array>} 已按可见性过滤，createdAt 升序
 */
export function listOpinions(params = {}) {
  return http.get('/opinions', params)
}

/**
 * 回复链（传链上任意节点 id 均可，返回整条链的扁平数组）
 * @param {number|string} opinionId 意见 ID
 * @returns {Promise<{rootId, items:Array, hiddenCount:number, foldedCount:number}>}
 */
export function getOpinionThread(opinionId) {
  return http.get(`/opinions/${opinionId}/thread`)
}

/**
 * 更新意见正文（仅作者、15 分钟内，超时返回 30007）
 * @param {number|string} opinionId 意见 ID
 * @param {string} content 新正文
 */
export function updateOpinion(opinionId, content) {
  return http.put(`/opinions/${opinionId}`, { content })
}

/**
 * 删除意见（软删；作者 15 分钟内或管理员）
 * @param {number|string} opinionId 意见 ID
 */
export function deleteOpinion(opinionId) {
  return http.del(`/opinions/${opinionId}`)
}

/**
 * 标记单条意见已读
 * @param {number|string} opinionId 意见 ID
 */
export function markOpinionRead(opinionId) {
  return http.post(`/opinions/${opinionId}/read`)
}

/**
 * 未读意见数
 * @param {object} params - { bizType?, bizId? }
 * @returns {Promise<{unread:number}>}
 */
export function getUnreadCount(params = {}) {
  return http.get('/opinions/unread-count', params)
}

/**
 * 意见模板列表（管理端接口，审批页复用作快捷语）
 * @param {object} params - { scene?: 'TRIP'|'EXPENSE', category?, enabled? }
 * @returns {Promise<Array>} 含 templateId/title/content/defaultAction/defaultVisibility/variables
 */
export function listOpinionTemplates(params = {}) {
  return http.get('/admin/opinion-templates', params)
}

/**
 * 意见模板预览（必填变量缺失返回 30018）
 * @param {number|string} templateId 模板 ID
 * @param {object} context 变量上下文，如 { compliance: { actual: '600.00' } }
 * @returns {Promise<{content:string, missingVariables:Array}>}
 */
export function previewOpinionTemplate(templateId, context = {}) {
  return http.post(`/admin/opinion-templates/${templateId}/preview`, { context })
}