/* =====================================================================
 * 制度域 Mock 接口（对应后端 module/policy · PolicyController）
 * - POST /policies/check        合规预检（规则引擎确定性判定）
 * - POST /policies/explain      制度解释（关键词召回 + 条款引用，规则兜底）
 * - GET  /admin/policies/documents  制度文件列表（PageResult）
 * - GET  /admin/policies/rules      规则列表（clauseView，非分页）
 * - GET  /admin/policies/versions   规则版本列表
 * 业务错误统一 throw MockError(code, msg)，由 mock/index.js 转成 { code,message } 包装体
 * ===================================================================== */

import { MockError, paginate } from '../helpers'

/* ---------------------------------------------------------------------
 * 通用工具
 * ------------------------------------------------------------------- */

/** 安全数字：非法值按 0 处理，避免 NaN 污染金额 */
function num(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

/** 金额统一保留两位小数字符串（与后端 Money.str 一致） */
function moneyStr(v) {
  return (Math.round(num(v) * 100) / 100).toFixed(2)
}

/**
 * 城市等级 / 差旅类型的条件匹配
 * 规则 when 里的字段可能是数组、单个值或 '*'（通配），null 表示不限制
 */
function inCondition(cond, actual) {
  if (cond === null || cond === undefined) return true
  if (actual === null || actual === undefined) return true
  const target = String(actual).toUpperCase()
  if (Array.isArray(cond)) {
    return cond.some((v) => v === null || String(v) === '*' || String(v).toUpperCase() === target)
  }
  return String(cond) === '*' || String(cond).toUpperCase() === target
}

/** 按 category + cityLevel + tripType 找第一条命中的规则（与后端 PolicyEngine.match 同顺序） */
function matchRule(rules, category, tripType, cityLevel) {
  return (
    rules.find((r) => {
      if (String(r.category || '').toUpperCase() !== String(category || '').toUpperCase()) return false
      const when = r.when || {}
      return inCondition(when.cityLevel, cityLevel) && inCondition(when.tripType, tripType)
    }) || null
  )
}

/** 条款 -> 引用对象（clauseId/docId/versionNo/page/paragraph/text） */
function toCitation(clause) {
  return {
    clauseId: clause.clauseId,
    docId: clause.docId,
    versionNo: clause.versionNo,
    page: clause.page,
    paragraph: clause.paragraph,
    text: clause.text,
  }
}

/** 规则 + 条款 -> 规则 DSL（对外形态与后端 clauseView.ruleDsl 一致） */
function toRuleDsl(rule) {
  if (!rule) return null
  return {
    code: rule.ruleCode,
    category: rule.category,
    when: rule.when,
    limit: rule.limit,
    action: rule.action,
    message: rule.message,
  }
}

/** 条款 + 规则 -> clauseView（/admin/policies/rules 的元素结构） */
function toClauseView(clause, rule) {
  return {
    clauseId: clause.clauseId,
    seq: clause.seq,
    text: clause.text,
    category: clause.category,
    sourceRef: { page: clause.page, paragraph: clause.paragraph },
    confidence: clause.confidence,
    ruleDsl: toRuleDsl(rule),
    ruleCode: rule ? rule.ruleCode : null,
    needsReview: !!clause.needsReview,
    enabled: clause.enabled !== false,
    versionNo: clause.versionNo,
  }
}

/** 文档 -> docView（对外的字段结构，与后端 docView 一致） */
function toDocView(doc) {
  return {
    docId: doc.docId,
    title: doc.title,
    fileName: doc.fileName,
    fileUrl: doc.fileUrl,
    status: doc.status,
    currentVersion: doc.currentVersion,
    clauseCount: doc.clauseCount,
    effectiveFrom: doc.effectiveFrom,
    scope: doc.scope,
    createdAt: doc.createdAt,
  }
}

/**
 * 中文无分词：用 2-gram 命中率做轻量召回打分
 * 与后端 PolicyService.score 保持同一思路，保证 mock 与真实检索行为接近
 */
const MIN_SCORE = 0.2 // 低于该分数视为未命中，避免「公司」这类通用词偶然命中

function bigramScore(text, question) {
  const source = String(text || '')
  const q = String(question || '')
  if (!source || !q) return 0
  let hit = 0
  let total = 0
  for (let i = 0; i + 1 < q.length; i++) {
    const gram = q.slice(i, i + 2)
    if (!gram.trim()) continue
    total++
    if (source.includes(gram)) hit++
  }
  return total === 0 ? 0 : hit / total
}

/* ---------------------------------------------------------------------
 * 路由
 * ------------------------------------------------------------------- */

export const routes = [
  /* ---------------- 合规预检 ---------------- */
  {
    method: 'POST',
    path: '/policies/check',
    handler: ({ body, user, db }) => {
      // 说明：真实后端对 /policies/check 限流 30 次/分钟（超限 30026）；
      // mock 不做节流，避免演示时误触，页面侧已用 loading 防重复提交。
      const items = Array.isArray(body.items) ? body.items : []
      if (items.length === 0) throw new MockError(20001, 'items 不能为空')

      const tripType = String(body.tripType || 'DOMESTIC')
      const cityLevel = String(body.cityLevel || 'TIER_1')
      const employeeId = body.employeeId != null ? Number(body.employeeId) : user.id
      const rules = db.policyRules.filter((r) => r.enabled !== false)

      let total = 0
      let allowed = 0
      let forbidden = false
      let needApproval = false
      let over = false
      const violations = []
      const citations = []
      const cited = new Set()

      for (const item of items) {
        const category = String(item.category || '').toUpperCase()
        const amount = num(item.amount)
        total += amount

        const rule = matchRule(rules, category, tripType, cityLevel)
        // 没有命中任何规则 = 该项无制度约束，全额计入可报金额
        if (!rule) {
          allowed += amount
          continue
        }

        const limit = num(rule.limit && rule.limit.value)
        // DSL action -> violations.severity（FORBID->DENY、NEED_APPROVAL->NEED_APPROVAL、其它->WARN）
        const severity =
          rule.action === 'FORBID' ? 'DENY' : rule.action === 'NEED_APPROVAL' ? 'NEED_APPROVAL' : 'WARN'
        if (rule.action === 'FORBID') forbidden = true

        if (amount > limit) {
          over = true
          if (rule.action === 'NEED_APPROVAL') needApproval = true
          violations.push({
            category,
            actual: moneyStr(amount),
            limit: moneyStr(limit),
            excess: moneyStr(amount - limit),
            ruleCode: rule.ruleCode,
            severity,
            message: rule.message,
          })
          // 超标部分不可报：只把限额计入 allowedAmount
          allowed += limit
        } else {
          allowed += amount
        }

        // 命中即记引用（PASS 时也可能有引用，前端不要当违规证据渲染）
        const clause = db.policyClauses.find((c) => c.clauseId === rule.clauseId)
        if (clause && !cited.has(clause.clauseId)) {
          cited.add(clause.clauseId)
          citations.push(toCitation(clause))
        }
      }

      // 结果按最高严重度汇总：FORBIDDEN > NEED_APPROVAL > OVER_LIMIT > PASS
      const result = forbidden
        ? 'FORBIDDEN'
        : needApproval
          ? 'NEED_APPROVAL'
          : over
            ? 'OVER_LIMIT'
            : 'PASS'

      return {
        result,
        totalAmount: moneyStr(total),
        allowedAmount: moneyStr(allowed),
        currency: 'CNY',
        violations,
        citations,
        // 无已发布规则时后端返回 0；mock 有规则固定为 1
        ruleVersion: rules.length ? Math.max(...rules.map((r) => num(r.versionNo) || 1)) : 0,
        employeeId,
      }
    },
  },

  /* ---------------- 制度解释（RAG） ---------------- */
  {
    method: 'POST',
    path: '/policies/explain',
    handler: ({ body, db }) => {
      const question = String(body.question || '').trim()
      if (!question) throw new MockError(20001, 'question 不能为空')

      const category = body.category ? String(body.category).toUpperCase() : ''
      const filterIds = Array.isArray(body.clauseIds) ? body.clauseIds.map((v) => Number(v)) : []
      const context = body.context && typeof body.context === 'object' ? body.context : null

      // 只检索「已发布」文档下的条款，与后端 publishedClauses() 对齐
      const publishedDocIds = new Set(
        db.policyDocs.filter((d) => d.status === 'PUBLISHED').map((d) => d.docId),
      )
      const clauses = db.policyClauses.filter((c) => publishedDocIds.has(c.docId))
      const pool = clauses.filter(
        (c) =>
          (!category || c.category === category) &&
          (filterIds.length === 0 || filterIds.includes(c.clauseId)),
      )

      // 1) 预置问答命中：直接复用人工维护的标准答案，演示时回答更稳定
      const preset = db.policyQa
        .map((qa) => ({ qa, score: bigramScore(qa.question, question) }))
        .filter((x) => x.score >= 0.5)
        .sort((a, b) => b.score - a.score)[0]?.qa
      if (preset) {
        const citeClauses = clauses.filter(
          (c) =>
            preset.clauseIds.includes(c.clauseId) &&
            (!category || c.category === category) &&
            (filterIds.length === 0 || filterIds.includes(c.clauseId)),
        )
        if (citeClauses.length > 0) {
          return {
            answer: preset.answer,
            citations: citeClauses.map(toCitation),
            confidence: 0.8,
            degraded: false,
          }
        }
      }

      // 2) 关键词召回：2-gram 命中率排序，取前 3 条作为引用
      const scored = pool
        .map((clause) => ({ clause, score: bigramScore(clause.text, question) }))
        .filter((x) => x.score >= MIN_SCORE)
        .sort((a, b) => b.score - a.score)
      if (scored.length === 0) {
        // 规则兜底：一条都没命中时返回统一话术，前端据此展示「未找到依据」
        return {
          answer: '未在制度中找到依据，建议联系财务或 HR 确认。',
          citations: [],
          confidence: 0,
          degraded: true,
        }
      }

      const topClauses = scored.slice(0, 3).map((x) => x.clause)
      let answer = topClauses[0].text

      // 代入上下文里的申报金额，给出「超没超、超多少」的结论（纯模板拼装）
      if (context) {
        const rule = db.policyRules.find((r) => r.clauseId === topClauses[0].clauseId)
        const limit = rule ? num(rule.limit && rule.limit.value) : 0
        const amount = num(context.amount)
        if (limit > 0 && amount > 0) {
          answer +=
            amount > limit
              ? ` 本次申报 ${moneyStr(amount)} 元，超出标准 ${moneyStr(amount - limit)} 元，超标部分不予报销或需申请特批。`
              : ` 本次申报 ${moneyStr(amount)} 元，未超出标准。`
        }
      }

      // 注意：这里没有真实 LLM。answer 由规则召回 + 条款原文（可选金额比对）拼装，
      // degraded=false 仅表示「有制度依据」；接入大模型后 answer 才由模型改写生成。
      return {
        answer,
        citations: topClauses.map(toCitation),
        confidence: 0.6,
        degraded: false,
      }
    },
  },

  /* ---------------- 管理端：制度文件列表 ---------------- */
  {
    method: 'GET',
    path: '/admin/policies/documents',
    handler: ({ query, db }) => {
      const list = db.policyDocs.map(toDocView)
      // 标准 PageResult：{ list, total, page, size }
      return paginate(list, query)
    },
  },

  /* ---------------- 管理端：规则列表 ---------------- */
  {
    method: 'GET',
    path: '/admin/policies/rules',
    handler: ({ query, db }) => {
      const version = query.version === undefined || query.version === '' ? null : Number(query.version)
      const code = query.code ? String(query.code) : ''
      const enabledFilter =
        query.enabled === undefined || query.enabled === null || query.enabled === ''
          ? null
          : String(query.enabled) === 'true'

      const clauseMap = new Map(db.policyClauses.map((c) => [c.clauseId, c]))
      const list = db.policyRules
        .filter((r) => version === null || num(r.versionNo) === version)
        .filter((r) => !code || String(r.ruleCode).toUpperCase().includes(code.toUpperCase()))
        .filter((r) => enabledFilter === null || (r.enabled !== false) === enabledFilter)
        .map((r) => toClauseView(clauseMap.get(r.clauseId), r))
        .filter((c) => c.clauseId != null)

      return { list, total: list.length }
    },
  },

  /* ---------------- 管理端：规则版本列表 ---------------- */
  {
    method: 'GET',
    path: '/admin/policies/versions',
    handler: ({ db }) => {
      const list = db.policyDocs.map((doc) => ({
        docId: doc.docId,
        title: doc.title,
        versionNo: doc.currentVersion,
        ruleCount: db.policyRules.filter((r) => r.docId === doc.docId).length,
        status: doc.status,
        current: true,
        publishedAt: doc.publishedAt || doc.createdAt,
      }))
      return { list }
    },
  },
]

export default routes