import { http } from '@/api/request'

/* =====================================================================
 * 差旅域接口（对应后端 module/trip: TripController）
 * - url 不含 /api/v1（request.js 的 baseURL 已带）
 * - 返回值均为后端统一包装体解包后的 data
 * ===================================================================== */

/**
 * 查询我的差旅列表
 * GET /employee/trips?status=&keyword=&page=1&size=20
 * @param {{ status?: string, keyword?: string, page?: number, size?: number }} [params]
 *        status 支持单值（DRAFT）或逗号多值（DRAFT,APPROVING）
 * @param {object} [opt] 透传请求配置（如 { silent: true } 关闭全局错误提示）
 * @returns {Promise<{ list: Array, total: number, page: number, size: number }>}
 */
export function listTrips(params = {}, opt = {}) {
  return http.get('/employee/trips', params, opt)
}

/**
 * 查询差旅详情（列表项字段 + approvals / bookings / reports 聚合）
 * GET /employee/trips/{id}
 * @param {number|string} id 差旅 ID
 * @param {object} [opt]
 * @returns {Promise<object>}
 */
export function getTrip(id, opt = {}) {
  return http.get(`/employee/trips/${id}`, undefined, opt)
}

/**
 * 新建差旅（草稿）
 * POST /employee/trips
 * @param {{ purpose: string, tripType?: string, origin: string, destination: string,
 *           startDate: string, endDate: string, budgetAmount?: number|string,
 *           currency?: string, cityLevel?: string, segments?: Array }} data
 * @returns {Promise<{ tripId: number, tripNo: string, status: string }>}
 */
export function createTrip(data) {
  return http.post('/employee/trips', data)
}

/**
 * 更新差旅（仅 DRAFT 可改）
 * PUT /employee/trips/{id}
 * @param {number|string} id
 * @param {object} data 支持 purpose/destination/startDate/endDate/budgetAmount/segments
 * @returns {Promise<object>} 更新后的差旅 view
 */
export function updateTrip(id, data) {
  return http.put(`/employee/trips/${id}`, data)
}

/**
 * 提交审批（DRAFT → APPROVING）
 * POST /employee/trips/{id}/submit
 * @param {number|string} id
 * @returns {Promise<{ tripId: number, status: string, approvalId: number, autoApproved: boolean }>}
 */
export function submitTrip(id) {
  return http.post(`/employee/trips/${id}/submit`, {})
}

/**
 * 取消差旅（非 COMPLETED 可取消 → CANCELLED）
 * POST /employee/trips/{id}/cancel
 * @param {number|string} id
 * @returns {Promise<{ tripId: number, status: string }>}
 */
export function cancelTrip(id) {
  return http.post(`/employee/trips/${id}/cancel`, {})
}

/**
 * 获取行程卡片（plan-card 聚合视图：报价比价 / 合规 / 预算 / 风险 / 可执行动作）
 * GET /employee/trips/{id}/plan-card
 * @param {number|string} id
 * @param {{ searchId?: string, refresh?: boolean }} [params]
 *        searchId 变化时后端（mock）重新搜索比价，用于「重新比价」演示
 * @param {object} [opt]
 * @returns {Promise<object>}
 */
export function getPlanCard(id, params = {}, opt = {}) {
  return http.get(`/employee/trips/${id}/plan-card`, params, opt)
}

/**
 * 确认行程卡片（APPROVED → BOOKED，成功后 planCardVersion + 1）
 * POST /employee/trips/{id}/plan-card/confirm
 * @param {number|string} id
 * @param {{ planCardVersion?: number, acceptedOverLimit?: boolean, overLimitReason?: string }} [data]
 * @returns {Promise<{ tripId: number, status: string, planCardVersion: number, confirmedAt: string }>}
 */
export function confirmPlanCard(id, data = {}) {
  return http.post(`/employee/trips/${id}/plan-card/confirm`, {
    planCardVersion: data.planCardVersion ?? 0,
    acceptedOverLimit: !!data.acceptedOverLimit,
    overLimitReason: data.overLimitReason || '',
  })
}

/**
 * 查询差旅下的预订订单（只读浏览）
 * GET /employee/trips/{id}/bookings
 * @param {number|string} id
 * @returns {Promise<Array>}
 */
export function getTripBookings(id) {
  return http.get(`/employee/trips/${id}/bookings`)
}