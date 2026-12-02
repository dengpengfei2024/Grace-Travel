/* =====================================================================
 * 行程模板 Mock 接口（对应后端 TripController + TripService 模板部分）
 * 契约：GET/POST /employee/trip-templates、PUT/DELETE /{id}、
 *       POST /{id}/apply、POST /from-trip/{tripId}
 * 说明：
 * 1) templateView 契约字段 = templateId / name / visibility / usageCount / payload；
 *    ownerId / ownerName / updatedAt / segments / slots 为列表展示的 Mock 扩展字段。
 * 2) 写操作归属校验与后端一致：仅拥有者或 TENANT_ADMIN 可改/删。
 * ===================================================================== */
import { MockError, clone, now, paginate, today } from '../helpers'

const MAX_NAME_LEN = 30
const VISIBILITY = ['PRIVATE', 'DEPT', 'PUBLIC']
const SEGMENT_TYPES = ['FLIGHT', 'HOTEL', 'CAR', 'TRAIN']
/** 模板支持的预填槽位（与草稿 slot key 同构） */
const SLOT_KEYS = ['trip.purpose', 'trip.destination']

/** 校验模板名称：必填、≤30 字 */
function sanitizeName(raw) {
  const name = String(raw ?? '').trim()
  if (!name) throw new MockError(20001, '模板名称不能为空')
  if (name.length > MAX_NAME_LEN) throw new MockError(20001, `模板名称不能超过 ${MAX_NAME_LEN} 个字符`)
  return name
}

/** 校验可见性枚举 */
function sanitizeVisibility(raw) {
  const visibility = String(raw || 'PRIVATE').toUpperCase()
  if (!VISIBILITY.includes(visibility)) throw new MockError(20001, '可见性只能是 PRIVATE / DEPT / PUBLIC')
  return visibility
}

/** 只保留已知槽位且值非空 */
function sanitizeSlots(raw) {
  const slots = {}
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return slots
  SLOT_KEYS.forEach((key) => {
    const value = String(raw[key] ?? '').trim()
    if (value) slots[key] = value
  })
  return slots
}

/** 行程段规范化：过滤空行，金额统一两位小数字符串 */
function sanitizeSegments(raw) {
  if (!Array.isArray(raw)) return []
  return raw
    .map((item) => {
      const row = item && typeof item === 'object' ? item : {}
      const type = SEGMENT_TYPES.includes(row.type) ? row.type : 'FLIGHT'
      const from = String(row.from ?? '').trim()
      if (!from) return null
      const amount = Number(row.amount)
      return {
        type,
        from,
        to: String(row.to ?? '').trim(),
        date: String(row.date ?? '').trim(),
        amount: Number.isFinite(amount) ? amount.toFixed(2) : '0.00',
      }
    })
    .filter(Boolean)
}

/**
 * 组装模板 payload / slots / segments
 * @param {object} body 请求体
 * @param {object} [base] 编辑场景的旧模板（用于字段缺省时兜底）
 */
function buildTemplateBody(body = {}, base = {}) {
  const payload = { ...(base.payload || {}), ...(body.payload || {}) }
  const slots = body.slots === undefined ? clone(base.slots || {}) : sanitizeSlots(body.slots)
  Object.entries(payload).forEach(([key, value]) => {
    if (value === undefined || value === null) delete payload[key]
  })
  // 槽位值并入 payload（与草稿 slot key 同构），取消勾选的槽位同步移除
  Object.entries(slots).forEach(([key, value]) => {
    payload[key] = value
  })
  SLOT_KEYS.forEach((key) => {
    if (!slots[key]) delete payload[key]
  })

  const segments = body.segments === undefined ? clone(base.segments || []) : sanitizeSegments(body.segments)
  payload['trip.segments'] = segments

  // 补全列表摘要所需字段（真实后端由差旅数据/表单提供）
  if (!payload['trip.origin'] && segments[0]?.from) payload['trip.origin'] = segments[0].from
  if (!payload['trip.destination']) {
    const hotel = segments.find((item) => item.type === 'HOTEL' && item.from)
    payload['trip.destination'] = segments[0]?.to || hotel?.from || slots['trip.destination'] || ''
  }
  if (!payload['trip.startDate'] && segments[0]?.date) payload['trip.startDate'] = segments[0].date
  if (!payload['trip.endDate']) {
    const dates = segments
      .map((item) => item.date)
      .filter(Boolean)
      .sort()
    payload['trip.endDate'] = dates[dates.length - 1] || payload['trip.startDate'] || ''
  }
  return { payload, slots, segments }
}

/** 下一个模板 ID（模板不在 db.__seq 计数器里，按现有最大 ID 递增） */
function nextTemplateId(db) {
  const max = (db.tripTemplates || []).reduce((acc, item) => Math.max(acc, Number(item.templateId) || 0), 0)
  return max + 1
}

/** 按 ID 查找模板 */
function findTemplate(db, id) {
  return (db.tripTemplates || []).find((item) => String(item.templateId) === String(id))
}

/** 归属校验：仅拥有者 / 租户管理员可编辑（与后端 TripService 一致） */
function requireEditable(template, user) {
  if (!template) throw new MockError(20001, '模板不存在')
  const isOwner = template.ownerId === user.id
  const isAdmin = user.role === 'TENANT_ADMIN'
  if (!isOwner && !isAdmin) throw new MockError(10003, '只能修改或删除自己的模板')
}

