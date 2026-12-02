/* =====================================================================
 * 审批域 Mock 接口（对应后端 ApprovalController / ApprovalActionService）
 * 路径不含 /api/v1 前缀，由 mock 引擎统一分发
 * 覆盖：待办列表 / 审批摘要 / 意见推荐 / 统一动作 / 快捷通过驳回 /
 *       批量审批及批次查询 / SLA 看板 / 催办 / 员工通讯录（转交、加签选人）
 * 关键业务规则（与后端 ApprovalActionService 对齐）：
 *   1) 只有本人节点（或租户管理员）可操作，已处理节点返回 30016；
 *   2) MANAGER 通过后，金额 > 5000 或制度校验非 PASS → 自动追加 FINANCE 节点；
 *   3) 驳回/退回/挂起意见 ≥5 字；转交/加签必须指定 assigneeId；
 *   4) 批量审批逐条独立判定，失败项返回具体原因，不阻断其它条目。
 * ===================================================================== */
import { MockError, clone, paginate } from '../helpers'
import { isoTime, localDate } from '../seed/approval'
import { createOpinionRecord, listVisibleOpinions, opinionView, isOpinionRead } from './opinion'

/** 待办列表口径：PENDING 为待审批，HOLDING 为挂起（挂起单也可在详情恢复） */
const PENDING_STATUSES = ['PENDING', 'HOLDING']

/** 动作中文名，用于拼接可读的错误提示 */
const ACTION_LABELS = {
  APPROVE: '通过',
  REJECT: '驳回',
  RETURN: '退回补正',
  TRANSFER: '转交',
  ADD_SIGN: '加签',
  HOLD: '挂起',
  RESUME: '恢复',
  COMMENT: '留言',
}

/** 各节点 SLA 默认时长（小时），与 /admin/approval-sla 配置量级一致 */
const NODE_SLA_HOURS = { MANAGER: 8, FINANCE: 4, DIRECTOR: 24 }

/* ---------------------------------------------------------------------
 * 基础工具
 * ------------------------------------------------------------------- */

/** 找审批节点 */
function findApproval(db, id) {
  return (db.approvals || []).find((a) => String(a.approvalId) === String(id))
}

/** 待办口径：不是管理员时只能看到指派给自己的节点（管理员可代办全部，与后端 isAdmin 一致） */
export function visibleApprovals(db, user) {
  if (!user) return []
  const list = clone(db.approvals || [])
  if (user.role === 'TENANT_ADMIN') return list
  return list.filter((a) => a.assigneeId === user.id)
}

/** 按"当前时间"重算等待时长 / 超时标记，保证演示数据不随时间失效 */
function decorate(approval) {
  const row = clone(approval)
  const pending = PENDING_STATUSES.includes(row.status)
  const now = Date.now()
  const created = new Date(row.createdAt).getTime()
  const due = new Date(row.slaDueAt).getTime()
  // 已处理节点不再有"等待时长"，置空由前端显示为 -（避免出现 0 小时的误导）
  row.waitingHours = pending ? Math.max(0.1, Math.round(((now - created) / 3600000) * 10) / 10) : null
  row.overdue = pending && due < now
  row.overdueHours = row.overdue ? Math.round(((now - due) / 3600000) * 10) / 10 : 0
  return row
}

/** 取建议意见（审批摘要与 opinion-suggestions 接口共用） */
function buildSuggestions(db, approval) {
  const scene = approval.bizType === 'TRIP' ? 'TRIP' : 'EXPENSE'
  const summary = db.approvalSummaries[approval.approvalId] || {}
  const compliance = summary.compliance || {}
  const violation = (compliance.violations || [])[0] || {}
  const context = {
    approval: { approvalId: approval.approvalId, bizNo: approval.bizNo },
    compliance: {
      result: compliance.result || 'PASS',
      actual: violation.actual || '',
      standard: violation.standard || '',
      category: violation.label || violation.category || '费用',
    },
  }
  return (db.opinionTemplates || [])
    .filter((t) => t.enabled && t.scene === scene)
    .map((template) => {
      let score = 0.3
      let reason = '角色匹配'
      if (template.category === 'COMPLIANCE' && compliance.result && compliance.result !== 'PASS') {
        score = 0.92
        reason = compliance.result === 'OVER_LIMIT' ? '命中规则超标' : '命中需特批规则'
      } else if (template.category === 'APPROVE') {
        score = 0.62
        reason = '制度校验通过'
      }
      // 模板变量替换（后端只做字符串替换，不执行表达式）
      const content = String(template.content || '').replace(/\{\{\s*([^{}]+?)\s*\}\}/g, (all, path) => {
        const value = path.split('.').reduce((cur, key) => (cur ? cur[key] : undefined), context)
        return value === undefined || value === null ? '' : String(value)
      })
      return {
        templateId: template.templateId,
        title: template.title,
        action: template.defaultAction,
        visibility: template.defaultVisibility,
        content,
        score,
        reason,
      }
    })
    .sort((a, b) => b.score - a.score)
}

