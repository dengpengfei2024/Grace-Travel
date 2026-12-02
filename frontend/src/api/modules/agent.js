import { http } from '@/api/request'

/* =====================================================================
 * Agent 会话（对应后端 ChatController，前缀 /api/v1/agent）
 * SSE 流式请使用 src/api/sse.js 的 streamAgentReply（EventSource 带不了 token）
 * ===================================================================== */

/**
 * 创建会话
 * @param {{scene?:'TRIP_PLAN'|'EXPENSE'|'POLICY_QA', tripId?:number}} body
 */
export function createSession(body = {}) {
  return http.post('/agent/sessions', { scene: 'TRIP_PLAN', ...body })
}

/** 会话详情 */
export function getSession(sid) {
  return http.get(`/agent/sessions/${sid}`)
}

/** 关闭会话 */
export function closeSession(sid) {
  return http.del(`/agent/sessions/${sid}`)
}

/**
 * 发送消息（后端同步生成回复，返回 streamUrl 供 SSE 回放打字机）
 * @param {{content:string, clientMsgId?:string}} body
 */
export function sendMessage(sid, body) {
  return http.post(`/agent/sessions/${sid}/messages`, body)
}

/** 消息列表（分页） */
export function listMessages(sid, params = {}) {
  return http.get(`/agent/sessions/${sid}/messages`, { page: 1, size: 50, ...params })
}

/** 取消当前轮次 */
export function cancelRun(sid) {
  return http.post(`/agent/sessions/${sid}/cancel`, {})
}

/** 断点恢复（快照 + 版本号） */
export function resumeSession(sid) {
  return http.post(`/agent/sessions/${sid}/resume`, {})
}