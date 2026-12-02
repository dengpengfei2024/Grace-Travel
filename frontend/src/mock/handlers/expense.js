/* =====================================================================
 * 报销域 Mock 接口（对应后端 ExpenseController /api/v1/expenses 与 v1.1 缺票能力）
 * 行为尽量贴近后端：
 *  - 列表内存分页；status 支持逗号分隔多值（前端"审批中"页签会同时查 SUBMITTED/APPROVING）
 *  - 写操作直接改内存 db，并同步更新 updatedAt
 *  - 提交遇到缺票 / 阻断问题抛业务错误，便于前端演示阻断提示
 *  - 导出返回 { __raw: Blob }，由 mock 引擎原样透出（http.download 在 mock 下直接拿到 Blob）
 * ===================================================================== */
import { MockError, clone, now, today, paginate } from '../helpers'

/** 费用类目差旅标准（元），与制度条款 501-506 的演示口径一致 */
const CATEGORY_LIMIT = {
  AIRFARE: 2000,
  HOTEL: 1200,
  MEAL: 300,
  TRANSPORT: 200,
}

/** 差旅 segment.type -> 费用类目 */
const SEGMENT_CATEGORY = {
  FLIGHT: 'AIRFARE',
  HOTEL: 'HOTEL',
  CAR: 'TRANSPORT',
  TRAIN: 'TRANSPORT',
  MEAL: 'MEAL',
}

/* ------------------------------ 通用工具 ------------------------------ */

function money2(v) {
  const n = Number(v || 0)
  return n.toFixed(2)
}

function totalOf(items = []) {
  return money2(items.reduce((sum, it) => sum + Number(it.amount || 0), 0))
}

function requireReport(db, id) {
  const report = (db.expenseReports || []).find((r) => String(r.reportId) === String(id))
  if (!report) throw new MockError(20001, `报销单不存在：${id}`)
  return report
}

/** 列表行视图：不带 items/approvals，避免列表响应过大 */
function summaryOf(db, report) {
  return {
    reportId: report.reportId,
    reportNo: report.reportNo,
    title: report.title,
    employeeId: report.employeeId,
    submitterName: report.submitterName,
    submitterDept: report.submitterDept,
    tripId: report.tripId,
    tripNo: report.tripNo,
    tripTitle: report.tripTitle,
    status: report.status,
    totalAmount: report.totalAmount,
    currency: report.currency,
    approvalNode: report.approvalNode || null,
    approvalStatus: report.approvalStatus || null,
    overLimitReason: report.overLimitReason || null,
    submittedAt: report.submittedAt || null,
    approvedAt: report.approvedAt || null,
    paidAt: report.paidAt || null,
    createdAt: report.createdAt,
    updatedAt: report.updatedAt,
    itemCount: (report.items || []).length,
    missingInvoiceCount: (db.missingInvoices || []).filter((m) => m.reportId === report.reportId).length,
    openIssueCount: (db.invoiceIssues || []).filter(
      (i) => i.reportId === report.reportId && i.status === 'OPEN',
    ).length,
  }
}

/** 费用项视图：契约字段 + 演示字段（发票号/标准/超标金额） */
function itemView(it) {
  const budgetLimit = it.budgetLimit === null || it.budgetLimit === undefined ? null : money2(it.budgetLimit)
  const amount = Number(it.amount || 0)
  const overLimit =
    it.overLimitAmount !== null && it.overLimitAmount !== undefined
      ? Number(it.overLimitAmount)
      : budgetLimit === null
        ? 0
        : Math.max(0, amount - Number(budgetLimit))
  return {
    itemId: it.itemId,
    reportId: it.reportId,
    category: it.category,
    amount: money2(amount),
    currency: it.currency || 'CNY',
    expenseDate: it.expenseDate || it.date || today(),
    invoiceId: it.invoiceId === undefined ? null : it.invoiceId,
    invoiceNo: it.invoiceNo || null,
    invoiceStatus: it.invoiceStatus || (it.invoiceId ? 'VALID' : 'MISSING'),
    source: it.source || 'MANUAL',
    issueType: it.issueType || null,
    issueSeverity: it.issueSeverity || null,
    issueStatus: it.issueStatus || null,
    remark: it.remark || it.description || '',
    description: it.description || it.remark || '',
    budgetLimit,
    overLimitAmount: money2(overLimit),
  }
}

