import { http } from '@/api/request'

/* =====================================================================
 * 运维监控接口（对应后端 module/ops：OpsController / ProviderController / ReconciliationController）
 * 契约：docs/API-CONTRACT-FRONTEND.md 3.11 节
 * 注意：url 不含 /api/v1（request.js 统一拼接 baseURL）
 * ===================================================================== */

/**
 * 关键指标：Agent 运行数、失败数、单飞、队列、请求量窗口等
 * @returns {Promise<object>} metrics（契约字段 agentRuns/failed/replayed/recentEvents + 面板展示扩展字段）
 */
export function getOpsMetrics() {
  return http.get('/ops/metrics')
}

/**
 * Agent 运行记录分页列表
 * @param {object} [params] 查询参数
 * @param {string} [params.status] 运行状态：SUCCEEDED / FAILED / TIMEOUT / RUNNING …
 * @param {number} [params.page=1] 页码
 * @param {number} [params.size=20] 每页条数
 * @returns {Promise<{list: Array<object>, total: number, page: number, size: number}>} 运行记录分页
 */
export function listOpsAgentRuns(params = {}) {
  return http.get('/ops/agent/runs', params)
}

/**
 * 单次 Agent 运行详情（含步骤时间线，Mock 扩展 steps）
 * @param {number|string} id 运行 ID，如 r_3001（Mock 同时兼容 3001）
 * @returns {Promise<object>} { runId, status, result, errorMsg, leaseOwner, leaseExpireAt, steps }
 */
export function getOpsAgentRun(id) {
  return http.get(`/ops/agent/runs/${id}`)
}

/**
 * 单飞占用监控：当前执行中的单飞 key 列表
 * @returns {Promise<Array<string>>} 形如 ["sf:agent:trip-plan:5001"]
 */
export function getOpsSingleFlight() {
  return http.get('/ops/single-flight')
}

/**
 * 模型配置查询
 * @returns {Promise<object>} { defaultModel, extractionModel, visionModel, timeoutSeconds, aiEnabled }
 */
export function getOpsModels() {
  return http.get('/ops/models')
}

/**
 * 运行时切换模型（灰度）
 * @param {string} id 配置项，如 defaultModel / extractionModel / visionModel
 * @param {{ model: string }} data 目标模型
 * @returns {Promise<{model: string, applied: boolean, note: string}>} 切换结果
 */
export function updateOpsModel(id, data) {
  return http.put(`/ops/models/${id}`, data)
}

/**
 * 供应商配置总览（不含密钥明文）
 * @returns {Promise<object|Array<object>>} 契约对象结构 { dataMode, duffel, amadeus, fx }；Mock 额外提供 list 数组
 */
export function getOpsProviders() {
  return http.get('/ops/providers')
}

/**
 * Duffel 连通性探测（一次最小 offer 请求）
 * @param {object} [params] 查询参数
 * @param {string} [params.from='PEK'] 出发三字码
 * @param {string} [params.to='HKG'] 到达三字码
 * @returns {Promise<{ok: boolean, offers: number, currency: string, route: string, date: string, dataMode: string, elapsedMs?: number}>} 探测结果
 */
export function probeDuffelProvider(params = {}) {
  return http.post('/ops/providers/duffel/probe', null, { params })
}

/**
 * Amadeus 连通性探测（默认未配置，返回 ok:false）
 * @returns {Promise<{ok: boolean, offers: number, reason?: string, message?: string}>} 探测结果
 */
export function probeAmadeusProvider() {
  return http.post('/ops/providers/amadeus/probe')
}

/**
 * 对账汇总：按报销单号对账；不传 reportNo 时 Mock 返回汇总 + 明细列表
 * @param {object} [params] 查询参数
 * @param {string} [params.reportNo] 报销单号
 * @returns {Promise<{summary: object, items: Array<object>, checkedAt: string}>} 对账数据
 */
export function getOpsReconciliation(params = {}) {
  return http.get('/ops/reconciliation', params)
}

/**
 * 按差旅单号对账
 * @param {object} params 查询参数
 * @param {string} params.tripNo 差旅单号，如 TR20261119001
 * @returns {Promise<object>} 单条对账结果（无报销单时 diffs 含 NO_REPORT）
 */
export function getOpsReconciliationByTrip(params = {}) {
  return http.get('/ops/reconciliation/trip', params)
}

/**
 * 未平账清单
 * @param {number} [limit=20] 返回条数上限
 * @returns {Promise<Array<object>>} [{ reportNo, reportStatus, diffCount, diffs, ... }]
 */
export function getOpsUnbalancedReconciliation(limit = 20) {
  return http.get('/ops/reconciliation/unbalanced', { limit })
}

/**
 * 对账口径说明
 * @returns {Promise<object>} 对账规则与字段说明
 */
export function getOpsReconciliationSchema() {
  return http.get('/ops/reconciliation/schema')
}