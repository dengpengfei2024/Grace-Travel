/* =====================================================================
 * 差旅域 Mock 接口：/employee/trips/*
 * 覆盖：列表 / 详情 / 新建 / 更新 / 提交 / 取消 / plan-card / confirm / bookings
 * 业务错误统一 throw MockError(code, msg)，由 mock 引擎转成 { code, message }
 * ===================================================================== */
import { MockError, clone, now, today, paginate } from '../helpers'
import { nextId } from '../db'
import { buildItinerary } from '../seed/trip'

/** 契约里的时间字段带 T（如 2026-11-20T19:31:02.335），mock 统一用同风格 */
function stamp() {
  return now().replace(' ', 'T')
}

/** 金额统一两位小数字符串 */
function money(v) {
  const n = Number(v)
  return (Number.isNaN(n) ? 0 : n).toFixed(2)
}

/** 供应商编码 -> 中文名（与 utils/status.js 的 supplier 字典一致） */
const SUPPLIER_NAMES = {
  SUP_A: '航司直连',
  SUP_B: '聚合平台',
  SUP_C: '协议价',
  SUP_DUFFEL: 'Duffel',
  SUP_AMADEUS: 'Amadeus',
}

function findTrip(db, id) {
  const trip = (db.trips || []).find((t) => String(t.tripId) === String(id))
  if (!trip) throw new MockError(404, '差旅不存在或无权访问')
  return trip
}

/** 列表项 view：去掉详情页才需要的聚合数据 */
function tripView(trip) {
  const view = clone(trip)
  delete view.approvals
  delete view.bookings
  delete view.reports
  return view
}

function dayCount(start, end) {
  const s = new Date(String(start || '').replace(/-/g, '/'))
  const e = new Date(String(end || '').replace(/-/g, '/'))
  if (Number.isNaN(s.getTime()) || Number.isNaN(e.getTime())) return 1
  return Math.max(1, Math.round((e - s) / 86400000) + 1)
}

/** plan-card.summary（契约字段）：出行概要 */
function buildSummary(trip) {
  return {
    origin: trip.origin || '',
    destination: trip.destination || '',
    cityLevel: trip.cityLevel || 'OTHER',
    startDate: trip.startDate || '',
    endDate: trip.endDate || '',
    days: dayCount(trip.startDate, trip.endDate),
    purpose: trip.purpose || '',
  }
}

/** 部门预算默认值（未配置种子卡片时兜底，保证页面不白屏） */
function buildBudget(trip, user) {
  const quota = 50000
  const used = 30000
  const estimated = Number(trip.totalAmount || 0)
  const usageRate = Math.min(100, Math.round(((used + estimated) / quota) * 100))
  return {
    budget: money(quota),
    used: money(used),
    remaining: money(quota - used),
    afterThisTrip: money(quota - used - estimated),
    deptId: trip.deptId || user?.deptId || 30,
    deptName: trip.deptName || user?.deptName || '研发一部',
    quota: money(quota),
    estimated: money(estimated),
    usageRate,
  }
}

/** 根据差旅状态推导可执行动作（契约 actions[].enabled / requiresOpinion） */
function buildActions(trip, card) {
  const confirmed = !!trip.confirmedAt
  const overLimit = ['OVER_LIMIT', 'NEED_APPROVAL'].includes(card?.compliance?.result)
  const canConfirm = trip.status === 'APPROVED' && !confirmed
  const editable = trip.status === 'DRAFT'
  const submittable = trip.status === 'DRAFT' && confirmed
  return [
    {
      action: 'CONFIRM',
      label: confirmed ? '已确认' : '确认行程',
      enabled: canConfirm,
      requiresOpinion: overLimit,
    },
    { action: 'EDIT', label: '编辑行程', enabled: editable, requiresOpinion: false },
    {
      action: 'SUBMIT',
      label: '提交审批',
      enabled: submittable,
      requiresOpinion: false,
      reason: submittable ? null : confirmed ? '当前状态不可提交' : '需先确认行程卡片',
    },
  ]
}