function issueView(issue) {
  return {
    issueId: issue.issueId,
    reportId: issue.reportId,
    itemId: issue.itemId,
    invoiceId: issue.invoiceId === undefined ? null : issue.invoiceId,
    issueType: issue.issueType,
    severity: issue.severity || 'WARN',
    status: issue.status || 'OPEN',
    amount: issue.amount ? money2(issue.amount) : null,
    message: issue.message || '发票存在问题',
    // 后端字段名是 remark，这里同时给 message（页面展示语义更明确）
    remark: issue.message || '发票存在问题',
    suggestion: issue.suggestion || '请按财务要求补充材料',
    createdAt: issue.createdAt || now(),
  }
}

function missingView(m) {
  return {
    ...clone(m),
    amount: money2(m.expectedAmount || m.gapAmount || 0),
    expectedAmount: money2(m.expectedAmount),
    matchedAmount: money2(m.matchedAmount),
    gapAmount: money2(m.gapAmount),
  }
}

function supplementView(s) {
  return {
    supplementId: s.supplementId || s.sid,
    sid: s.sid || s.supplementId,
    reportId: s.reportId,
    requesterName: s.requesterName,
    requesterRole: s.requesterRole,
    content: s.content,
    requiredTypes: s.requiredTypes || [],
    // 兼容后端契约的 items 结构（category/reason/requiredFields）
    items: (s.requiredTypes || []).map((type) => ({
      category: 'OTHER',
      reason: s.content,
      requiredFields: [type],
    })),
    dueAt: s.dueAt,
    status: s.status,
    createdAt: s.createdAt,
    submittedAt: s.submittedAt || null,
  }
}

/** 详情视图：报销单 + 费用项 + 补充要求 + 发票问题 + 审批 + 缺票 + 可操作状态 */
function detailOf(db, reportId) {
  const report = requireReport(db, reportId)
  const missing = (db.missingInvoices || [])
    .filter((m) => m.reportId === report.reportId)
    .map(missingView)
  return {
    ...summaryOf(db, report),
    items: (report.items || []).map(itemView),
    supplements: (db.supplements || [])
      .filter((s) => s.reportId === report.reportId)
      .map(supplementView),
    invoiceIssues: (db.invoiceIssues || [])
      .filter((i) => i.reportId === report.reportId)
      .map(issueView),
    approvals: clone(report.approvals || []).sort((a, b) =>
      String(a.createdAt || '').localeCompare(String(b.createdAt || '')),
    ),
    missingInvoices: missing,
    missingInvoiceCount: missing.length,
    // 与后端一致：草稿 / 已退回可提交；审批中可撤回
    canSubmit: ['DRAFT', 'RETURNED'].includes(report.status),
    canWithdraw: report.status === 'APPROVING',
  }
}

/** 制度校验（演示版：只按类目标准判断超标，PASS/OVER_LIMIT 两种结果） */
function policyCheck(items = []) {
  const violations = []
  for (const it of items) {
    const limit = CATEGORY_LIMIT[it.category]
    if (limit !== undefined && Number(it.amount) > limit) {
      violations.push({
        category: it.category,
        actual: money2(it.amount),
        limit: money2(limit),
        excess: money2(Number(it.amount) - limit),
        ruleCode: `EXPENSE_${it.category}`,
        severity: 'WARN',
        message: `${it.category} 超出差旅标准 ${money2(Number(it.amount) - limit)} 元`,
      })
    }
  }
  return {
    result: violations.length ? 'OVER_LIMIT' : 'PASS',
    totalAmount: totalOf(items),
    currency: 'CNY',
    violations,
  }
}

