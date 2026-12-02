/* 双模入口 / 草稿域 Mock 接口（对应 DraftController） */
import { MockError, clone, now, today } from '../helpers'
import { nextId } from '../db'

/** 城市词典：用于规则兜底抽取（无 LLM 时也能演示） */
const CITIES = [
  '北京', '上海', '广州', '深圳', '杭州', '成都', '武汉', '南京',
  '西安', '苏州', '重庆', '天津', '长沙', '青岛', '合肥', '郑州',
]

/** 从 schema 里取必填 key 与中文标签 */
function requiredInfo(schema) {
  const labels = {}
  ;(schema?.steps || []).forEach((step) => {
    ;(step.fields || []).forEach((f) => {
      labels[f.key] = f.label
    })
  })
  return { keys: schema?.requiredKeys || [], labels }
}

/** 草稿 -> 前端视图（slots 为 map：key -> {value,source,confidence,updatedAt}） */
function draftView(draft, db) {
  const schema = db.formSchemas[draft.scene]
  const { keys: requiredKeys, labels } = requiredInfo(schema)
  const slots = draft.slots || {}
  const filledKeys = Object.keys(slots).filter(
    (k) => slots[k] && slots[k].value !== null && slots[k].value !== undefined && slots[k].value !== '',
  )
  const missingKeys = requiredKeys.filter((k) => !filledKeys.includes(k))
  const lowConfidenceKeys = filledKeys.filter((k) => Number(slots[k].confidence ?? 1) < 0.75)
  return {
    draftId: draft.draftId,
    scene: draft.scene,
    mode: draft.mode,
    version: draft.version,
    status: draft.status,
    slots,
    filledKeys,
    missingKeys,
    missingLabels: missingKeys.map((k) => labels[k] || k),
    lowConfidenceKeys,
    conflicts: [],
    suggestions: [],
    expiresAt: draft.expiresAt,
    updatedAt: draft.updatedAt,
  }
}

/** 规则兜底抽取：城市 / 日期 / 天数 / 预算 / 事由 */
function ruleExtract(text) {
  const t = String(text || '')
  const out = {}

  // 1) 城市：优先匹配「从 X 到/去 Y」句式
  const route = t.match(/从\s*([\u4e00-\u9fa5]{2,4})\s*(?:到|去|飞|出发去)\s*([\u4e00-\u9fa5]{2,4})/)
  if (route) {
    out['trip.origin'] = { value: route[1], confidence: 0.92 }
    out['trip.destination'] = { value: route[2], confidence: 0.96 }
  } else {
    const hit = CITIES.filter((c) => t.includes(c))
    if (hit.length >= 2) {
      out['trip.origin'] = { value: hit[0], confidence: 0.86 }
      out['trip.destination'] = { value: hit[1], confidence: 0.9 }
    } else if (hit.length === 1) {
      out['trip.destination'] = { value: hit[0], confidence: 0.88 }
    }
  }

  // 2) 日期：明天 / 后天 / 下周（+ 天数）
  let startOffset = null
  if (/大后天/.test(t)) startOffset = 3
  else if (/后天/.test(t)) startOffset = 2
  else if (/明天/.test(t)) startOffset = 1
  else if (/下周/.test(t)) startOffset = 7
  else if (/本周|这周/.test(t)) startOffset = 2

  const dayMatch = t.match(/(\d{1,2})\s*天/)
  const days = dayMatch ? Number(dayMatch[1]) : null

  if (startOffset !== null) {
    const start = today(startOffset)
    out['trip.startDate'] = { value: start, confidence: 0.82 }
    if (days) out['trip.endDate'] = { value: today(startOffset + days - 1), confidence: 0.7 }
    else out['trip.endDate'] = { value: today(startOffset + 2), confidence: 0.58 }
  } else if (days) {
    // 只给了天数，默认 3 天后出发
    out['trip.startDate'] = { value: today(3), confidence: 0.6 }
    out['trip.endDate'] = { value: today(3 + days - 1), confidence: 0.55 }
  }

  // 3) 预算
  const budget = t.match(/预算\s*(\d+(?:\.\d+)?)\s*(?:元|块|¥)?/) || t.match(/(\d+(?:\.\d+)?)\s*元/)
  if (budget) out['trip.budgetAmount'] = { value: Number(budget[1]).toFixed(2), confidence: 0.95 }

  // 4) 事由：命中业务关键词时取整句，否则兜底「出差」（与后端行为一致）
  const purposeHit = t.match(/(客户|会议|培训|实施|拜访|评审|汇报|驻场|支持)[\u4e00-\u9fa5A-Za-z0-9]{0,10}/)
  if (purposeHit) out['trip.purpose'] = { value: purposeHit[0], confidence: 0.55 }
  else out['trip.purpose'] = { value: '出差', confidence: 0.5 }

  return out
}

