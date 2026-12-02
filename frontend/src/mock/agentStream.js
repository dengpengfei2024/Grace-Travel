/* =====================================================================
 * Mock 模式的 SSE 流（与真实后端 4 种事件对齐：plan_update / token / done / error）
 * 额外补充 tool 事件，用于演示"工具调用过程"（真实后端目前不发 tool 事件）
 * ===================================================================== */
import { db } from './db'

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

/**
 * 异步生成器：逐个产出 SSE 事件
 * @param {{sessionId:string, runId:string}} opts
 */
export async function* mockAgentStream({ sessionId, runId } = {}) {
  const run = db.agentRuns?.[runId]

  // 页面刷新后 run 可能不存在（mock 数据在内存里），给一段兜底回复
  const reply =
    run?.reply ||
    '会话上下文已重新加载。你可以继续描述出差需求，例如「下周从北京去上海，3 天，预算 3000 元」，我会抽取槽位并做差标校验与供应商比价。'
  const tools = run?.tools || []

  const total = tools.length + 1
  yield { event: 'plan_update', data: { step: 1, total } }
  await sleep(120)

  let step = 1
  for (const tool of tools) {
    // 工具开始执行
    yield {
      event: 'tool',
      data: { name: tool.name, label: tool.label, status: 'RUNNING' },
    }
    await sleep(240 + Math.floor(Math.random() * 220))
    // 工具执行完成
    yield {
      event: 'tool',
      data: {
        name: tool.name,
        label: tool.label,
        status: 'SUCCESS',
        summary: tool.summary,
        durationMs: tool.durationMs,
      },
    }
    step += 1
    yield { event: 'plan_update', data: { step, total } }
    await sleep(80)
  }

  // 打字机：每片 24 字符，和真实后端切片大小一致
  const chunkSize = 24
  for (let i = 0; i < reply.length; i += chunkSize) {
    yield { event: 'token', data: { delta: reply.slice(i, i + chunkSize) } }
    await sleep(26)
  }

  yield { event: 'done', data: { runId: runId || 'r_mock', status: 'SUCCEEDED' } }
}

export default mockAgentStream