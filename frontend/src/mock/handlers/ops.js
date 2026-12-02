/* =====================================================================
 * 运维监控 Mock 接口（对应后端 OpsController / ProviderController / ReconciliationController）
 * 契约：docs/API-CONTRACT-FRONTEND.md 3.11 节
 * 说明：
 * 1) metrics / reconciliation 在契约字段基础上补充了面板展示字段（qps、p95、windows、items …）。
 * 2) providers 同时返回契约对象结构（duffel/amadeus/fx）与扁平 list 数组，前端优先消费 list。
 * 3) 探活失败（amadeus）按契约返回 code 0 + { ok:false, reason }，不抛业务异常。
 * ===================================================================== */
import { MockError, clone, now, paginate, today } from '../helpers'

/** 本地时间 HH:mm，作为请求量趋势的时间点标签 */
function bucketLabel(offsetMinutes) {
  const d = new Date(Date.now() + offsetMinutes * 60 * 1000)
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

/** 更新供应商健康状态（探活后写回 mock 库，指标接口下次刷新即可看到） */
function patchHealth(db, code, patch) {
  const metrics = db.opsMetrics || (db.opsMetrics = {})
  if (!Array.isArray(metrics.supplierHealth)) metrics.supplierHealth = []
  const row = metrics.supplierHealth.find((item) => item.supplier === code)
  if (row) {
    Object.assign(row, patch)
  } else {
    metrics.supplierHealth.push({ supplier: code, ...patch })
  }
}

/** 对账汇总：总单数 / 已平 / 不平 / 差额绝对值合计 */
function reconciliationSummary(items) {
  const total = items.length
  const balanced = items.filter((item) => item.status === 'BALANCED').length
  const diffAmount = items.reduce((sum, item) => sum + Math.abs(Number(item.diff) || 0), 0)
  return { total, balanced, unbalanced: total - balanced, diffAmount: diffAmount.toFixed(2) }
}

/** 运行 ID 归一化：契约路径参数是数字 ID，列表里是 r_3001，两种都兼容 */
function normalizeRunId(raw) {
  const id = String(raw || '')
  return id.startsWith('r_') ? id : `r_${id}`
}

export const routes = [
  /* ==================== 指标 ==================== */
  {
    method: 'GET',
    path: '/ops/metrics',
    handler: ({ db }) => {
      const metrics = clone(db.opsMetrics || {})
      const windows = Array.isArray(metrics.windows) ? metrics.windows : []
      // 时间点按「当前时间往前推」重算，保证自动刷新时趋势图标签始终新鲜
      metrics.windows = windows.map((item, index) => ({
        ts: bucketLabel(-(windows.length - 1 - index) * 5),
        value: Number(item.value) || 0,
      }))
      metrics.supplierHealth = clone(db.opsMetrics?.supplierHealth || [])
      metrics.checkedAt = now()
      // 成功率缺失时按运行数兜底推导，避免前端出现空值
      if (metrics.successRate === undefined || metrics.successRate === null) {
        metrics.successRate = metrics.agentRuns ? (metrics.agentRuns - (metrics.failed || 0)) / metrics.agentRuns : 0
      }
      return metrics
    },
  },
  /* ==================== Agent 运行 ==================== */
  {
    method: 'GET',
    path: '/ops/agent/runs',
    handler: ({ query, db }) => {
      const status = String(query.status || '').toUpperCase()
      const list = [...(db.opsRuns || [])]
        .filter((item) => !status || item.status === status)
        .sort((a, b) => String(b.startedAt).localeCompare(String(a.startedAt)))
      return paginate(list.map(clone), query)
    },
  },
  {
    method: 'GET',
    path: '/ops/agent/runs/:id',
    handler: ({ params, db }) => {
      const runId = normalizeRunId(params.id)
      const run = (db.opsRuns || []).find((item) => item.runId === runId)
      if (!run) throw new MockError(20001, '运行记录不存在')
      return clone(run)
    },
  },
  {
    method: 'GET',
    path: '/ops/single-flight',
    handler: ({ db }) => clone(db.opsSingleFlight || []),
  },
  /* ==================== 模型配置 ==================== */
  {
    method: 'GET',
    path: '/ops/models',
    handler: ({ db }) => clone(db.opsModels || {}),
  },
  {
    method: 'PUT',
    path: '/ops/models/:id',
    handler: ({ params, body, db }) => {
      const models = db.opsModels || (db.opsModels = {})
      const id = String(params.id || '')
      const keys = ['defaultModel', 'extractionModel', 'visionModel']
      if (!keys.includes(id)) throw new MockError(20001, `不支持的模型配置项：${id}`)
      const model = String(body.model ?? '').trim()
      if (!model) throw new MockError(20001, 'model 不能为空')
      models[id] = model
      return { model, applied: true, note: `${id} 已切换为 ${model}，下一次请求生效` }
    },
  },
  /* ==================== 供应商配置与探活 ==================== */
  {
    method: 'GET',
    path: '/ops/providers',
    handler: ({ db }) => {
      const list = clone(db.opsProviders || [])
      const duffel = list.find((item) => item.code === 'duffel') || {}
      const amadeus = list.find((item) => item.code === 'amadeus') || {}
      // 任务约定 providers 返回数组，契约 3.11 返回对象结构：
      // 这里返回「数组 + 对象属性」，数组形态满足前端直接渲染，附加属性满足契约字段读取
      const result = [...list]
      result.list = list
      result.dataMode = 'sandbox'
      result.duffel = {
        enabled: !!duffel.enabled,
        configured: !!duffel.configured,
        tokenPrefix: duffel.tokenPrefix || '',
        baseUrl: duffel.baseUrl || '',
      }
      result.amadeus = {
        enabled: !!amadeus.enabled,
        configured: !!amadeus.configured,
        note: amadeus.note || '',
      }
      result.fx = { enabled: true, endpoint: 'https://open.er-api.com/v6/latest/CNY' }
      return result
    },
  },
  {
    method: 'POST',
    path: '/ops/providers/duffel/probe',
    delay: 900,
    handler: ({ query, db }) => {
      const from = String(query.from || 'PEK').toUpperCase()
      const to = String(query.to || 'HKG').toUpperCase()
      const offers = 98
      const currency = 'GBP'
      const elapsedMs = 6200
      patchHealth(db, 'duffel', { status: 'OK', latencyMs: elapsedMs, lastCheckAt: now() })
      return {
        ok: true,
        offers,
        currency,
        route: `${from}-${to}`,
        date: today(30),
        dataMode: 'sandbox',
        elapsedMs,
      }
    },
  },
  {
    method: 'POST',
    path: '/ops/providers/amadeus/probe',
    delay: 400,
    handler: ({ db }) => {
      // 口径：按契约返回 code 0 + ok:false（不抛 MockError 30002），前端据 ok=false 显示红色提示。
      // 若改为抛 30002，前端需在 catch 里兼容该错误码，这里选择更贴近契约的返回方式。
      patchHealth(db, 'amadeus', { status: 'FAILED', latencyMs: null, lastCheckAt: now() })
      return {
        ok: false,
        offers: 0,
        reason: '未配置凭据',
        message: '未配置凭据（Amadeus 已暂停自助注册，代码保留）',
      }
    },
  },
  /* ==================== 对账 ==================== */
  {
    method: 'GET',
    path: '/ops/reconciliation',
    handler: ({ query, db }) => {
      const all = clone(db.opsReconciliations || [])
      const reportNo = String(query.reportNo || '').trim()
      if (reportNo) {
        const item = all.find((row) => row.reportNo === reportNo)
        if (!item) throw new MockError(20001, `未找到报销单 ${reportNo} 的对账记录`)
        return {
          // 契约单报销单结构
          reportNo,
          reportStatus: item.reportStatus,
          tripId: item.tripId,
          reportTotal: item.reportAmount,
          itemTotal: item.reportAmount,
          invoiceTotal: item.invoiceAmount,
          bookedTotal: item.tripAmount,
          currency: 'CNY',
          balanced: item.status === 'BALANCED',
          diffs: item.diffs || [],
          checkedAt: item.checkedAt,
          // 面板展示：汇总 + 明细
          summary: reconciliationSummary([item]),
          items: [item],
        }
      }
      const checkedAt = now()
      return {
        summary: reconciliationSummary(all),
        items: all,
        checkedAt,
      }
    },
  },
  {
    method: 'GET',
    path: '/ops/reconciliation/trip',
    handler: ({ query, db }) => {
      const tripNo = String(query.tripNo || '').trim()
      if (!tripNo) throw new MockError(20001, 'tripNo 不能为空')
      const item = (db.opsReconciliations || []).find((row) => row.tripNo === tripNo)
      if (!item) {
        return {
          tripNo,
          reportNo: null,
          balanced: false,
          diffs: [{ type: 'NO_REPORT', message: '未找到该差旅的对账记录' }],
        }
      }
      return { ...clone(item), balanced: item.status === 'BALANCED', diffs: clone(item.diffs || []) }
    },
  },
  {
    method: 'GET',
    path: '/ops/reconciliation/unbalanced',
    handler: ({ query, db }) => {
      const limit = Math.min(Math.max(Number(query.limit) || 20, 1), 100)
      return (db.opsReconciliations || [])
        .filter((item) => item.status === 'UNBALANCED')
        .slice(0, limit)
        .map((item) => ({
          ...clone(item),
          // 契约字段：reportNo / reportStatus / diffCount / diffs
          reportNo: item.reportNo,
          reportStatus: item.reportStatus,
          diffCount: (item.diffs || []).length,
          diffs: clone(item.diffs || []),
        }))
    },
  },
  {
    method: 'GET',
    path: '/ops/reconciliation/schema',
    handler: () => ({
      readOnly: true,
      currency: 'CNY',
      note: '只暴露预定义只读查询，不接受任意 SQL（替代通用 MySQL MCP 的安全做法）',
      diffRule: '差额 = 报销金额 - 发票金额；|差额| > 0.00 视为不平',
      fields: [
        { key: 'tripAmount', label: '差旅金额（预算）' },
        { key: 'reportAmount', label: '报销单金额' },
        { key: 'invoiceAmount', label: '发票金额合计' },
        { key: 'diff', label: '差额' },
        { key: 'status', label: '对账状态：BALANCED / UNBALANCED' },
      ],
      rules: [
        { code: 'TOTAL_MISMATCH', message: '报销单金额 ≠ 费用项合计' },
        { code: 'MISSING_INVOICE', message: '费用项没有关联发票' },
        { code: 'AMOUNT_MISMATCH', message: '费用项金额 ≠ 发票金额' },
        { code: 'NO_REPORT', message: '差旅没有报销单' },
      ],
      updatedAt: now(),
    }),
  },
]

export default routes