export const routes = [
  {
    method: 'GET',
    path: '/employee/forms/:scene',
    handler: ({ params, db }) => {
      const schema = db.formSchemas[params.scene] || db.formSchemas.TRIP_APPLY
      return clone(schema)
    },
  },

  {
    method: 'POST',
    path: '/employee/drafts',
    handler: ({ body, user, db }) => {
      const scene = body.scene || 'TRIP_APPLY'
      const id = nextId('draft')
      const schema = db.formSchemas[scene] || db.formSchemas.TRIP_APPLY

      // 系统预填：币种
      const slots = {
        'trip.currency': { value: 'CNY', source: 'SYSTEM', confidence: 1.0, updatedAt: now() },
      }

      // 模板带入（预填槽位来自模板）
      if (body.templateId) {
        slots['trip.purpose'] = {
          value: '客户现场实施',
          source: 'TEMPLATE',
          confidence: 1.0,
          updatedAt: now(),
        }
        slots['trip.origin'] = { value: '北京', source: 'TEMPLATE', confidence: 1.0, updatedAt: now() }
        slots['trip.destination'] = {
          value: '上海',
          source: 'TEMPLATE',
          confidence: 1.0,
          updatedAt: now(),
        }
      }

      const draft = {
        draftId: id,
        scene,
        mode: body.mode || 'FORM',
        version: 0,
        status: 'ACTIVE',
        ownerPhone: user.phone,
        slots,
        createdAt: now(),
        updatedAt: now(),
        expiresAt: now(24 * 60),
      }
      db.drafts[id] = draft

      const view = draftView(draft, db)
      const prefilled = {}
      Object.keys(slots).forEach((k) => {
        prefilled[k] = slots[k]
      })
      return {
        draftId: id,
        version: draft.version,
        status: 'ACTIVE',
        expiresAt: draft.expiresAt,
        prefilled,
        missingKeys: view.missingKeys,
        scene,
        schemaVersion: schema.schemaVersion,
      }
    },
  },

  {
    method: 'GET',
    path: '/employee/drafts/:id',
    handler: ({ params, db }) => {
      const draft = db.drafts[params.id]
      if (!draft) throw new MockError(30006, '草稿不存在或已删除')
      if (draft.status === 'EXPIRED') throw new MockError(30024, '草稿已过期，请重新创建')
      return draftView(draft, db)
    },
  },

  {
    method: 'PATCH',
    path: '/employee/drafts/:id/slots',
    handler: ({ params, body, db }) => {
      const draft = db.drafts[params.id]
      if (!draft) throw new MockError(30006, '草稿不存在')
      if (draft.status !== 'ACTIVE') throw new MockError(30007, '草稿当前状态不允许编辑')
      const expected = body.expectedVersion
      if (expected !== undefined && expected !== null && Number(expected) !== draft.version) {
        throw new MockError(30023, '草稿已被其他操作修改，请刷新后重试')
      }

      const ts = now()
      ;(body.slots || []).forEach((s) => {
        if (!s || !s.key) return
        draft.slots[s.key] = {
          value: s.value,
          source: 'FORM', // 表单写入优先级最高，AI 不再覆盖
          confidence: 1.0,
          updatedAt: ts,
        }
      })
      ;(body.removeKeys || []).forEach((k) => {
        delete draft.slots[k]
      })

      draft.version += 1
      draft.updatedAt = ts
      const view = draftView(draft, db)
      return {
        version: draft.version,
        filledKeys: view.filledKeys,
        missingKeys: view.missingKeys,
        conflicts: [],
        warnings: [],
      }
    },
  },

  {
    method: 'POST',
    path: '/employee/drafts/:id/extract',
    handler: ({ params, body, db }) => {
      const draft = db.drafts[params.id]
      if (!draft) throw new MockError(30006, '草稿不存在')
      const text = String(body.text || '').trim()
      if (!text) throw new MockError(20002, '请输入要抽取的自然语言描述')

      const strategy = body.mergeStrategy || 'FILL_ONLY'
      const extracted = ruleExtract(text)
      const ts = now()
      const written = {}

      Object.keys(extracted).forEach((key) => {
        const current = draft.slots[key]
        const hasValue = current && current.value !== null && current.value !== undefined && current.value !== ''
        // FILL_ONLY：不覆盖已由表单确认的槽位（source=FORM）
        if (strategy === 'FILL_ONLY' && hasValue && current.source === 'FORM') return

        const item = {
          value: extracted[key].value,
          source: 'CHAT',
          confidence: extracted[key].confidence,
          updatedAt: ts,
        }
        draft.slots[key] = item
        written[key] = item
      })

      draft.version += 1
      draft.updatedAt = ts

      const view = draftView(draft, db)
      return {
        version: draft.version,
        slots: written,
        filledKeys: view.filledKeys,
        missingKeys: view.missingKeys,
        missingLabels: view.missingLabels,
        lowConfidenceKeys: view.lowConfidenceKeys,
        // 置信度 < 0.9 且来自对话：需要用户二次确认
        needConfirmKeys: view.filledKeys.filter(
          (k) => draft.slots[k].source === 'CHAT' && Number(draft.slots[k].confidence) < 0.9,
        ),
        conflicts: [],
        citations: [],
      }
    },
  },

  {
    method: 'POST',
    path: '/employee/drafts/:id/commit',
    handler: ({ params, body, db, user }) => {
      const draft = db.drafts[params.id]
      if (!draft) throw new MockError(30006, '草稿不存在')
      if (draft.status === 'COMMITTED') {
        return {
          bizType: 'TRIP',
          bizId: draft.committedTripId || null,
          idempotentReplay: true,
        }
      }
      if (draft.status !== 'ACTIVE') throw new MockError(30007, '草稿当前状态不允许提交')

      const expected = body.expectedVersion
      if (expected !== undefined && expected !== null && Number(expected) !== draft.version) {
        throw new MockError(30023, '草稿已变更，请刷新后重试')
      }

      const view = draftView(draft, db)
      if (view.missingKeys.length > 0) {
        throw new MockError(20001, `缺少必填字段：${view.missingLabels.join('、')}`)
      }
      if (view.lowConfidenceKeys.length > 0 && !body.confirmLowConfidence) {
        throw new MockError(30025, `存在低置信度字段待确认：${view.lowConfidenceKeys.join('、')}`)
      }

      // 组装差旅单（写入 db.trips，由差旅域负责展示）
      db.trips = db.trips || []
      const tripId = nextId('trip')
      const seq = String(tripId).slice(-4).padStart(4, '0')
      const tripNo = `TR${today().replace(/-/g, '')}${seq}`
      const val = (k) => (draft.slots[k] ? draft.slots[k].value : null)
      const trip = {
        tripId,
        tripNo,
        purpose: val('trip.purpose'),
        tripType: 'DOMESTIC',
        origin: val('trip.origin'),
        destination: val('trip.destination'),
        cityLevel: 'TIER_1',
        startDate: val('trip.startDate'),
        endDate: val('trip.endDate'),
        budgetAmount: val('trip.budgetAmount') || '0.00',
        currency: val('trip.currency') || 'CNY',
        status: 'DRAFT',
        totalAmount: '0.00',
        confirmedAt: null,
        planCardVersion: 1,
        overLimitReason: null,
        segments: val('trip.segments') || [],
        ownerPhone: user.phone,
        createdAt: now(),
      }
      db.trips.unshift(trip)

      draft.status = 'COMMITTED'
      draft.committedTripId = tripId
      draft.updatedAt = now()

      return {
        tripId,
        tripNo,
        status: 'DRAFT',
        bizType: 'TRIP',
        bizId: tripId,
        nextAction: 'CONFIRM_PLAN_CARD',
      }
    },
  },

  {
    method: 'DELETE',
    path: '/employee/drafts/:id',
    handler: ({ params, db }) => {
      const draft = db.drafts[params.id]
      if (draft) draft.status = 'DISCARDED'
      return null
    },
  },
]

export default routes