export const routes = [
  {
    /* 查询模板列表：scope = MINE / PUBLIC / 其它=全部；按使用次数倒序（与后端一致） */
    method: 'GET',
    path: '/employee/trip-templates',
    handler: ({ query, user, db }) => {
      const scope = String(query.scope || 'MINE').toUpperCase()
      let list = [...(db.tripTemplates || [])]
      if (scope === 'MINE') {
        list = list.filter((item) => item.ownerId === user.id)
      } else if (scope === 'PUBLIC') {
        list = list.filter((item) => item.visibility === 'PUBLIC')
      }
      list.sort(
        (a, b) =>
          (Number(b.usageCount) || 0) - (Number(a.usageCount) || 0) ||
          String(b.updatedAt).localeCompare(String(a.updatedAt)),
      )
      return paginate(list.map(clone), query)
    },
  },
  {
    /* 新建模板：name 必填 ≤30；payload 可带预填槽位，segments / slots 为本 Mock 扩展入参 */
    method: 'POST',
    path: '/employee/trip-templates',
    handler: ({ body, user, db }) => {
      const built = buildTemplateBody(body)
      const timestamp = now()
      const template = {
        templateId: nextTemplateId(db),
        name: sanitizeName(body.name),
        visibility: sanitizeVisibility(body.visibility),
        usageCount: 0,
        ownerId: user.id,
        ownerName: user.name,
        updatedAt: timestamp,
        createdAt: timestamp,
        payload: built.payload,
        segments: built.segments,
        slots: built.slots,
      }
      db.tripTemplates.push(template)
      return clone(template)
    },
  },
  {
    /* 更新模板：name / payload / visibility 均可选；仅拥有者或管理员可改 */
    method: 'PUT',
    path: '/employee/trip-templates/:id',
    handler: ({ params, body, user, db }) => {
      const template = findTemplate(db, params.id)
      requireEditable(template, user)
      const built = buildTemplateBody(body, template)
      template.name = body.name === undefined ? template.name : sanitizeName(body.name)
      template.visibility = body.visibility === undefined ? template.visibility : sanitizeVisibility(body.visibility)
      template.payload = built.payload
      template.segments = built.segments
      template.slots = built.slots
      template.updatedAt = now()
      return clone(template)
    },
  },
  {
    /* 删除模板：不存在时按后端语义静默返回 null；仅拥有者或管理员可删 */
    method: 'DELETE',
    path: '/employee/trip-templates/:id',
    handler: ({ params, user, db }) => {
      const index = (db.tripTemplates || []).findIndex((item) => String(item.templateId) === String(params.id))
      if (index < 0) return null
      requireEditable(db.tripTemplates[index], user)
      db.tripTemplates.splice(index, 1)
      return null
    },
  },
  {
    /* 应用模板：使用次数 +1；Mock 直接返回 draftId 供前端跳转草稿页 */
    method: 'POST',
    path: '/employee/trip-templates/:id/apply',
    handler: ({ params, db }) => {
      const template = findTemplate(db, params.id)
      if (!template) throw new MockError(20001, '模板不存在')
      template.usageCount = (Number(template.usageCount) || 0) + 1
      template.lastUsedAt = now()
      return {
        // 任务约定：Mock 返回 draftId + scene，前端据此跳 /drafts/{draftId}
        // 真实后端 apply 只返回 { templateId, name, prefilled }，由前端再调 POST /employee/drafts 创建草稿
        draftId: 7001,
        scene: 'TRIP_APPLY',
        templateId: template.templateId,
        name: template.name,
        prefilled: clone(template.slots || {}),
      }
    },
  },
  {
    /* 从差旅保存为模板：Mock 未接入差旅库，按 tripId 生成示例模板（真实后端取该差旅目的地/城市等级/行程段） */
    method: 'POST',
    path: '/employee/trip-templates/from-trip/:tripId',
    handler: ({ params, user, db }) => {
      const tripId = Number(params.tripId)
      if (!Number.isInteger(tripId) || tripId <= 0) throw new MockError(20001, 'tripId 参数不合法')

      // 幂等：同一差旅重复保存时返回已生成的模板，避免列表里堆重复项
      const exists = (db.tripTemplates || []).find((item) => item.sourceTripId === tripId)
      if (exists) return clone(exists)

      const segments = [
        { type: 'FLIGHT', from: '北京', to: '上海', date: today(4), amount: '1280.00' },
        { type: 'HOTEL', from: '上海', to: '上海', date: today(4), amount: '1800.00' },
      ]
      const built = buildTemplateBody({
        segments,
        slots: { 'trip.purpose': '客户现场实施', 'trip.destination': '上海' },
      })
      const timestamp = now()
      const template = {
        templateId: nextTemplateId(db),
        name: `差旅 ${tripId} 的行程模板`,
        visibility: 'PRIVATE',
        usageCount: 0,
        ownerId: user.id,
        ownerName: user.name,
        updatedAt: timestamp,
        createdAt: timestamp,
        sourceTripId: tripId,
        payload: built.payload,
        segments: built.segments,
        slots: built.slots,
      }
      db.tripTemplates.unshift(template)
      return clone(template)
    },
  },
]

export default routes