/** 缺失摘要时的兜底组装（新建的加签/转交节点若未复制到摘要会走到这里） */
function buildFallbackSummary(db, approval) {
  const applicant = (db.employees || []).find((e) => e.employeeId === approval.applicantId) || null
  const complianceResult = (approval.summary && approval.summary.complianceResult) || 'PASS'
  return {
    approvalId: approval.approvalId,
    bizType: approval.bizType,
    bizId: approval.bizId,
    bizNo: approval.bizNo,
    title: approval.title,
    applicant: applicant
      ? {
          employeeId: applicant.employeeId,
          name: applicant.name,
          deptId: applicant.deptId,
          deptName: applicant.deptName,
          level: applicant.level,
        }
      : null,
    amount: {
      total: approval.amount,
      currency: 'CNY',
      breakdown:
        approval.bizType === 'TRIP'
          ? [{ category: 'TRIP_BUDGET', amount: approval.amount }]
          : [{ category: 'OTHER', amount: approval.amount }],
    },
    compliance: {
      result: complianceResult,
      totalAmount: approval.amount,
      allowedAmount: approval.amount,
      violations: [],
      citations: [],
      ruleVersion: 1,
      employeeId: approval.applicantId,
      currency: 'CNY',
    },
    budget: {
      deptId: applicant ? applicant.deptId : null,
      deptName: applicant ? applicant.deptName : '-',
      period: isoTime().slice(0, 7),
      quota: '0.00',
      used: '0.00',
      remaining: '0.00',
      usageRatio: 0,
      currency: 'CNY',
    },
    history: { sameEmployeeLast90d: 0, rejectedLast90d: 0, avgAmount: '0.00', items: [] },
    risks: [],
    riskHints: [],
    suggestions: [],
    opinions: { total: 0, unread: 0, latest: null },
    actions: [],
    status: approval.status,
    node: approval.node,
    slaDueAt: approval.slaDueAt,
  }
}

/** 业务单状态（后端 finalizeBiz 口径：差旅回 DRAFT，报销回 RETURNED/NEED_SUPPLEMENT） */
function bizStatusOf(approval, action, hasNextNode) {
  if (action === 'APPROVE') return hasNextNode ? 'APPROVING' : 'APPROVED'
  if (action === 'REJECT') return approval.bizType === 'TRIP' ? 'DRAFT' : 'RETURNED'
  if (action === 'RETURN') return approval.bizType === 'TRIP' ? 'DRAFT' : 'NEED_SUPPLEMENT'
  return 'APPROVING'
}

/** 追加审批节点（财务复核 / 加签 / 转交），同步复制一份摘要供详情抽屉使用 */
function appendNode(db, approval, node, assigneeId) {
  const maxId = (db.approvals || []).reduce((max, a) => Math.max(max, a.approvalId), 9100)
  const slaHours = NODE_SLA_HOURS[node] || 8
  const next = {
    ...clone(approval),
    approvalId: maxId + 1,
    node,
    assigneeId,
    status: 'PENDING',
    autoDecided: false,
    ruleId: null,
    ruleVersion: null,
    onBehalfOf: null,
    slaHours,
    slaDueAt: isoTime(slaHours * 60),
    createdAt: isoTime(),
    submittedAt: isoTime(),
    decidedAt: null,
    waitingHours: 0.1,
    overdue: false,
    overdueHours: 0,
    handledMinutes: null,
    riskTags: [],
  }
  db.approvals.push(next)
  // 摘要按 approvalId 索引，新节点复制原摘要并改主键
  if (db.approvalSummaries[approval.approvalId]) {
    db.approvalSummaries[next.approvalId] = {
      ...clone(db.approvalSummaries[approval.approvalId]),
      approvalId: next.approvalId,
      status: 'PENDING',
      node,
      slaDueAt: next.slaDueAt,
    }
  }
  return next
}