/** 行程段 -> 比价报价（无种子卡片时兜底展示） */
function buildOffers(trip) {
  const items = (trip.segments || [])
    .filter((seg) => seg.quoteId)
    .map((seg) => {
      const productType = seg.type === 'HOTEL' ? 'HOTEL' : seg.type === 'CAR' ? 'CAR' : 'FLIGHT'
      return {
        quoteId: seg.quoteId,
        supplier: seg.supplier || 'SUP_A',
        supplierName: SUPPLIER_NAMES[seg.supplier] || '航司直连',
        supplierStatus: 'OK',
        productType,
        flightNo: seg.flightNo || undefined,
        hotelName: seg.hotelName || undefined,
        airline: seg.airline || undefined,
        cabin: seg.cabin || undefined,
        departTime: seg.startTime || undefined,
        arriveTime: seg.endTime || undefined,
        durationMinutes: seg.durationMinutes || undefined,
        price: money(seg.amount || seg.price),
        currency: seg.currency || 'CNY',
        comparablePrice: money(seg.amount || seg.price),
        baggage: seg.cabin ? '20kg 托运' : undefined,
        refundable: true,
        policyPass: true,
        excess: '0.00',
        bestByPrice: false,
      }
    })
  if (items.length) items[0].bestByPrice = true
  return {
    status: 'DONE',
    searchId: `s_${trip.tripId}_auto`,
    searchedAt: stamp(),
    currency: trip.currency || 'CNY',
    selected: items[0] || null,
    alternatives: [],
    items,
  }
}

/** 为没有种子卡片的差旅生成一张可用的 plan-card */
function buildPlanCard(trip, user) {
  const segments = clone(trip.segments || [])
  const totalAmount = money(
    trip.totalAmount || segments.reduce((sum, seg) => sum + Number(seg.amount || seg.price || 0), 0),
  )
  const risks = []
  if (!trip.confirmedAt && ['DRAFT', 'APPROVED'].includes(trip.status)) {
    risks.push({
      level: 'INFO',
      code: 'NOT_CONFIRMED',
      message: '行程卡片尚未确认',
      suggestion: '核对报价与行程后点击「确认行程」',
    })
  }
  return {
    tripId: trip.tripId,
    tripNo: trip.tripNo,
    status: trip.status,
    planCardVersion: Number(trip.planCardVersion || 0),
    generatedAt: stamp(),
    confirmed: !!trip.confirmedAt,
    trip: tripView(trip),
    summary: buildSummary(trip),
    segments,
    itinerary: buildItinerary(segments),
    offers: buildOffers(trip),
    compliance: {
      result: 'PASS',
      totalAmount,
      allowedAmount: totalAmount,
      currency: trip.currency || 'CNY',
      violations: [],
      citations: [],
      ruleVersion: 1,
      employeeId: trip.employeeId || user?.id || 1004,
    },
    budget: buildBudget(trip, user),
    risks,
    actions: [],
  }
}

/**
 * 「重新比价」模拟：随机让一家供应商超时降级 / 价格小幅波动
 * 前端每次带新的 searchId 请求 plan-card 时触发，体现供应商结果的不确定性
 */
function resimulate(card) {
  const offers = card.offers || {}
  const items = Array.isArray(offers.items) ? offers.items : []
  const take = items[Math.floor(Math.random() * items.length)]
  if (take) {
    // 供应商超时降级（降级结果仍可展示，但前端会提示结果可能不完整）
    take.supplierStatus = 'TIMEOUT'
    const base = Number(take.price || 0)
    if (base > 0) {
      const delta = Math.round(base * (Math.random() * 0.2 - 0.1) * 100) / 100
      const price = money(Math.max(1, base + delta))
      take.price = price
      take.comparablePrice = price
    }
  }
  // 重新计算最低价标记
  let best = null
  items.forEach((item) => {
    item.bestByPrice = false
    const price = Number(item.comparablePrice || item.price || 0)
    if (!best || price < Number(best.comparablePrice || best.price || 0)) best = item
  })
  if (best) best.bestByPrice = true
  offers.searchId = `s_${card.tripId}_${Date.now().toString(36)}`
  offers.searchedAt = stamp()
  card.generatedAt = stamp()
}

