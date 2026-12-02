import { BASE_URL, USE_MOCK, getToken } from './request'

/* =====================================================================
 * Agent SSE 流式客户端
 * 后端：GET /api/v1/agent/sessions/{sid}/stream?runId=xxx
 * 事件仅 4 种：plan_update / token / done / error
 * 注意：浏览器 EventSource 不能带 Authorization 头，因此用 fetch + ReadableStream 手工解析
 * Mock 模式：走 src/mock/agentStream.js 模拟同样的 4 种事件（额外补充 tool 事件用于演示工具调用）
 * ===================================================================== */

/** 把后端返回的 streamUrl 解析成可直接 fetch 的地址 */
function resolveUrl(streamUrl, sessionId, runId) {
  let url = streamUrl
  if (!url) {
    url = `${BASE_URL}/agent/sessions/${sessionId}/stream${runId ? `?runId=${encodeURIComponent(runId)}` : ''}`
  } else if (!url.startsWith('http')) {
    // 后端 streamUrl 形如 /api/v1/agent/sessions/xxx/stream?runId=xx（已含前缀）
    url = url.startsWith('/api') ? url : `${BASE_URL}${url.startsWith('/') ? '' : '/'}${url}`
  }
  return url
}

/**
 * 发起一次流式回复
 * @param {object} opts
 * @param {string} opts.sessionId 会话 ID（可带 s_ 前缀）
 * @param {string} [opts.runId]
 * @param {string} [opts.streamUrl] 后端 send 接口返回的 streamUrl
 * @param {AbortSignal} [opts.signal] 用于"停止生成"
 * @param {(evt:{event:string,data:any})=>void} opts.onEvent 统一事件回调
 * @returns {Promise<void>} 流结束（done/error/中断）后 resolve
 */
export async function streamAgentReply(opts = {}) {
  const { sessionId, runId, streamUrl, signal, onEvent = () => {} } = opts

  if (USE_MOCK) {
    return streamMock({ sessionId, runId, signal, onEvent })
  }
  return streamReal({ sessionId, runId, streamUrl, signal, onEvent })
}

/* ------------------------------ 真实后端 ------------------------------ */
async function streamReal({ sessionId, runId, streamUrl, signal, onEvent }) {
  const url = resolveUrl(streamUrl, sessionId, runId)
  const token = getToken()

  const resp = await fetch(url, {
    method: 'GET',
    headers: {
      Accept: 'text/event-stream',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    signal,
  })

  if (!resp.ok) {
    throw new Error(`SSE 连接失败（HTTP ${resp.status}）`)
  }
  if (!resp.body) throw new Error('当前浏览器不支持流式响应')

  const reader = resp.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  while (true) {
    let chunk
    try {
      chunk = await reader.read()
    } catch (e) {
      if (signal?.aborted) return
      throw e
    }
    if (chunk.done) break

    buffer += decoder.decode(chunk.value, { stream: true })

    // SSE 以空行分隔事件块
    let idx
    while ((idx = buffer.search(/\r?\n\r?\n/)) >= 0) {
      const raw = buffer.slice(0, idx)
      buffer = buffer.slice(idx).replace(/^\r?\n\r?\n/, '')
      const parsed = parseFrame(raw)
      if (!parsed) continue
      onEvent(parsed)
      if (parsed.event === 'done' || parsed.event === 'error') {
        try {
          await reader.cancel()
        } catch (e) {
          /* ignore */
        }
        return
      }
    }
  }
}

/** 解析单个 SSE 事件块 */
function parseFrame(raw) {
  const lines = raw.split(/\r?\n/)
  let event = 'message'
  const dataLines = []
  for (const line of lines) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart())
  }
  if (!dataLines.length) return null
  const rawData = dataLines.join('\n')
  let data = rawData
  try {
    data = JSON.parse(rawData)
  } catch (e) {
    /* 非 JSON 数据按原文保留 */
  }
  return { event, data }
}

/* ------------------------------ Mock 模拟 ------------------------------ */
async function streamMock({ sessionId, runId, signal, onEvent }) {
  const { mockAgentStream } = await import('@/mock/agentStream')
  const iterator = mockAgentStream({ sessionId, runId })[Symbol.asyncIterator]()
  while (true) {
    if (signal?.aborted) return
    // eslint-disable-next-line no-await-in-loop
    const { value, done } = await iterator.next()
    if (done) return
    onEvent(value)
    if (value.event === 'done' || value.event === 'error') return
  }
}

export default streamAgentReply