/** 重新计算报销单总额（费用项增删改后调用） */
function recompute(report) {
  report.totalAmount = totalOf(report.items || [])
  report.updatedAt = now()
}

/** 生成新的费用项 ID（基于当前最大值自增） */
function itemIdFactory(db) {
  let max = 14000
  for (const r of db.expenseReports || []) {
    for (const it of r.items || []) max = Math.max(max, Number(it.itemId) || 0)
  }
  return () => {
    max += 1
    return max
  }
}

/** 把差旅 segment 归集为费用项（住宿默认视为已匹配发票，与后端 previewItems 一致） */
function collectFromTrip(db, report, trip) {
  const nextItemId = itemIdFactory(db)
  const items = []
  for (const seg of trip.segments || []) {
    const amount = Number(seg.price || 0)
    if (!amount) continue
    const category = seg.category || SEGMENT_CATEGORY[seg.type] || 'OTHER'
    const matched = category === 'HOTEL'
    const itemId = nextItemId()
    const desc = seg.from && seg.to ? `${seg.from}→${seg.to} 行程归集` : `${trip.destination || ''}${category === 'HOTEL' ? '住宿' : '交通'}归集`
    const limit = CATEGORY_LIMIT[category]
    items.push({
      itemId,
      reportId: report.reportId,
      category,
      amount: money2(amount),
      currency: report.currency,
      expenseDate: trip.startDate,
      date: trip.startDate,
      description: desc,
      remark: desc,
      invoiceId: matched ? 950000 + itemId : null,
      invoiceNo: matched ? `25312000000${String(itemId).slice(-8)}` : null,
      invoiceStatus: matched ? 'VALID' : 'MISSING',
      issueType: matched ? null : 'MISSING',
      source: 'TRIP',
      budgetLimit: limit === undefined ? null : money2(limit),
      overLimitAmount: limit === undefined ? '0.00' : money2(Math.max(0, amount - limit)),
    })
    if (!matched) {
      db.__missingSeq = (db.__missingSeq || 100) + 1
      db.missingInvoices.push({
        missingId: db.__missingSeq,
        reportId: report.reportId,
        tripId: trip.tripId,
        tripNo: trip.tripNo,
        tripTitle: trip.purpose,
        route: seg.from && seg.to ? `${seg.from} → ${seg.to}` : trip.purpose,
        category,
        date: trip.startDate,
        expectedAmount: money2(amount),
        matchedAmount: '0.00',
        gapAmount: money2(amount),
        reason: '行程期内未匹配到发票',
        suggestion: '补传发票或说明不可开票原因',
        invoicable: true,
      })
    }
  }
  return items
}

/** 按差旅生成报销单（tripId 幂等；autoCollect=false 时只建空单） */
function createFromTrip(db, trip, body, user) {
  const seq = (db.expenseSeq = (db.expenseSeq || 0) + 1)
  // 与差旅域种子里的 reportId（13001/13002）错开，避免跨域演示时单据号撞车
  const reportId = 13100 + seq
  const report = {
    reportId,
    // 单号：EX + 当天日期 + 3 位序号（从 101 起，避开种子单号 001-006）
    reportNo: `EX${today().replace(/-/g, '')}${String(seq + 100).padStart(3, '0')}`,
    title: `${trip.purpose}差旅报销`,
    employeeId: user?.id || 1004,
    submitterName: user?.name || '张三',
    submitterDept: user?.deptName || '研发一部',
    tripId: trip.tripId,
    tripNo: trip.tripNo,
    tripTitle: trip.purpose,
    status: 'DRAFT',
    totalAmount: '0.00',
    currency: 'CNY',
    approvalNode: null,
    approvalStatus: null,
    overLimitReason: null,
    submittedAt: null,
    approvedAt: null,
    paidAt: null,
    createdAt: now(),
    updatedAt: now(),
    items: [],
    approvals: [],
  }
  db.expenseReports.push(report)
  if (body.autoCollect !== false) {
    report.items = collectFromTrip(db, report, trip)
    report.totalAmount = totalOf(report.items)
  }
  return detailOf(db, reportId)
}