/** 生成预订订单（确认行程后模拟下单） */
function buildBookings(trip) {
  return (trip.segments || [])
    .filter((seg) => seg.quoteId)
    .map((seg) => {
      const seq = nextId('booking')
      return {
        id: seq,
        tenantId: 1,
        orderNo: `BK${today().replace(/-/g, '')}${String(seq).padStart(6, '0')}`,
        tripId: trip.tripId,
        quoteId: seg.quoteId,
        supplier: seg.supplier || 'SUP_A',
        supplierName: SUPPLIER_NAMES[seg.supplier] || '航司直连',
        productType: seg.type === 'HOTEL' ? 'HOTEL' : seg.type === 'CAR' ? 'CAR' : 'FLIGHT',
        title:
          seg.hotelName ||
          [seg.fromCity, seg.toCity, seg.flightNo].filter(Boolean).join(' ') ||
          '行程预订',
        employeeId: trip.employeeId,
        amount: money(seg.amount || seg.price),
        currency: seg.currency || 'CNY',
        status: 'CONFIRMED',
        paidAt: stamp(),
        createdAt: stamp(),
      }
    })
}

export const routes = [
  /* ------------------------------ 列表 ------------------------------ */
  {
    method: 'GET',
    path: '/employee/trips',
    handler({ query, db }) {
      const rawStatus = String(query.status || '').trim()
      const statuses = rawStatus
        ? rawStatus
            .split(',')
            .map((s) => s.trim())
            .filter(Boolean)
        : []
      const keyword = String(query.keyword || '').trim().toLowerCase()

      let list = (db.trips || []).map(tripView)
      if (statuses.length) list = list.filter((trip) => statuses.includes(trip.status))
      if (keyword) {
        list = list.filter((trip) =>
          [trip.tripNo, trip.purpose, trip.origin, trip.destination].some((v) =>
            String(v || '').toLowerCase().includes(keyword),
          ),
        )
      }
      // 默认按出发日期倒序，同一天按 tripId 倒序
      list.sort(
        (a, b) =>
          String(b.startDate || '').localeCompare(String(a.startDate || '')) ||
          Number(b.tripId) - Number(a.tripId),
      )
      return paginate(list, query)
    },
  },

  /* ------------------------------ 新建 ------------------------------ */
  {
    method: 'POST',
    path: '/employee/trips',
    handler({ body, db, user }) {
      const required = [
        ['purpose', '出差事由'],
        ['origin', '出发城市'],
        ['destination', '目的城市'],
        ['startDate', '开始日期'],
        ['endDate', '结束日期'],
      ]
      const missing = required.filter(([key]) => !String(body[key] || '').trim()).map(([, label]) => label)
      if (missing.length) throw new MockError(20001, `缺少必填字段：${missing.join('、')}`)

      // 自增 ID 需要避开种子数据里已有的 tripId（db.__seq.trip 初始值小于种子最大值）
      const maxId = Math.max(0, ...(db.trips || []).map((trip) => Number(trip.tripId) || 0))
      db.__seq = db.__seq || {}
      db.__seq.trip = Math.max(Number(db.__seq.trip) || 0, maxId)

      const tripId = nextId('trip')
      const sameDayCount =
        (db.trips || []).filter((trip) => String(trip.createdAt || '').startsWith(today())).length + 1
      const segments = Array.isArray(body.segments) ? clone(body.segments) : []
      const trip = {
        tripId,
        tripNo: `TR${today().replace(/-/g, '')}${String(sameDayCount).padStart(3, '0')}`,
        purpose: String(body.purpose),
        tripType: body.tripType || 'DOMESTIC',
        origin: String(body.origin),
        destination: String(body.destination),
        cityLevel: body.cityLevel || 'OTHER',
        startDate: String(body.startDate),
        endDate: String(body.endDate),
        budgetAmount: money(body.budgetAmount || 0),
        currency: body.currency || 'CNY',
        status: 'DRAFT',
        totalAmount: money(segments.reduce((sum, seg) => sum + Number(seg.amount || seg.price || 0), 0)),
        confirmedAt: null,
        planCardVersion: 0,
        overLimitReason: null,
        employeeId: user?.id || 1004,
        deptId: user?.deptId || 30,
        deptName: user?.deptName || '研发一部',
        createdAt: stamp(),
        updatedAt: stamp(),
        segments,
        approvals: [],
        bookings: [],
        reports: [],
      }
      db.trips = db.trips || []
      db.trips.push(trip)
      return { tripId, tripNo: trip.tripNo, status: 'DRAFT' }
    },
  },

  /* ------------------------------ 详情 ------------------------------ */
  {
    method: 'GET',
    path: '/employee/trips/:id',
    handler({ params, db }) {
      const trip = findTrip(db, params.id)
      return {
        ...tripView(trip),
        approvals: clone(trip.approvals || []),
        bookings: clone(trip.bookings || []),
        reports: clone(trip.reports || []),
      }
    },
  },

  /* ------------------------------ 更新 ------------------------------ */
  {
    method: 'PUT',
    path: '/employee/trips/:id',
    handler({ params, body, db }) {
      const trip = findTrip(db, params.id)
      if (trip.status !== 'DRAFT') throw new MockError(30007, '仅草稿状态可编辑行程')

      const editable = ['purpose', 'origin', 'destination', 'startDate', 'endDate', 'cityLevel', 'tripType']
      editable.forEach((key) => {
        if (body[key] !== undefined) trip[key] = body[key]
      })
      if (body.budgetAmount !== undefined) trip.budgetAmount = money(body.budgetAmount)
      if (Array.isArray(body.segments)) {
        trip.segments = clone(body.segments)
        trip.totalAmount = money(
          trip.segments.reduce((sum, seg) => sum + Number(seg.amount || seg.price || 0), 0),
        )
      }
      trip.updatedAt = stamp()
      return tripView(trip)
    },
  },

  /* ------------------------------ 提交审批 ------------------------------ */
  {
    method: 'POST',
    path: '/employee/trips/:id/submit',
    handler({ params, db, user }) {
      const trip = findTrip(db, params.id)
      if (trip.status !== 'DRAFT') throw new MockError(30007, '当前状态不允许提交审批')

      const approvalId = 9100 + nextId('approval')
      trip.status = 'APPROVING'
      trip.updatedAt = stamp()
      trip.approvals = [
        ...(trip.approvals || []),
        {
          approvalId,
          bizType: 'TRIP',
          bizId: trip.tripId,
          bizNo: trip.tripNo,
          node: 'MANAGER',
          assigneeId: 1003,
          assigneeName: '李经理',
          status: 'PENDING',
          autoDecided: false,
          action: null,
          opinion: null,
          slaDueAt: `${today(1)}T23:00:00+08:00`,
          decidedAt: null,
          createdAt: stamp(),
          applicantId: user?.id || trip.employeeId,
        },
      ]
      return { tripId: trip.tripId, status: 'APPROVING', approvalId, autoApproved: false }
    },
  },

  /* ------------------------------ 取消 ------------------------------ */
  {
    method: 'POST',
    path: '/employee/trips/:id/cancel',
    handler({ params, db }) {
      const trip = findTrip(db, params.id)
      if (['COMPLETED', 'CANCELLED'].includes(trip.status)) {
        throw new MockError(30007, '当前状态不允许取消行程')
      }
      trip.status = 'CANCELLED'
      trip.updatedAt = stamp()
      ;(trip.bookings || []).forEach((booking) => {
        booking.status = 'CANCELLED'
      })
      ;(trip.approvals || []).forEach((approval) => {
        if (['PENDING', 'HOLDING', 'DELEGATED'].includes(approval.status)) approval.status = 'CANCELLED'
      })
      return { tripId: trip.tripId, status: 'CANCELLED' }
    },
  },

  /* ------------------------------ 行程卡片 ------------------------------ */
  {
    method: 'GET',
    path: '/employee/trips/:id/plan-card',
    handler({ params, query, db, user }) {
      const trip = findTrip(db, params.id)
      const stored = db.planCards ? db.planCards[trip.tripId] : null

      // 前端「重新比价」会带新的 searchId：mock 重新搜一次，结果有随机波动
      if (stored && query.searchId && query.searchId !== (stored.offers?.searchId || '')) {
        resimulate(stored)
      }

      const card = stored ? clone(stored) : buildPlanCard(trip, user)
      const offers = card.offers || {}
      card.offers = {
        status: 'DONE',
        searchId: `s_${trip.tripId}`,
        currency: trip.currency || 'CNY',
        alternatives: [],
        items: [],
        ...offers,
      }
      if (!Array.isArray(card.offers.items) || !card.offers.items.length) {
        card.offers.items = card.offers.selected ? [clone(card.offers.selected)] : buildOffers(trip).items
      }
      card.offers.searchedAt = card.offers.searchedAt || card.generatedAt || stamp()
      card.offers.searchId = card.offers.searchId || `s_${trip.tripId}`

      // trip 侧的最新状态覆盖卡片快照（确认 / 提交 / 取消后卡片要跟着变）
      card.tripId = trip.tripId
      card.tripNo = trip.tripNo
      card.status = trip.status
      card.planCardVersion = Number(trip.planCardVersion || 0)
      card.generatedAt = card.generatedAt || stamp()
      card.confirmed = !!trip.confirmedAt
      card.trip = tripView(trip)
      card.summary = buildSummary(trip)
      card.segments = clone(trip.segments || [])
      card.itinerary = buildItinerary(trip.segments || [])
      card.compliance = {
        result: 'PASS',
        totalAmount: money(trip.totalAmount),
        allowedAmount: money(trip.totalAmount),
        currency: trip.currency || 'CNY',
        violations: [],
        citations: [],
        ruleVersion: 1,
        employeeId: trip.employeeId || user?.id || 1004,
        ...(card.compliance || {}),
      }
      card.budget = card.budget || buildBudget(trip, user)
      card.risks = Array.isArray(card.risks) ? card.risks : []
      card.actions = buildActions(trip, card)
      return card
    },
  },

  /* ------------------------------ 确认行程卡片 ------------------------------ */
  {
    method: 'POST',
    path: '/employee/trips/:id/plan-card/confirm',
    handler({ params, body, db, user }) {
      const trip = findTrip(db, params.id)
      // 契约：仅审批通过（APPROVED）才允许确认行程卡片
      if (trip.status !== 'APPROVED') throw new MockError(30007, '当前状态不允许确认行程')
      if (
        Number(body.planCardVersion || 0) > 0 &&
        Number(body.planCardVersion) !== Number(trip.planCardVersion)
      ) {
        throw new MockError(30007, '行程卡片版本已更新，请刷新后重试')
      }

      const stored = db.planCards ? db.planCards[trip.tripId] : null
      const card = stored ? clone(stored) : buildPlanCard(trip, user)
      if (card.compliance?.result === 'FORBIDDEN') throw new MockError(30002, '制度禁止该行程，无法确认')
      if (['OVER_LIMIT', 'NEED_APPROVAL'].includes(card.compliance?.result)) {
        if (!body.acceptedOverLimit) throw new MockError(30002, '存在超标项，需勾选接受超标后确认')
        if (String(body.overLimitReason || '').trim().length < 10) {
          throw new MockError(20001, '超标说明不少于 10 个字')
        }
        trip.overLimitReason = String(body.overLimitReason).trim()
      }

      trip.status = 'BOOKED'
      trip.confirmedAt = stamp()
      trip.planCardVersion = Number(trip.planCardVersion || 0) + 1
      trip.updatedAt = stamp()
      trip.bookings = buildBookings(trip)

      return {
        tripId: trip.tripId,
        status: trip.status,
        snapshotId: `s_${trip.tripId}`,
        confirmedAt: trip.confirmedAt,
        planCardVersion: trip.planCardVersion,
      }
    },
  },

  /* ------------------------------ 已有订单 ------------------------------ */
  {
    method: 'GET',
    path: '/employee/trips/:id/bookings',
    handler({ params, db }) {
      const trip = findTrip(db, params.id)
      return clone(trip.bookings || [])
    },
  },
]

export default routes