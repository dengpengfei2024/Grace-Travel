/* Agent 会话 Mock 接口（对应 ChatController） */
import { MockError, now } from '../helpers'
import { newSessionId, newMessageId, newRunId, sessionExpireAt } from '../seed/agent'

/** 去掉 s_ 前缀，统一用数字 id 访问 */
function sidOf(raw) {
  return String(raw || '').replace(/^s_/, '')
}

/** 按场景生成"大模型回复"（Mock 文案，保持像真实业务回答） */
function buildReply(scene, content, db) {
  const text = String(content || '')
  const cityHit = ['北京', '上海', '广州', '深圳', '杭州', '成都', '武汉', '南京'].filter((c) =>
    text.includes(c),
  )
  const dest = cityHit[cityHit.length - 1] || '上海'
  const origin = cityHit.length >= 2 ? cityHit[0] : '北京'
  const budget = (text.match(/预算\s*(\d+)/) || [])[1] || '3000'

  if (scene === 'POLICY_QA') {
    return (
      `根据《差旅费用管理办法（2026 版）》，${dest}属于一线城市：\n\n` +
      `1. 住宿：一线城市标准 600 元/晚，超标部分不予报销，确需超标需部门经理 + 财务双重审批。\n` +
      `2. 机票：经济舱凭票据实报销；单程超过 2000 元需事前审批，公务舱/头等舱原则上不报销。\n` +
      `3. 餐补：一线城市 100 元/天，按实际出差天数计算，不需要发票。\n` +
      `4. 市内交通：200 元/天以内据实报销。\n\n` +
      `以上结论来自制度条款（第 1 版，第 2 页第 3 段），如需查看原文可在右侧「引用条款」查看。`
    )
  }

  if (scene === 'EXPENSE') {
    return (
      `我核对了你这次的报销单：${origin} → ${dest} 差旅，预算 ${budget} 元。\n\n` +
      `发现的票据问题：\n` +
      `· 住宿费 2 晚共 1,600 元，其中超出 600 元/晚标准 400 元，超标部分需补充说明；\n` +
      `· 11 月 25 日餐饮发票重复上传（发票号尾号 8821），已自动去重；\n` +
      `· 市内交通 1 张发票缺失，需要补票。\n\n` +
      `建议：先补齐缺失发票，再填写超标说明，这样提交后不会被财务退回。`
    )
  }

  // TRIP_PLAN
  return (
    `我从你的描述里抽到了这些信息：\n` +
    `· 出发地：${origin}\n· 目的地：${dest}\n· 预算：${budget} 元\n\n` +
    `接下来我会做三件事：\n` +
    `1. 按差标校验：${dest}为一线城市，住宿标准 600 元/晚，机票经济舱单程超 2000 元需事前审批；\n` +
    `2. 调 3 家供应商比价（含航司直连/聚合平台/协议价），返回可比价格；\n` +
    `3. 把抽取结果回填到左侧表单槽位，低置信度字段会标注让你确认。\n\n` +
    `提示：抽到的日期如果只说了「下周」，建议你在表单里确认具体出发/返回日期，避免差标按错误天数计算。`
  )
}

/** 工具调用计划（用于 SSE 期间展示"工具执行过程"） */
function buildTools(scene) {
  if (scene === 'POLICY_QA') {
    return [
      { name: 'policy_retrieve', label: '制度检索', summary: '命中 3 条制度条款（住宿/机票/餐补）', durationMs: 420 },
      { name: 'citation_pick', label: '条款引用', summary: '选取第 1 版 第 2 页 第 3 段', durationMs: 180 },
    ]
  }
  if (scene === 'EXPENSE') {
    return [
      { name: 'invoice_scan', label: '发票识别', summary: '识别 6 张发票，重复 1 张', durationMs: 760 },
      { name: 'missing_check', label: '缺票校验', summary: '发现 1 项缺票（市内交通）', durationMs: 240 },
    ]
  }
  return [
    { name: 'slot_extract', label: '槽位抽取', summary: '抽取 5 个槽位（confidence 0.62~0.96）', durationMs: 540 },
    { name: 'policy_check', label: '差标校验', summary: '住宿 600/晚、机票 2000 需审批', durationMs: 320 },
    { name: 'supplier_search', label: '多供应商比价', summary: '3 家供应商返回 98 条报价，最低 ¥1,280', durationMs: 2380 },
    { name: 'plan_card_build', label: '生成行程卡片', summary: '聚合报价/合规/预算，生成 plan-card v1', durationMs: 210 },
  ]
}