/**
 * 执行一次审批动作（单条 / 批量 / 快捷别名共用）
 * @returns {object} 与契约 actions 响应一致的结果体
 */
function doAct(db, user, approvalId, body = {}) {
  const approval = findApproval(db, approvalId)
  if (!approval) throw new MockError(20001, '审批单不存在')
  if (!PENDING_STATUSES.includes(approval.status)) {
    throw new MockError(30016, `审批已被处理（${approval.status}）`)
  }
  // 权限：本人节点或租户管理员（后端还允许代理期内的代办，mock 暂不覆盖代理）
  if (approval.assigneeId !== user.id && user.role !== 'TENANT_ADMIN') {
    throw new MockError(10003, '你不是该节点的审批人')
  }

  const action = String(body.action || 'APPROVE').toUpperCase()
  if (!ACTION_LABELS[action]) throw new MockError(20001, `不支持的动作：${action}`)

  // 兼容两种 opinion 传参：对象（契约） / 字符串（简化调用）
  const opinionBody =
    body.opinion && typeof body.opinion === 'object'
      ? body.opinion
      : { content: body.opinion === undefined || body.opinion === null ? body.remark : body.opinion }
  const content = opinionBody.content === undefined || opinionBody.content === null
    ? ''
    : String(opinionBody.content)

  // 参数校验：驳回/退回/挂起意见 ≥5 字（需求约定用 20002 模拟参数校验失败）
  if (['REJECT', 'RETURN', 'HOLD'].includes(action) && content.trim().length < 5) {
    throw new MockError(20002, `${ACTION_LABELS[action]}意见不能少于 5 个字`)
  }
  // 转交 / 加签必须指定审批人
  if (['TRANSFER', 'ADD_SIGN'].includes(action) && !body.assigneeId) {
    throw new MockError(20002, `${ACTION_LABELS[action]}必须指定审批人（assigneeId）`)
  }

  // 先落一条审批意见（意见链会出现在摘要抽屉里）
  const opinionRecord = createOpinionRecord(db, user, {
    bizType: approval.bizType,
    bizId: approval.bizId,
    node: approval.node,
    action,
    content: content || (action === 'APPROVE' ? '同意' : ''),
    visibility: opinionBody.visibility || 'PUBLIC',
    parentId: opinionBody.parentId ?? null,
    templateId: opinionBody.templateId || null,
    mentionUserIds: opinionBody.mentionUserIds || [],
    attachments: opinionBody.attachments || [],
  })
  // 兼容一次提交多条附加意见（前端契约里的 opinions 字段）
  if (Array.isArray(body.opinions)) {
    body.opinions.forEach((extra) => {
      if (!extra) return
      createOpinionRecord(db, user, {
        ...extra,
        bizType: approval.bizType,
        bizId: approval.bizId,
        node: approval.node,
        action: 'COMMENT',
      })
    })
  }

  let nextNode = null
  switch (action) {
    case 'APPROVE': {
      approval.status = 'APPROVED'
      approval.decidedAt = isoTime()
      approval.handledMinutes = Math.round((Date.now() - new Date(approval.createdAt).getTime()) / 60000)
      const compliance = (db.approvalSummaries[approval.approvalId] || {}).compliance || {}
      const needFinance =
        Number(approval.amount) > 5000 || (compliance.result && compliance.result !== 'PASS')
      if (approval.node === 'MANAGER' && needFinance) {
        // 经理通过后追加财务节点
        const next = appendNode(db, approval, 'FINANCE', 1002)
        nextNode = next.node
      }
      break
    }
    case 'REJECT':
    case 'RETURN': {
      approval.status = action === 'REJECT' ? 'REJECTED' : 'RETURNED'
      approval.decidedAt = isoTime()
      approval.handledMinutes = Math.round((Date.now() - new Date(approval.createdAt).getTime()) / 60000)
      break
    }
    case 'TRANSFER': {
      const assigneeId = Number(body.assigneeId)
      approval.status = 'TRANSFERRED'
      approval.decidedAt = isoTime()
      const next = appendNode(db, approval, approval.node, assigneeId)
      nextNode = next.node
      break
    }
    case 'ADD_SIGN': {
      const assigneeId = Number(body.assigneeId)
      const next = appendNode(db, approval, 'DIRECTOR', assigneeId)
      nextNode = next.node
      break
    }
    case 'HOLD': {
      approval.status = 'HOLDING'
      break
    }
    case 'RESUME': {
      approval.status = 'PENDING'
      break
    }
    case 'COMMENT':
    default: {
      // 仅留言，不改审批状态
      break
    }
  }

  return {
    approvalId: approval.approvalId,
    bizType: approval.bizType,
    bizId: approval.bizId,
    action,
    itemStatus: approval.status,
    bizStatus: bizStatusOf(approval, action, Boolean(nextNode)),
    nextNode,
    actedAt: isoTime(),
    onBehalfOf: approval.onBehalfOf || null,
    idempotentReplay: false,
    opinionId: opinionRecord.opinionId,
    opinions: listVisibleOpinions(db, user, approval.bizType, approval.bizId).map((o) =>
      opinionView(o, user, db),
    ),
  }
}