/** 按 tripId 解析差旅：优先报销域自带演示差旅，其次复用差旅域种子（db.trips） */
function resolveTrip(db, tripId) {
  const own = (db.expenseTrips || []).find((t) => String(t.tripId) === String(tripId))
  if (own) return own
  const external = (db.trips || []).find((t) => String(t.tripId) === String(tripId))
  if (!external) return null
  // 统一成报销域需要的最小结构；差旅域 segments 已带 type/price，可直接归集
  return {
    tripId: external.tripId,
    tripNo: external.tripNo,
    purpose: external.purpose,
    destination: external.destination,
    startDate: external.startDate,
    endDate: external.endDate,
    budgetAmount: external.budgetAmount,
    status: external.status,
    segments: external.segments || [],
  }
}

/** 取当前待处理审批节点（时间线里最后一条 PENDING） */
function pendingApproval(report) {
  const list = [...(report.approvals || [])].reverse()
  return list.find((a) => a.status === 'PENDING') || null
}

/* ------------------------------ 路由表 ------------------------------ */

export const routes = [
  /* ---------------- 报销单列表 / 详情 ---------------- */
  {
    method: 'GET',
    path: '/expenses/reports',
    handler({ query, db, user }) {
      const statuses = String(query.status || '')
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean)
      const keyword = String(query.keyword || '').trim().toLowerCase()
      const startDate = String(query.startDate || '').trim()
      const endDate = String(query.endDate || '').trim()
      // 数据权限：员工只看自己；财务 / 管理员可看全部（与后端 require 的口径一致）
      const privileged = ['FINANCE', 'TENANT_ADMIN', 'PLATFORM_ADMIN'].includes(user?.role)
      let rows = (db.expenseReports || []).filter(
        (r) => privileged || r.employeeId === (user?.id || 1004),
      )
      if (statuses.length) rows = rows.filter((r) => statuses.includes(r.status))
      if (keyword) {
        rows = rows.filter((r) =>
          [r.reportNo, r.title, r.tripNo, r.tripTitle].some((v) =>
            String(v || '').toLowerCase().includes(keyword),
          ),
        )
      }
      if (startDate || endDate) {
        rows = rows.filter((r) => {
          const day = String(r.submittedAt || r.createdAt || '').slice(0, 10)
          if (!day) return false
          if (startDate && day < startDate) return false
          if (endDate && day > endDate) return false
          return true
        })
      }
      // 最近更新的排在前面，与后端 created_at desc 的直觉一致
      rows.sort((a, b) => String(b.updatedAt || b.createdAt).localeCompare(String(a.updatedAt || a.createdAt)))
      return paginate(rows.map((r) => summaryOf(db, r)), query)
    },
  },
  {
    method: 'GET',
    path: '/expenses/reports/:id',
    handler({ params, db }) {
      return detailOf(db, params.id)
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports',
    handler({ body, db, user }) {
      const tripId = Number(body.tripId)
      if (!tripId) throw new MockError(20001, '缺少必填字段：tripId')
      // 按 tripId 幂等：已存在直接回详情
      const exists = (db.expenseReports || []).find((r) => r.tripId === tripId)
      if (exists) return detailOf(db, exists.reportId)
      const trip = resolveTrip(db, tripId)
      if (!trip) throw new MockError(20001, `差旅申请不存在：${tripId}`)
      return createFromTrip(db, trip, body, user)
    },
  },
  {
    method: 'PUT',
    path: '/expenses/reports/:id',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      if (report.status !== 'DRAFT') throw new MockError(30007, '当前状态不允许该操作')
      if (body.overLimitReason !== undefined) report.overLimitReason = body.overLimitReason
      if (body.title) report.title = String(body.title)
      report.updatedAt = now()
      return detailOf(db, report.reportId)
    },
  },

  /* ---------------- 费用项 ---------------- */
  {
    method: 'POST',
    path: '/expenses/reports/:id/items',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      if (report.status !== 'DRAFT') throw new MockError(30007, '仅草稿状态可编辑费用项')
      const category = String(body.category || 'OTHER')
      const amount = Number(body.amount)
      if (!body.category) throw new MockError(20001, '缺少必填字段：category')
      if (!(amount > 0)) throw new MockError(20001, '金额必须大于 0')
      if (!CATEGORY_LIMIT[category] && category !== 'OTHER') {
        throw new MockError(20001, `不支持的费用类目：${category}`)
      }
      const itemId = itemIdFactory(db)()
      const limit = CATEGORY_LIMIT[category]
      const item = {
        itemId,
        reportId: report.reportId,
        category,
        amount: money2(amount),
        currency: body.currency || report.currency,
        expenseDate: body.date || today(),
        date: body.date || today(),
        description: body.remark || body.description || '手工录入费用',
        remark: body.remark || body.description || '手工录入费用',
        invoiceId: body.invoiceId || null,
        invoiceNo: body.invoiceNo || null,
        invoiceStatus: body.invoiceId ? 'VALID' : body.invoiceNo ? 'PENDING' : 'MISSING',
        issueType: null,
        source: 'MANUAL',
        budgetLimit: limit === undefined ? null : money2(limit),
        overLimitAmount: limit === undefined ? '0.00' : money2(Math.max(0, amount - limit)),
      }
      report.items.push(item)
      recompute(report)
      return itemView(item)
    },
  },
  {
    method: 'PUT',
    path: '/expenses/items/:id',
    handler({ params, body, db }) {
      let target = null
      let report = null
      for (const r of db.expenseReports || []) {
        const found = (r.items || []).find((it) => String(it.itemId) === String(params.id))
        if (found) {
          target = found
          report = r
          break
        }
      }
      if (!target) throw new MockError(20001, '费用项不存在')
      if (report.status !== 'DRAFT') throw new MockError(30007, '仅草稿状态可编辑费用项')
      if (body.amount !== undefined) {
        const amount = Number(body.amount)
        if (!(amount > 0)) throw new MockError(20001, '金额必须大于 0')
        target.amount = money2(amount)
      }
      if (body.category !== undefined) target.category = String(body.category)
      if (body.remark !== undefined) target.remark = String(body.remark)
      if (body.description !== undefined) target.description = String(body.description)
      if (body.invoiceId !== undefined) {
        target.invoiceId = body.invoiceId
        if (body.invoiceId) target.invoiceStatus = 'VALID'
      }
      if (body.invoiceNo !== undefined) {
        target.invoiceNo = body.invoiceNo || null
        if (!target.invoiceId) target.invoiceStatus = target.invoiceNo ? 'PENDING' : 'MISSING'
      }
      const limit = CATEGORY_LIMIT[target.category]
      target.budgetLimit = limit === undefined ? null : money2(limit)
      target.overLimitAmount = limit === undefined ? '0.00' : money2(Math.max(0, Number(target.amount) - limit))
      recompute(report)
      return itemView(target)
    },
  },
  {
    method: 'DELETE',
    path: '/expenses/items/:id',
    handler({ params, db }) {
      for (const r of db.expenseReports || []) {
        const index = (r.items || []).findIndex((it) => String(it.itemId) === String(params.id))
        if (index < 0) continue
        if (r.status !== 'DRAFT') throw new MockError(30007, '仅草稿状态可编辑费用项')
        r.items.splice(index, 1)
        // 费用项删除后，关联的发票问题一并清理
        db.invoiceIssues = (db.invoiceIssues || []).filter(
          (i) => !(i.reportId === r.reportId && String(i.itemId) === String(params.id)),
        )
        recompute(r)
        return null
      }
      throw new MockError(20001, '费用项不存在')
    },
  },

  /* ---------------- 提交 / 审批 / 撤回 / 导出 ---------------- */
  {
    method: 'POST',
    path: '/expenses/reports/:id/submit',
    handler({ params, db }) {
      const report = requireReport(db, params.id)
      if (!['DRAFT', 'RETURNED'].includes(report.status)) {
        throw new MockError(30007, '当前状态不允许提交')
      }
      const items = report.items || []
      if (!items.length) throw new MockError(20001, '报销单没有费用项')
      const missing = (db.missingInvoices || []).filter((m) => m.reportId === report.reportId)
      const blockingIssue = (db.invoiceIssues || []).some(
        (i) => i.reportId === report.reportId && i.severity === 'BLOCK' && i.status === 'OPEN',
      )
      if (missing.length > 0 || blockingIssue) {
        throw new MockError(30008, '存在缺票阻断项，请先补齐发票')
      }
      const check = policyCheck(items)
      // 重新提交时重建审批链：提交 -> 部门经理待处理
      db.__approvalSeq = (db.__approvalSeq || 9500) + 1
      report.status = 'APPROVING'
      report.approvalNode = 'MANAGER'
      report.approvalStatus = 'PENDING'
      report.submittedAt = now()
      report.updatedAt = report.submittedAt
      report.approvals = [
        {
          approvalId: db.__approvalSeq,
          node: 'MANAGER',
          assigneeName: '李经理',
          assigneeRole: 'APPROVER',
          action: null,
          status: 'PENDING',
          opinion: null,
          createdAt: report.submittedAt,
          decidedAt: null,
        },
      ]
      return { ...detailOf(db, report.reportId), policyCheck: check }
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/approve',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      const approval = pendingApproval(report)
      if (!approval) throw new MockError(30016, '审批已被处理')
      const action = String(body.action || 'APPROVE').toUpperCase()
      const remark = body.remark ? String(body.remark) : '同意'
      approval.action = action
      approval.opinion = remark
      approval.decidedAt = now()
      if (action === 'APPROVE') {
        approval.status = 'APPROVED'
        if (approval.node === 'MANAGER') {
          // 部门经理通过 -> 进入财务复核
          db.__approvalSeq = (db.__approvalSeq || 9500) + 1
          report.approvals.push({
            approvalId: db.__approvalSeq,
            node: 'FINANCE',
            assigneeName: '赵财务',
            assigneeRole: 'FINANCE',
            action: null,
            status: 'PENDING',
            opinion: null,
            createdAt: now(),
            decidedAt: null,
          })
          report.approvalNode = 'FINANCE'
          report.approvalStatus = 'PENDING'
        } else {
          report.status = 'APPROVED'
          report.approvalNode = 'FINANCE'
          report.approvalStatus = 'APPROVED'
          report.approvedAt = now()
        }
      } else {
        approval.status = action === 'REJECT' ? 'REJECTED' : 'RETURNED'
        report.status = 'RETURNED'
        report.approvalStatus = approval.status
      }
      report.updatedAt = now()
      return detailOf(db, report.reportId)
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/withdraw',
    handler({ params, db }) {
      const report = requireReport(db, params.id)
      if (report.status !== 'APPROVING') throw new MockError(30007, '仅审批中可撤回')
      report.status = 'DRAFT'
      report.approvalNode = null
      report.approvalStatus = null
      report.submittedAt = null
      report.approvals = (report.approvals || []).map((a) =>
        a.status === 'PENDING' ? { ...a, status: 'CANCELLED', decidedAt: now() } : a,
      )
      report.updatedAt = now()
      return detailOf(db, report.reportId)
    },
  },
  {
    method: 'GET',
    path: '/expenses/reports/:id/export',
    handler() {
      // mock 引擎遇到 __raw 会原样返回；http.download 在 mock 模式直接拿到该 Blob
      const header = '%PDF-1.4 mock expense report\n'
      return { __raw: new Blob([header, 'mock pdf'], { type: 'application/pdf' }) }
    },
  },

  /* ---------------- 一键报销 / 缺票 ---------------- */
  {
    method: 'POST',
    path: '/employee/trips/:tripId/quick-reimburse',
    handler({ params, body, db, user }) {
      const tripId = Number(params.tripId)
      const trip = resolveTrip(db, tripId)
      if (!trip) throw new MockError(20001, `差旅申请不存在：${tripId}`)
      const dryRun = body.dryRun !== false
      const previewItems = []
      const missing = []
      for (const seg of trip.segments || []) {
        const amount = Number(seg.price || 0)
        if (!amount) continue
        const category = seg.category || SEGMENT_CATEGORY[seg.type] || 'OTHER'
        const matched = category === 'HOTEL'
        previewItems.push({
          category,
          amount: money2(amount),
          source: 'TRIP',
          invoiceMatched: matched,
        })
        if (!matched) {
          missing.push({
            category,
            expectedAmount: money2(amount),
            matchedAmount: '0.00',
            gapAmount: money2(amount),
            reason: '行程期内未匹配到发票',
            suggestion: '补传发票或说明不可开票原因',
            invoicable: true,
          })
        }
      }
      const total = previewItems.reduce((sum, it) => sum + Number(it.amount), 0)
      const exists = (db.expenseReports || []).find((r) => r.tripId === tripId)
      let reportId = exists ? exists.reportId : null
      if (!dryRun && !reportId) {
        reportId = createFromTrip(db, trip, { autoCollect: true }, user).reportId
      }
      return {
        tripId,
        reportId,
        dryRun,
        canSubmit: missing.length === 0,
        totalAmount: money2(total),
        currency: 'CNY',
        items: previewItems,
        missingInvoices: missing,
        blockers: missing.length
          ? [{ code: 'INVOICE_MISSING', message: `缺少发票 ${missing.length} 项` }]
          : [],
        policyCheck: policyCheck(previewItems),
      }
    },
  },
  {
    method: 'GET',
    path: '/employee/expenses/missing-invoices',
    handler({ query, db }) {
      const tripId = query.tripId ? Number(query.tripId) : null
      const reportId = query.reportId ? Number(query.reportId) : null
      if (!tripId && !reportId) throw new MockError(20001, '缺少必填参数：tripId')
      let rows = db.missingInvoices || []
      if (reportId) rows = rows.filter((m) => m.reportId === reportId)
      if (tripId) rows = rows.filter((m) => m.tripId === tripId)
      const items = rows.map(missingView)
      const totalGap = items.reduce((sum, m) => sum + Number(m.gapAmount || 0), 0)
      return {
        tripId,
        reportId,
        generatedAt: now(),
        items,
        summary: {
          totalGap: money2(totalGap),
          blocking: items.length > 0,
          currency: 'CNY',
        },
      }
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/remind',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      db.expenseRemindLog = db.expenseRemindLog || {}
      const last = db.expenseRemindLog[report.reportId] || 0
      const windowMs = 4 * 60 * 60 * 1000
      const diff = Date.now() - last
      if (diff < windowMs) {
        throw new MockError(30022, `同一报销单 4 小时内只能提醒一次（剩余 ${Math.ceil((windowMs - diff) / 60000)} 分钟）`)
      }
      db.expenseRemindLog[report.reportId] = Date.now()
      return {
        remindId: `rm_${Date.now()}`,
        channels: Array.isArray(body.channels) && body.channels.length ? body.channels : ['INAPP'],
        sentAt: now(),
        nextAllowedAt: now(240),
      }
    },
  },

  /* ---------------- 财务补充材料要求 ---------------- */
  {
    method: 'GET',
    path: '/expenses/reports/:id/supplement-requests',
    handler({ params, db }) {
      requireReport(db, params.id)
      return (db.supplements || [])
        .filter((s) => String(s.reportId) === String(params.id))
        .map(supplementView)
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/supplement-requests',
    handler({ params, body, db, user }) {
      const report = requireReport(db, params.id)
      if (!['APPROVING', 'SUBMITTED', 'NEED_SUPPLEMENT'].includes(report.status)) {
        throw new MockError(30007, '仅审批中可发起补充要求')
      }
      const items = Array.isArray(body.items) ? body.items : []
      if (!items.length) throw new MockError(20001, '请至少选择一项需要补充的材料')
      const openCount = (db.supplements || []).filter(
        (s) => s.reportId === report.reportId && s.status === 'REQUESTED',
      ).length
      if (openCount >= 3) throw new MockError(20001, '未关闭的补充要求已达上限 3 条')
      const sid = (db.__supplementSeq = (db.__supplementSeq || 15000) + 1)
      const requiredTypes = items.flatMap((i) => i.requiredFields || [])
      const supplement = {
        sid,
        supplementId: sid,
        reportId: report.reportId,
        requesterName: user?.name || '赵财务',
        requesterRole: user?.role || 'FINANCE',
        content: body.remark || '请补充报销所需材料',
        requiredTypes,
        dueAt: `${today(3)} 18:00:00`,
        status: 'REQUESTED',
        createdAt: now(),
        submittedAt: null,
      }
      db.supplements.push(supplement)
      const blocking = body.blocking !== false
      if (blocking) report.status = 'NEED_SUPPLEMENT'
      report.updatedAt = now()
      return {
        supplementId: sid,
        reportStatus: report.status,
        dueAt: supplement.dueAt,
        notified: [report.employeeId],
      }
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/supplement-requests/:sid/submit',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      const supplement = (db.supplements || []).find(
        (s) => String(s.sid || s.supplementId) === String(params.sid) && String(s.reportId) === String(params.id),
      )
      if (!supplement) throw new MockError(20001, '补充要求不存在')
      if (supplement.status === 'EXPIRED') throw new MockError(30019, '补充材料已超期，请重新发起')
      supplement.status = 'SUBMITTED'
      supplement.submittedAt = now()
      supplement.submitRemark = body.remark || '材料已补充'
      // 材料提交后回到审批中，继续走财务复核
      report.status = 'APPROVING'
      report.approvalNode = 'FINANCE'
      report.approvalStatus = 'PENDING'
      report.updatedAt = now()
      return {
        supplementId: supplement.sid || supplement.supplementId,
        status: supplement.status,
        reportStatus: report.status,
        resubmittedAt: supplement.submittedAt,
        policyRecheck: policyCheck(report.items || []),
      }
    },
  },

  /* ---------------- 发票问题 ---------------- */
  {
    method: 'GET',
    path: '/expenses/reports/:id/invoice-issues',
    handler({ params, db }) {
      requireReport(db, params.id)
      return (db.invoiceIssues || [])
        .filter((i) => String(i.reportId) === String(params.id))
        .map(issueView)
    },
  },
  {
    method: 'POST',
    path: '/expenses/reports/:id/invoice-issues',
    handler({ params, body, db }) {
      const report = requireReport(db, params.id)
      const item = (report.items || []).find((it) => String(it.itemId) === String(body.itemId))
      if (!item) throw new MockError(20001, '费用项不存在')
      const issueType = String(body.issueType || 'MISSING')
      const severity = String(body.severity || 'WARN')
      item.issueType = issueType
      item.issueSeverity = severity
      item.issueStatus = 'OPEN'
      item.invoiceStatus = issueType === 'MISSING' ? 'MISSING' : item.invoiceStatus
      if (severity === 'BLOCK') report.status = 'NEED_SUPPLEMENT'
      report.updatedAt = now()
      db.__issueSeq = (db.__issueSeq || 16000) + 1
      const issue = {
        issueId: db.__issueSeq,
        reportId: report.reportId,
        itemId: item.itemId,
        invoiceId: item.invoiceId || null,
        issueType,
        severity,
        status: 'OPEN',
        amount: money2(item.amount),
        message: body.remark || '发票存在问题',
        suggestion: '请根据财务要求补充或更正发票信息',
        createdAt: now(),
      }
      db.invoiceIssues.push(issue)
      return {
        issueId: issue.issueId,
        reportStatus: report.status,
        severity,
        notified: [report.employeeId],
      }
    },
  },
]

export default routes