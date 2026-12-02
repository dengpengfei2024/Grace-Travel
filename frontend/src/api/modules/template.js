import { http } from '@/api/request'

/* =====================================================================
 * 行程模板接口（对应后端 TripController 模板部分）
 * 契约：docs/API-CONTRACT-FRONTEND.md 3.3 节
 * 注意：url 不含 /api/v1（request.js 统一拼接 baseURL）
 * ===================================================================== */

/**
 * 查询行程模板列表
 * @param {object} [params] 查询参数
 * @param {'MINE'|'PUBLIC'|'ALL'} [params.scope] 范围：我的 / 公开 / 全部（不传时后端默认 MINE）
 * @param {number} [params.page=1] 页码
 * @param {number} [params.size=20] 每页条数（后端上限 100）
 * @returns {Promise<{list: Array<object>, total: number, page: number, size: number}>} 模板分页列表
 */
export function listTripTemplates(params = {}) {
  return http.get('/employee/trip-templates', params)
}

/**
 * 新建行程模板
 * @param {object} data 请求体
 * @param {string} data.name 模板名称（必填，≤30 字）
 * @param {string} [data.visibility='PRIVATE'] 可见性：PRIVATE / DEPT / PUBLIC
 * @param {object} [data.payload] 预填槽位（key 与草稿 slot key 同构，如 trip.purpose）
 * @param {Array<object>} [data.segments] 行程段（Mock 扩展字段，用于列表摘要展示）
 * @param {object} [data.slots] 预填槽位（Mock 扩展字段，应用模板时带入草稿）
 * @returns {Promise<object>} 新建后的 templateView
 */
export function createTripTemplate(data) {
  return http.post('/employee/trip-templates', data)
}

/**
 * 更新行程模板（仅拥有者或租户管理员可改）
 * @param {number|string} id 模板 ID
 * @param {object} data 请求体（name / payload / visibility 均可选）
 * @returns {Promise<object>} 更新后的 templateView
 */
export function updateTripTemplate(id, data) {
  return http.put(`/employee/trip-templates/${id}`, data)
}

/**
 * 删除行程模板（仅拥有者或租户管理员可删）
 * @param {number|string} id 模板 ID
 * @returns {Promise<null>} 删除成功返回 null
 */
export function deleteTripTemplate(id) {
  return http.del(`/employee/trip-templates/${id}`)
}

/**
 * 应用行程模板：生成预填槽位并创建差旅草稿入口
 * @param {number|string} id 模板 ID
 * @returns {Promise<object>} 应用结果（Mock 返回 { draftId, scene, templateId, name, prefilled }）
 */
export function applyTripTemplate(id) {
  return http.post(`/employee/trip-templates/${id}/apply`)
}

/**
 * 从已有差旅保存为行程模板
 * @param {number|string} tripId 差旅 ID
 * @returns {Promise<object>} 新建的 templateView
 */
export function saveTripAsTemplate(tripId) {
  return http.post(`/employee/trip-templates/from-trip/${tripId}`)
}