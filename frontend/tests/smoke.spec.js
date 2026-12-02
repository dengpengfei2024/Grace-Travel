/**
 * Mock 全链路冒烟测试
 * 目的：不启动浏览器、不依赖真实后端，验证「接口契约 + mock 行为 + Pinia store」是否自洽
 * 运行：pnpm test
 */
import { beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { mockDispatch } from '@/mock'
import { resetDb } from '@/mock/db'
import { useAuthStore } from '@/stores/auth'

const TOKEN = 'mock.13800000004.1'
const AUTH = { Authorization: `Bearer ${TOKEN}` }

/** 便捷调用：返回 data，code !== 0 直接抛错便于定位 */
async function call(method, url, body, headers = AUTH, params) {
  const res = await mockDispatch({ url, method, data: body, headers, params })
  if (res.code !== 0) {
    throw new Error(`[${method} ${url}] code=${res.code} message=${res.message}`)
  }
  return res.data
}

describe('认证链路', () => {
  beforeEach(() => resetDb())

  it('发送验证码 -> 登录 -> 获取当前用户', async () => {
    const sms = await call('POST', '/auth/sms-code', { phone: '13800000004' }, {}, {})
    expect(sms.mockCode).toBe('123456')

    const login = await call('POST', '/auth/login', { phone: '13800000004', code: '123456' }, {}, {})
    expect(login.accessToken).toContain('mock.13800000004')
    expect(login.user.role).toBe('EMPLOYEE')

    const me = await call('GET', '/auth/me', undefined, {
      Authorization: `Bearer ${login.accessToken}`,
    })
    expect(me.phone).toBe('13800000004')
    expect(Array.isArray(me.permissions)).toBe(true)
  })

  it('未登录访问受保护接口返回 10001', async () => {
    const res = await mockDispatch({ url: '/auth/me', method: 'GET', headers: {} })
    expect(res.code).toBe(10001)
  })

  it('验证码错误 / 60 秒限频有明确业务码', async () => {
    await call('POST', '/auth/sms-code', { phone: '13800000003' }, {}, {})
    const second = await mockDispatch({
      url: '/auth/sms-code',
      method: 'POST',
      data: { phone: '13800000003' },
    })
    expect(second.code).toBe(30022)
  })
})

describe('双模同源草稿链路', () => {
  beforeEach(() => resetDb())

  it('创建 -> 抽取 -> 表单写入 -> 提交 生成差旅单', async () => {
    // 1) 创建草稿（系统预填币种）
    const created = await call('POST', '/employee/drafts', { scene: 'TRIP_APPLY', mode: 'FORM' })
    expect(created.draftId).toBeGreaterThan(0)
    expect(created.prefilled['trip.currency'].source).toBe('SYSTEM')

    // 2) 对话抽取槽位（source=CHAT，带 confidence）
    const extracted = await call('POST', `/employee/drafts/${created.draftId}/extract`, {
      text: '下周从北京去上海，3 天，预算 3000 元，客户现场实施',
    })
    expect(extracted.version).toBeGreaterThan(created.version)
    expect(Object.keys(extracted.slots).length).toBeGreaterThan(0)
    expect(extracted.slots['trip.destination'].source).toBe('CHAT')
    expect(extracted.slots['trip.destination'].value).toBe('上海')

    // 3) 表单写入：source=FORM、confidence=1.0，且 AI 不再覆盖
    const detail = await call('GET', `/employee/drafts/${created.draftId}`)
    const patched = await call('PATCH', `/employee/drafts/${created.draftId}/slots`, {
      expectedVersion: detail.version,
      slots: [{ key: 'trip.purpose', value: '客户现场实施（确认版）' }],
    })
    expect(patched.version).toBeGreaterThan(detail.version)
    expect(patched.missingKeys.length).toBe(0)

    // 4) 提交：生成行程单，返回 nextAction
    const latest = await call('GET', `/employee/drafts/${created.draftId}`)
    const committed = await call('POST', `/employee/drafts/${created.draftId}/commit`, {
      expectedVersion: latest.version,
      target: 'TRIP',
      confirmLowConfidence: true,
    })
    expect(committed.bizType).toBe('TRIP')
    expect(committed.tripId).toBeGreaterThan(0)
    expect(committed.nextAction).toBe('CONFIRM_PLAN_CARD')

    // 5) 幂等：重复提交返回 idempotentReplay
    const replay = await call('POST', `/employee/drafts/${created.draftId}/commit`, {
      target: 'TRIP',
    })
    expect(replay.idempotentReplay).toBe(true)
  })

  it('版本号不匹配时返回 30023（乐观锁）', async () => {
    const created = await call('POST', '/employee/drafts', { scene: 'TRIP_APPLY' })
    const res = await mockDispatch({
      url: `/employee/drafts/${created.draftId}/slots`,
      method: 'PATCH',
      data: { expectedVersion: 999, slots: [{ key: 'trip.purpose', value: 'x' }] },
      headers: AUTH,
    })
    expect(res.code).toBe(30023)
  })

  it('缺少必填字段提交返回 20001', async () => {
    const created = await call('POST', '/employee/drafts', { scene: 'TRIP_APPLY' })
    const res = await mockDispatch({
      url: `/employee/drafts/${created.draftId}/commit`,
      method: 'POST',
      data: { target: 'TRIP', confirmLowConfidence: true },
      headers: AUTH,
    })
    expect(res.code).toBe(20001)
    expect(res.message).toContain('缺少必填字段')
  })
})

describe('Agent SSE 链路', () => {
  beforeEach(() => resetDb())

  it('创建会话 -> 发送消息 -> 消息列表 -> SSE 事件序列', async () => {
    const session = await call('POST', '/agent/sessions', { scene: 'TRIP_PLAN' })
    expect(session.sessionId.startsWith('s_')).toBe(true)

    const sent = await call('POST', `/agent/sessions/${session.sessionId}/messages`, {
      content: '下周从北京去上海，3 天，预算 3000 元',
    })
    expect(sent.runId).toBeTruthy()
    expect(sent.streamUrl).toContain('/stream')

    const messages = await call('GET', `/agent/sessions/${session.sessionId}/messages`, undefined, AUTH, {
      page: 1,
      size: 20,
    })
    expect(messages.list.length).toBe(2)
    expect(messages.list[0].role).toBe('USER')
    expect(messages.list[1].role).toBe('ASSISTANT')

    // SSE：用 mock 生成器逐个消费事件
    const { mockAgentStream } = await import('@/mock/agentStream')
    const events = []
    for await (const evt of mockAgentStream({ sessionId: session.sessionId, runId: sent.runId })) {
      events.push(evt)
    }
    const names = events.map((e) => e.event)
    expect(names[0]).toBe('plan_update')
    expect(names).toContain('token')
    expect(names).toContain('tool')
    expect(names[names.length - 1]).toBe('done')

    const text = events
      .filter((e) => e.event === 'token')
      .map((e) => e.data.delta)
      .join('')
    expect(text).toContain('上海')
  })
})

describe('跨业务域接口可用性', () => {
  beforeEach(() => resetDb())

  const cases = [
    ['GET', '/employee/trips', { page: 1, size: 10 }],
    ['GET', '/employee/trip-templates', {}],
    ['GET', '/employee/approvals', { page: 1, size: 10 }],
    ['GET', '/expenses/reports', { page: 1, size: 10 }],
    ['GET', '/employee/expenses/missing-invoices', { tripId: 5001 }],
    ['GET', '/ops/metrics', {}],
    ['GET', '/ops/providers', {}],
    ['GET', '/ops/reconciliation', {}],
    ['GET', '/admin/policies/rules', {}],
  ]

  it.each(cases)('%s %s 返回 code=0', async (method, url, params) => {
    const data = await call(method, url, undefined, AUTH, params)
    expect(data).toBeTruthy()
  })
})

describe('Pinia 鉴权 store', () => {
  beforeAll(() => {
    setActivePinia(createPinia())
  })

  it('登录后写入 token 与用户信息', async () => {
    resetDb()
    const auth = useAuthStore()
    await call('POST', '/auth/sms-code', { phone: '13800000004' }, {}, {})
    await auth.login('13800000004', '123456')
    expect(auth.isLogged).toBe(true)
    expect(auth.userName).toBe('张三')
    expect(auth.hasRole(['EMPLOYEE'])).toBe(true)
    expect(auth.hasRole(['TENANT_ADMIN'])).toBe(false)
    auth.reset()
    expect(auth.isLogged).toBe(false)
  })
})