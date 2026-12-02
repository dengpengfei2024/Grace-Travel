/* Agent 会话域种子数据 */
import { now } from '../helpers'

export default function agentSeed() {
  return {
    // 会话：key 为数字 id（前端可能带 s_ 前缀）
    agentSessions: {},
    // 会话消息：key 为 id
    agentMessages: {},
    // 运行记录：key 为 runId（SSE 回放时读取 reply / tools）
    agentRuns: {},
    // 预置一段制度问答会话的历史消息，用于演示"进入即有上下文"
    agentSeq: { message: 20000, run: 3000 },
  }
}

/** 会话 ID 生成：s_<递增数字> */
export function newSessionId(db) {
  const id = 1900000000000000 + (db.__seq.session || 101)
  db.__seq.session = (db.__seq.session || 101) + 1
  return { id, sessionId: `s_${id}` }
}

/** 消息 ID 生成 */
export function newMessageId(db) {
  db.agentSeq.message += 1
  return db.agentSeq.message
}

/** run ID 生成 */
export function newRunId(db) {
  db.agentSeq.run += 1
  return `r_${db.agentSeq.run}`
}

/** 会话过期时间（4 小时） */
export function sessionExpireAt() {
  return now(4 * 60)
}