/* ---------------------------------------------------------------------
 * 路由表
 * ------------------------------------------------------------------- */
export const routes = [
  /* 待办列表：支持 bizType / node / status / keyword 过滤 + 分页，按 SLA 到期升序 */
  {
    method: 'GET',
    path: '/employee/approvals',
    handler({ query, db, user }) {
      let list = visibleApprovals(db, user)
      // 默认口径 = 待我处理（PENDING + HOLDING）；显式传 status 时按状态筛选
      // 注：真实后端只查 PENDING，mock 补上 HOLDING 以便演示"挂起单恢复"
      list = query.status
        ? list.filter((a) => a.status === query.status)
        : list.filter((a) => PENDING_STATUSES.includes(a.status))
      if (query.bizType) list = list.filter((a) => a.bizType === query.bizType)
      if (query.node) list = list.filter((a) => a.node === query.node)
      if (query.keyword) {
        const keyword = String(query.keyword).trim()
        list = list.filter((a) =>
          [a.bizNo, a.title, a.applicantName, a.applicantDept].some((field) =>
            String(field || '').includes(keyword),
          ),
        )
      }
      list.sort((a, b) => new Date(a.slaDueAt) - new Date(b.slaDueAt))
      return paginate(list.map(decorate), query)
    },
  },

  /* 审批时效看板：待办/超时/即将到期/平均处理时长/节点分布/超时清单 */
  {
    method: 'GET',
    path: '/employee/approvals/sla',
    handler({ db, user }) {
      const all = visibleApprovals(db, user)
      const now = Date.now()
      const pending = all.filter((a) => a.status === 'PENDING')
      const overdue = pending.filter((a) => new Date(a.slaDueAt).getTime() < now)
      const dueSoon = pending.filter((a) => {
        const due = new Date(a.slaDueAt).getTime()
        return due >= now && due < now + 2 * 3600000
      })
      const today = localDate(isoTime())
      const decidedToday = all.filter((a) => a.decidedAt && localDate(a.decidedAt) === today)
      const handledMinutes = decidedToday
        .map((a) => (a.handledMinutes == null ? 0 : a.handledMinutes))
        .filter((m) => m >= 0)
        .sort((a, b) => a - b)
      const avg = handledMinutes.length
        ? Math.round(handledMinutes.reduce((sum, m) => sum + m, 0) / handledMinutes.length)
        : 0
      const p95 = handledMinutes.length
        ? handledMinutes[Math.min(handledMinutes.length - 1, Math.floor(handledMinutes.length * 0.95))]
        : 0
      const byNode = ['MANAGER', 'FINANCE', 'DIRECTOR'].map((node) => {
        const nodeItems = all.filter((a) => a.node === node)
        const decided = nodeItems.filter((a) => a.handledMinutes != null)
        const nodeAvg = decided.length
          ? Math.round(decided.reduce((sum, a) => sum + a.handledMinutes, 0) / decided.length)
          : 0
        const nodeOverdue = nodeItems.filter(
          (a) => PENDING_STATUSES.includes(a.status) && new Date(a.slaDueAt).getTime() < now,
        ).length
        return {
          node,
          pending: nodeItems.filter((a) => a.status === 'PENDING').length,
          avgMinutes: nodeAvg,
          slaMinutes: (NODE_SLA_HOURS[node] || 8) * 60,
          breachRate: nodeItems.length ? Math.round((nodeOverdue / nodeItems.length) * 100) / 100 : 0,
        }
      })
      return {
        pendingCount: pending.length,
        // 以下三个字段为 mock 扩展：挂起数 / 今日已处理 / 平均处理时长统计口径说明
        holdingCount: all.filter((a) => a.status === 'HOLDING').length,
        decidedTodayCount: decidedToday.length,
        decidedTodayApproved: decidedToday.filter((a) => a.status === 'APPROVED').length,
        decidedTodayRejected: decidedToday.filter((a) => a.status === 'REJECTED').length,
        overdueCount: overdue.length,
        dueSoonCount: dueSoon.length,
        avgHandleMinutes: avg,
        p95HandleMinutes: p95,
        byNode,
        breaches: overdue.map((a) => ({
          approvalId: a.approvalId,
          bizType: a.bizType,
          bizId: a.bizId,
          dueAt: a.slaDueAt,
          overdueHours: Math.round(((now - new Date(a.slaDueAt).getTime()) / 3600000) * 10) / 10,
        })),
        updatedAt: isoTime(),
      }
    },
  },

  /* 批量审批结果查询：契约里是桩（results 恒空），mock 回放真实结果方便演示 */
  {
    method: 'GET',
    path: '/employee/approvals/batch/:batchId',
    handler({ params, db }) {
      const cached = (db.batches || {})[params.batchId]
      if (cached) return clone(cached)
      return { batchId: params.batchId, status: 'DONE', results: [], items: [], total: 0, success: 0, failed: 0 }
    },
  },

  /* 审批摘要：契约字段 + budget/risks/suggestions 扩展字段，意见统计按实时数据组装 */
  {
    method: 'GET',
    path: '/employee/approvals/:id/summary',
    handler({ params, db, user }) {
      const approval = findApproval(db, params.id)
      if (!approval) throw new MockError(20001, '审批单不存在')
      const summary = clone(db.approvalSummaries[approval.approvalId] || buildFallbackSummary(db, approval))

      // 实时意见统计（契约里 opinions.unread 恒 0，这里给出真实未读数）
      const visible = listVisibleOpinions(db, user, approval.bizType, approval.bizId)
      const unread = visible.filter((o) => o.authorId !== user.id && !isOpinionRead(db, user.id, o)).length
      const latest = visible.length > 0 ? visible[visible.length - 1] : null
      summary.opinions = {
        total: visible.length,
        unread,
        latest: latest ? { authorName: latest.authorName, content: latest.content } : null,
      }

      const actionable = PENDING_STATUSES.includes(approval.status)
      summary.title = approval.title
      summary.status = approval.status
      summary.node = approval.node
      summary.slaDueAt = approval.slaDueAt
      summary.actions = ['APPROVE', 'REJECT', 'RETURN', 'TRANSFER', 'ADD_SIGN', 'HOLD'].map((action) => ({
        action,
        enabled: actionable && !(action === 'HOLD' && approval.status !== 'PENDING'),
      }))
      if (!summary.suggestions || summary.suggestions.length === 0) {
        summary.suggestions = buildSuggestions(db, approval)
      }
      return summary
    },
  },

  /* 意见建议推荐：规则命中优先 → 模板分数倒序，degraded 恒 false */
  {
    method: 'GET',
    path: '/employee/approvals/:id/opinion-suggestions',
    handler({ params, db }) {
      const approval = findApproval(db, params.id)
      if (!approval) throw new MockError(20001, '审批单不存在')
      return { suggestions: buildSuggestions(db, approval), degraded: false }
    },
  },

  /* 统一审批动作：action + opinion 对象（兼容老版 remark 字符串）+ assigneeId */
  {
    method: 'POST',
    path: '/approvals/:id/actions',
    handler({ params, body, db, user }) {
      return doAct(db, user, params.id, body || {})
    },
  },

  /* 快捷通过（兼容别名）：body { remark } */
  {
    method: 'POST',
    path: '/employee/approvals/:id/approve',
    handler({ params, body, db, user }) {
      const remark = body && body.remark ? String(body.remark) : '同意'
      return doAct(db, user, params.id, { action: 'APPROVE', opinion: { content: remark } })
    },
  },

  /* 快捷驳回（兼容别名）：body { reason }，reason ≥5 字 */
  {
    method: 'POST',
    path: '/employee/approvals/:id/reject',
    handler({ params, body, db, user }) {
      const reason = body && body.reason ? String(body.reason) : ''
      return doAct(db, user, params.id, { action: 'REJECT', opinion: { content: reason } })
    },
  },

  /* 批量审批：兼容两种入参
   *   a) { ids: [], action, opinion }          —— 前端批量弹窗使用
   *   b) { atomic, items: [{ approvalId, action, opinion }] } —— 后端契约
   * 返回体同时给出 results（契约）与 items（带 id/success/message 的简版）
   */
  {
    method: 'POST',
    path: '/employee/approvals/batch',
    handler({ body, db, user }) {
      const payload = body || {}
      let items = []
      if (Array.isArray(payload.items) && payload.items.length > 0) {
        items = payload.items
      } else if (Array.isArray(payload.ids) && payload.ids.length > 0) {
        items = payload.ids.map((id) => ({
          approvalId: id,
          action: payload.action || 'APPROVE',
          opinion: payload.opinion,
        }))
      }
      if (items.length === 0) throw new MockError(20001, '参数校验失败：items / ids 不能为空')
      if (items.length > 100) throw new MockError(20001, '单次批量审批不超过 100 条')

      const results = []
      items.forEach((item) => {
        const id = Number(item.approvalId === undefined ? item.id : item.approvalId)
        // 批量只处理"待审批"节点：已挂起 / 已处理 / 已转交的节点逐条失败并给出原因
        const target = findApproval(db, id)
        if (!target) {
          results.push({ approvalId: id, id, ok: false, success: false, code: 20001, message: '审批单不存在' })
          return
        }
        if (target.status !== 'PENDING') {
          results.push({
            approvalId: id,
            id,
            ok: false,
            success: false,
            code: 30016,
            message: `当前状态为 ${target.status}，仅「待审批」节点可批量处理`,
          })
          return
        }
        try {
          const opinion = typeof item.opinion === 'string' ? { content: item.opinion } : item.opinion
          const result = doAct(db, user, id, {
            action: item.action || payload.action || 'APPROVE',
            opinion: opinion || (typeof payload.opinion === 'string' ? { content: payload.opinion } : payload.opinion),
            assigneeId: item.assigneeId === undefined ? payload.assigneeId : item.assigneeId,
          })
          results.push({
            approvalId: id,
            id,
            ok: true,
            success: true,
            code: 0,
            message: 'ok',
            itemStatus: result.itemStatus,
          })
        } catch (e) {
          results.push({
            approvalId: id,
            id,
            ok: false,
            success: false,
            code: e && e.code ? e.code : 50000,
            message: (e && e.message) || '审批失败',
          })
        }
      })

      const success = results.filter((r) => r.ok).length
      const data = {
        batchId: `b_${Date.now()}`,
        total: items.length,
        success,
        failed: items.length - success,
        atomic: Boolean(payload.atomic),
        results,
        items: results,
        createdAt: isoTime(),
      }
      db.batches = db.batches || {}
      db.batches[data.batchId] = clone(data)
      return data
    },
  },

  /* 催办：同一审批单 4 小时内只能催办一次（30022），并留一条公开意见 */
  {
    method: 'POST',
    path: '/employee/approvals/:id/urge',
    handler({ params, body, db, user }) {
      const approval = findApproval(db, params.id)
      if (!approval) throw new MockError(20001, '审批单不存在')
      if (approval.urgedAt && Date.now() - new Date(approval.urgedAt).getTime() < 4 * 3600000) {
        throw new MockError(30022, '同一审批单 4 小时内只能催办一次')
      }
      approval.urgedAt = isoTime()
      createOpinionRecord(db, user, {
        bizType: approval.bizType,
        bizId: approval.bizId,
        node: approval.node,
        action: 'COMMENT',
        content:
          body && body.message
            ? String(body.message)
            : '您好，这条审批已等待较久，麻烦抽空处理，谢谢。',
        visibility: 'PUBLIC',
      })
      return {
        urgeId: `u_${Date.now()}`,
        sentTo: [approval.assigneeId],
        sentAt: isoTime(),
        nextAllowedAt: isoTime(240),
      }
    },
  },

  /* 员工通讯录：转交/加签选人 + 意见 @提及（契约 3.12 /admin/employees） */
  {
    method: 'GET',
    path: '/admin/employees',
    handler({ query, db }) {
      let list = clone(db.employees || [])
      if (query.deptId) list = list.filter((e) => String(e.deptId) === String(query.deptId))
      if (query.keyword) {
        const keyword = String(query.keyword).trim()
        list = list.filter((e) => [e.name, e.phone, e.deptName].some((v) => String(v || '').includes(keyword)))
      }
      return paginate(list, query)
    },
  },
]

export default routes