export const routes = [
  {
    method: 'POST',
    path: '/agent/sessions',
    handler: ({ body, user, db }) => {
      const { id, sessionId } = newSessionId(db)
      const scene = body.scene || 'TRIP_PLAN'
      const session = {
        id,
        sessionId,
        scene,
        tripId: body.tripId || null,
        status: 'ACTIVE',
        ownerPhone: user.phone,
        snapshotVersion: 0,
        createdAt: now(),
        expiresAt: sessionExpireAt(),
      }
      db.agentSessions[String(id)] = session
      db.agentMessages[String(id)] = []
      return {
        sessionId,
        id,
        scene,
        status: 'ACTIVE',
        expiresAt: session.expiresAt,
      }
    },
  },

  {
    method: 'GET',
    path: '/agent/sessions/:sid',
    handler: ({ params, db }) => {
      const session = db.agentSessions[sidOf(params.sid)]
      if (!session) throw new MockError(30010, '会话不存在或已关闭')
      return {
        sessionId: session.sessionId,
        scene: session.scene,
        status: session.status,
        tripId: session.tripId,
        snapshotVersion: session.snapshotVersion,
        slots: {},
        expiresAt: session.expiresAt,
      }
    },
  },

  {
    method: 'DELETE',
    path: '/agent/sessions/:sid',
    handler: ({ params, db }) => {
      const session = db.agentSessions[sidOf(params.sid)]
      if (session) session.status = 'CLOSED'
      return null
    },
  },

  {
    method: 'POST',
    path: '/agent/sessions/:sid/messages',
    handler: ({ params, body, db }) => {
      const sid = sidOf(params.sid)
      const session = db.agentSessions[sid]
      if (!session) throw new MockError(30010, '会话不存在，请重新创建会话')
      if (session.status !== 'ACTIVE') throw new MockError(30010, '会话已关闭，请新建会话')
      const content = String(body.content || '').trim()
      if (!content) throw new MockError(20002, '消息内容不能为空')

      const messages = db.agentMessages[sid] || (db.agentMessages[sid] = [])
      const userMsgId = newMessageId(db)
      messages.push({
        messageId: userMsgId,
        role: 'USER',
        content,
        toolCalls: [],
        runId: null,
        createdAt: now(),
      })

      // 同步生成回复（与后端一致：接口返回时回复已生成，SSE 只做打字机回放）
      const runId = newRunId(db)
      const reply = buildReply(session.scene, content, db)
      const tools = buildTools(session.scene)
      db.agentRuns[runId] = { runId, reply, tools, status: 'SUCCEEDED', scene: session.scene }

      messages.push({
        messageId: newMessageId(db),
        role: 'ASSISTANT',
        content: reply,
        toolCalls: tools.map((t) => ({ name: t.name, label: t.label, status: 'SUCCESS', summary: t.summary })),
        runId,
        createdAt: now(),
      })
      session.snapshotVersion += 1

      return {
        messageId: userMsgId,
        runId,
        status: 'SUCCEEDED',
        streamUrl: `/api/v1/agent/sessions/${session.sessionId}/stream?runId=${runId}`,
      }
    },
  },

  {
    method: 'GET',
    path: '/agent/sessions/:sid/messages',
    handler: ({ params, query, db }) => {
      const sid = sidOf(params.sid)
      const all = db.agentMessages[sid] || []
      const page = Number(query.page || 1)
      const size = Number(query.size || 50)
      const start = (page - 1) * size
      return {
        list: all.slice(start, start + size),
        total: all.length,
        page,
        size,
      }
    },
  },

  {
    method: 'POST',
    path: '/agent/sessions/:sid/cancel',
    handler: () => ({ runId: null, status: 'CANCELLED' }),
  },

  {
    method: 'POST',
    path: '/agent/sessions/:sid/resume',
    handler: ({ params, db }) => {
      const sid = sidOf(params.sid)
      const session = db.agentSessions[sid]
      return {
        sessionId: session?.sessionId || `s_${sid}`,
        snapshotVersion: session?.snapshotVersion || 0,
        restoredAt: now(),
        pendingToolCalls: [],
        context: { slots: {}, recentMessages: (db.agentMessages[sid] || []).length },
        status: session?.status || 'ACTIVE',
      }
    },
  },
]

export default routes