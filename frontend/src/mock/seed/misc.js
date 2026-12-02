/* =====================================================================
 * 行程模板 + 运维监控域种子数据
 * - 由 db.js 自动聚合：默认导出工厂函数，返回值整体合并进 mock 数据库
 * - 时间基于当前时间生成，保证 timeAgo「刚刚 / x 分钟前」展示真实
 * - 字段以 API 契约为准；带「Mock 扩展」注释的是列表展示用补充字段
 * ===================================================================== */
import { now, today } from '../helpers'

/** 工具名池：用于按 toolCallCount 生成步骤时间线 */
const TOOL_NAMES = [
  'policy.rule_lookup',
  'flight.search',
  'hotel.search',
  'quote.verify',
  'expense.ocr',
  'invoice.verify',
]

/**
 * 生成 Agent 运行步骤时间线（seq 从 1 递增）
 * @param {string} status 运行状态，用于改写最后一步终态
 * @param {string} question 用户问题摘要
 * @param {number} toolCallCount 工具调用次数
 */
function makeSteps(status, question, toolCallCount = 2) {
  const tools = TOOL_NAMES.slice(0, Math.min(Math.max(toolCallCount, 1), TOOL_NAMES.length))
  const steps = [
    {
      seq: 1,
      type: 'LLM',
      name: '意图识别与场景路由',
      durationMs: 520,
      status: 'SUCCEEDED',
      inputSummary: `用户问题：${question}`,
      outputSummary: '已识别业务场景并生成工具调用计划',
    },
    ...tools.map((name, index) => ({
      seq: index + 2,
      type: 'TOOL',
      name,
      durationMs: 320 + index * 260,
      status: 'SUCCEEDED',
      inputSummary: `第 ${index + 1} 个工具：参数已按场景模板校验`,
      outputSummary: index === 0 ? '命中 2 条制度条款' : '返回 32 条候选结果',
    })),
    {
      seq: tools.length + 2,
      type: 'LLM',
      name: '汇总工具结果并生成答复',
      durationMs: 960,
      status: 'SUCCEEDED',
      inputSummary: '聚合工具结果 + 制度校验结论',
      outputSummary: '已生成结构化答复与后续动作建议',
    },
  ]

  // 按运行终态改写最后一步，方便运维面板展示不同状态
  const last = steps[steps.length - 1]
  if (status === 'FAILED') {
    Object.assign(last, {
      status: 'FAILED',
      durationMs: 240,
      outputSummary: '模型调用失败：40003 上游超时，稍后可重试',
    })
  } else if (status === 'TIMEOUT') {
    Object.assign(last, {
      status: 'TIMEOUT',
      durationMs: 30000,
      outputSummary: '超过 30s 执行上限，任务被中断',
    })
  } else if (status === 'RUNNING') {
    Object.assign(last, {
      status: 'RUNNING',
      durationMs: null,
      outputSummary: '执行中：正在汇总工具结果',
    })
  }
  return steps
}

/** 在 'YYYY-MM-DD HH:mm:ss' 时间上加毫秒（用于推导 finishedAt，保证耗时与时间线一致） */
function addMs(timeText, ms) {
  const base = new Date(String(timeText).replace(' ', 'T'))
  if (Number.isNaN(base.getTime())) return timeText
  const target = new Date(base.getTime() + (Number(ms) || 0))
  const p = (n) => String(n).padStart(2, '0')
  return `${target.getFullYear()}-${p(target.getMonth() + 1)}-${p(target.getDate())} ${p(target.getHours())}:${p(
    target.getMinutes(),
  )}:${p(target.getSeconds())}`
}

/** 构造一条 Agent 运行记录（字段兼容契约 + 面板展示扩展） */
function makeRun({
  id,
  userId,
  userName,
  scene,
  question,
  status,
  tokensIn,
  tokensOut,
  toolCallCount,
  costMs,
  startedAt,
  errorMsg = null,
  result = null,
  leaseOwner = null,
  leaseExpireAt = null,
}) {
  return {
    runId: `r_${id}`,
    sessionId: `s_190000000000${String(id).slice(-2)}`,
    roundNo: 1,
    status,
    tokensIn,
    tokensOut,
    toolCallCount,
    costMs,
    startedAt,
    finishedAt: status === 'RUNNING' ? null : addMs(startedAt, costMs),
    // Mock 扩展：面板列表需要的用户 / 场景 / 问题摘要
    userId,
    userName,
    scene,
    question,
    // 面板展示用别名（契约字段 costMs / tokensIn / tokensOut 为准，这里补齐任务描述里的命名）
    durationMs: costMs,
    tokenUsage: {
      input: tokensIn || 0,
      output: tokensOut || 0,
      total: (tokensIn || 0) + (tokensOut || 0),
    },
    result,
    errorMsg,
    leaseOwner,
    leaseExpireAt,
    steps: makeSteps(status, question, toolCallCount),
  }
}

/** 构造行程模板（payload 保持与草稿 slot key 同构） */
function makeTemplate({
  id,
  name,
  visibility,
  usageCount,
  ownerId,
  ownerName,
  updatedAt,
  purpose,
  origin,
  destination,
  cityLevel = 'TIER_1',
  tripType = 'DOMESTIC',
  startDate,
  endDate,
  budgetAmount,
  segments,
  slots,
}) {
  const payload = {
    'trip.purpose': purpose,
    'trip.origin': origin,
    'trip.destination': destination,
    'trip.cityLevel': cityLevel,
    'trip.tripType': tripType,
    'trip.startDate': startDate,
    'trip.endDate': endDate,
    'trip.budgetAmount': budgetAmount,
    'trip.segments': segments,
  }
  return {
    templateId: id,
    name,
    visibility,
    usageCount,
    // Mock 扩展：ownerName / updatedAt / segments / slots 用于列表卡片展示与表单回填
    ownerId,
    ownerName,
    updatedAt,
    createdAt: updatedAt,
    payload,
    segments,
    slots,
  }
}

/** 本地时间 HH:mm，用于请求量趋势柱状图标签 */
function minuteLabel(offsetMinutes) {
  const d = new Date(Date.now() + offsetMinutes * 60 * 1000)
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

/** 12 个时间点的请求量（最近 1 小时，每 5 分钟一个桶） */
const WINDOW_VALUES = [186, 214, 198, 242, 268, 231, 254, 289, 265, 243, 277, 261]

export default function miscSeed() {
  return {
    /* ==================== 行程模板（5 条，覆盖三种可见性） ==================== */
    tripTemplates: [
      makeTemplate({
        id: 6001,
        name: '上海客户现场（3 天）',
        visibility: 'PRIVATE',
        usageCount: 27,
        ownerId: 1004,
        ownerName: '张三',
        updatedAt: now(-45),
        purpose: '客户现场实施',
        origin: '北京',
        destination: '上海',
        startDate: today(3),
        endDate: today(5),
        budgetAmount: '3600.00',
        segments: [
          { type: 'FLIGHT', from: '北京', to: '上海', date: today(3), amount: '1280.00' },
          { type: 'HOTEL', from: '上海', to: '上海', date: today(3), amount: '1800.00' },
        ],
        slots: { 'trip.purpose': '客户现场实施', 'trip.destination': '上海' },
      }),
      makeTemplate({
        id: 6002,
        name: '深圳出差标准行程',
        visibility: 'PUBLIC',
        usageCount: 23,
        ownerId: 1003,
        ownerName: '李经理',
        updatedAt: now(-180),
        purpose: '客户拜访',
        origin: '北京',
        destination: '深圳',
        startDate: today(6),
        endDate: today(8),
        budgetAmount: '4200.00',
        segments: [
          { type: 'FLIGHT', from: '北京', to: '深圳', date: today(6), amount: '1680.00' },
          { type: 'HOTEL', from: '深圳', to: '深圳', date: today(6), amount: '1980.00' },
        ],
        slots: { 'trip.purpose': '客户拜访', 'trip.destination': '深圳' },
      }),
      makeTemplate({
        id: 6005,
        name: '成都项目驻场（5 天）',
        visibility: 'PUBLIC',
        usageCount: 11,
        ownerId: 1002,
        ownerName: '赵财务',
        updatedAt: now(-2880),
        purpose: '项目驻场支持',
        origin: '北京',
        destination: '成都',
        cityLevel: 'TIER_2',
        startDate: today(10),
        endDate: today(14),
        budgetAmount: '12000.00',
        segments: [
          { type: 'FLIGHT', from: '北京', to: '成都', date: today(10), amount: '1560.00' },
          { type: 'HOTEL', from: '成都', to: '成都', date: today(10), amount: '4200.00' },
        ],
        slots: { 'trip.purpose': '项目驻场支持', 'trip.destination': '成都' },
      }),
      makeTemplate({
        id: 6004,
        name: '北京总部汇报（1 天）',
        visibility: 'PRIVATE',
        usageCount: 9,
        ownerId: 1004,
        ownerName: '张三',
        updatedAt: now(-1440),
        purpose: '季度汇报',
        origin: '上海',
        destination: '北京',
        startDate: today(1),
        endDate: today(1),
        budgetAmount: '1600.00',
        segments: [{ type: 'FLIGHT', from: '上海', to: '北京', date: today(1), amount: '1180.00' }],
        slots: { 'trip.purpose': '季度汇报' },
      }),
      makeTemplate({
        id: 6003,
        name: '广州展会（2 天）',
        visibility: 'DEPT',
        usageCount: 4,
        ownerId: 1005,
        ownerName: '李四',
        updatedAt: now(-320),
        purpose: '展会支持',
        origin: '上海',
        destination: '广州',
        startDate: today(8),
        endDate: today(9),
        budgetAmount: '2400.00',
        segments: [
          { type: 'FLIGHT', from: '上海', to: '广州', date: today(8), amount: '1450.00' },
          { type: 'HOTEL', from: '广州', to: '广州', date: today(8), amount: '900.00' },
        ],
        slots: { 'trip.purpose': '展会支持', 'trip.destination': '广州' },
      }),
    ],

    /* ==================== Agent 运行记录（10 条，覆盖四种状态） ==================== */
    opsRuns: [
      makeRun({
        id: 3010,
        userId: 1004,
        userName: '张三',
        scene: 'TRIP_PLAN',
        question: '下周三去上海拜访客户，帮我规划一版符合差标的行程',
        status: 'RUNNING',
        tokensIn: 860,
        tokensOut: 0,
        toolCallCount: 2,
        costMs: null,
        startedAt: now(-2),
        leaseOwner: 'tea-agent-1',
        leaseExpireAt: now(3),
      }),
      makeRun({
        id: 3009,
        userId: 1005,
        userName: '李四',
        scene: 'EXPENSE',
        question: '这张 600 元住宿发票抬头不对，报销时怎么处理？',
        status: 'SUCCEEDED',
        tokensIn: 980,
        tokensOut: 312,
        toolCallCount: 3,
        costMs: 2480,
        startedAt: now(-9),
        result: '已生成处理建议：抬头不符需换开或补充说明后提交',
      }),
      makeRun({
        id: 3008,
        userId: 1002,
        userName: '赵财务',
        scene: 'POLICY_QA',
        question: '一线城市出差住宿标准是多少？超标怎么审批？',
        status: 'TIMEOUT',
        tokensIn: 540,
        tokensOut: 0,
        toolCallCount: 1,
        costMs: 30000,
        startedAt: now(-16),
        errorMsg: '执行超过 30s 上限，任务被终止',
      }),
      makeRun({
        id: 3007,
        userId: 1001,
        userName: '王管理',
        scene: 'TRIP_PLAN',
        question: '帮我订明天北京到深圳的机票',
        status: 'FAILED',
        tokensIn: 760,
        tokensOut: 120,
        toolCallCount: 2,
        costMs: 4860,
        startedAt: now(-21),
        errorMsg: '模型调用失败：40003 上游超时',
      }),
      makeRun({
        id: 3006,
        userId: 1004,
        userName: '张三',
        scene: 'EXPENSE',
        question: '把这次上海差旅的机票和酒店发票归集到一张报销单',
        status: 'SUCCEEDED',
        tokensIn: 1320,
        tokensOut: 540,
        toolCallCount: 4,
        costMs: 5210,
        startedAt: now(-28),
        result: '已生成报销单草稿，归集 2 张发票',
      }),
      makeRun({
        id: 3005,
        userId: 1005,
        userName: '李四',
        scene: 'TRIP_PLAN',
        question: '下周去广州参加展会，推荐个性价比高的行程',
        status: 'SUCCEEDED',
        tokensIn: 1100,
        tokensOut: 420,
        toolCallCount: 3,
        costMs: 3980,
        startedAt: now(-36),
        result: '推荐高铁 + 协议酒店组合，合计 2100.00 元',
      }),
      makeRun({
        id: 3004,
        userId: 1001,
        userName: '王管理',
        scene: 'TRIP_PLAN',
        question: '对比北京到深圳的机票报价，选最便宜的',
        status: 'RUNNING',
        tokensIn: 640,
        tokensOut: 0,
        toolCallCount: 2,
        costMs: null,
        startedAt: now(-44),
        leaseOwner: 'tea-agent-2',
        leaseExpireAt: now(-1),
      }),
      makeRun({
        id: 3003,
        userId: 1002,
        userName: '赵财务',
        scene: 'EXPENSE',
        question: '识别这张 1280 的机票发票信息',
        status: 'TIMEOUT',
        tokensIn: 420,
        tokensOut: 0,
        toolCallCount: 1,
        costMs: 15000,
        startedAt: now(-52),
        errorMsg: 'OCR 服务响应超过 15s，任务被中断',
      }),
      makeRun({
        id: 3002,
        userId: 1005,
        userName: '李四',
        scene: 'EXPENSE',
        question: '这张发票重复报销了吗？',
        status: 'FAILED',
        tokensIn: 380,
        tokensOut: 80,
        toolCallCount: 1,
        costMs: 2200,
        startedAt: now(-58),
        errorMsg: '模型调用失败：40003 上游超时',
      }),
      makeRun({
        id: 3001,
        userId: 1004,
        userName: '张三',
        scene: 'TRIP_PLAN',
        question: '帮我规划下周去上海拜访客户的行程',
        status: 'SUCCEEDED',
        tokensIn: 1204,
        tokensOut: 486,
        toolCallCount: 4,
        costMs: 3120,
        startedAt: now(-66),
        result: '已生成行程卡片，含 2 条制度引用与 1 条超标提示',
      }),
    ],

    /* ==================== 关键指标（契约字段 + 面板展示扩展） ==================== */
    opsMetrics: {
      // ---- 契约 3.11 字段 ----
      agentRuns: 128,
      failed: 6,
      replayed: 9,
      replayRate: 0.07,
      aiEnabled: true,
      redisEnabled: true,
      mqEnabled: false,
      recentEvents: [
        {
          type: 'APPROVAL_DECIDED',
          payload: { approvalId: 9101, action: 'APPROVE', bizType: 'TRIP', bizId: 5001, onBehalfOf: null },
          at: now(-3),
        },
        { type: 'AGENT_RUN_FINISHED', payload: { runId: 'r_3009', status: 'SUCCEEDED', costMs: 2480 }, at: now(-9) },
        { type: 'PROVIDER_PROBE', payload: { provider: 'duffel', ok: true, offers: 98 }, at: now(-18) },
        { type: 'RECONCILIATION_CHECKED', payload: { reportNo: 'EX20261120001', balanced: false }, at: now(-25) },
      ],
      // ---- Mock 扩展：运维面板卡片 / 趋势图 / 供应商健康 ----
      qps: 3.4,
      p95Ms: 820,
      successRate: 0.947,
      singleFlightHits: 12,
      runsToday: 128,
      toolCallsToday: 342,
      llmTokens: 186400,
      queueDepth: 2,
      windows: WINDOW_VALUES.map((value, index) => ({
        ts: minuteLabel(-(WINDOW_VALUES.length - 1 - index) * 5),
        value,
      })),
      supplierHealth: [
        { supplier: 'duffel', status: 'OK', latencyMs: 6200, lastCheckAt: now(-8) },
        { supplier: 'amadeus', status: 'FAILED', latencyMs: null, lastCheckAt: now(-42) },
      ],
    },

    /* ==================== 模型配置 ==================== */
    opsModels: {
      defaultModel: 'deepseek-chat',
      extractionModel: 'deepseek-chat',
      visionModel: 'qwen-vl-max',
      timeoutSeconds: 30,
      aiEnabled: true,
    },

    /* ==================== 供应商配置（不含密钥明文） ==================== */
    opsProviders: [
      {
        code: 'duffel',
        name: 'Duffel',
        configured: true,
        enabled: true,
        currency: 'GBP',
        note: '沙箱环境（测试 token）',
        tokenPrefix: 'duffel_test_...',
        baseUrl: 'https://api.duffel.com',
      },
      {
        code: 'amadeus',
        name: 'Amadeus',
        configured: false,
        enabled: false,
        currency: 'EUR',
        note: '自助注册暂停，代码保留',
        tokenPrefix: '',
        baseUrl: '',
      },
    ],

    /* ==================== 对账明细（3 平 3 不平） ==================== */
    opsReconciliations: [
      {
        tripId: 5001,
        tripNo: 'TR20261119001',
        reportNo: 'EX20261120001',
        reportStatus: 'APPROVING',
        tripAmount: '2480.00',
        reportAmount: '1880.00',
        invoiceAmount: '1352.45',
        diff: '527.55',
        status: 'UNBALANCED',
        checkedAt: now(-6),
        diffs: [
          {
            type: 'MISSING_INVOICE',
            itemId: 14002,
            category: 'HOTEL',
            amount: '600.00',
            message: '费用项没有关联发票',
          },
          {
            type: 'AMOUNT_MISMATCH',
            itemId: 14001,
            category: 'AIRFARE',
            itemAmount: '1280.00',
            invoiceAmount: '1280.00',
            message: '费用项与发票金额不一致',
          },
        ],
      },
      {
        tripId: 5002,
        tripNo: 'TR20261119002',
        reportNo: 'EX20261120002',
        reportStatus: 'APPROVED',
        tripAmount: '3600.00',
        reportAmount: '3600.00',
        invoiceAmount: '3600.00',
        diff: '0.00',
        status: 'BALANCED',
        checkedAt: now(-6),
        diffs: [],
      },
      {
        tripId: 5003,
        tripNo: 'TR20261119003',
        reportNo: 'EX20261121003',
        reportStatus: 'APPROVING',
        tripAmount: '2480.00',
        reportAmount: '2480.00',
        invoiceAmount: '1980.00',
        diff: '500.00',
        status: 'UNBALANCED',
        checkedAt: now(-6),
        diffs: [
          {
            type: 'MISSING_INVOICE',
            itemId: 14011,
            category: 'MEAL',
            amount: '500.00',
            message: '费用项没有关联发票',
          },
        ],
      },
      {
        tripId: 5004,
        tripNo: 'TR20261119004',
        reportNo: 'EX20261121004',
        reportStatus: 'PAID',
        tripAmount: '1450.00',
        reportAmount: '1450.00',
        invoiceAmount: '1450.00',
        diff: '0.00',
        status: 'BALANCED',
        checkedAt: now(-6),
        diffs: [],
      },
      {
        tripId: 5005,
        tripNo: 'TR20261119005',
        reportNo: 'EX20261122005',
        reportStatus: 'APPROVING',
        tripAmount: '1180.00',
        reportAmount: '1180.00',
        invoiceAmount: '1180.00',
        diff: '0.00',
        status: 'BALANCED',
        checkedAt: now(-6),
        diffs: [],
      },
      {
        tripId: 5006,
        tripNo: 'TR20261119006',
        reportNo: null,
        reportStatus: 'NO_REPORT',
        tripAmount: '1900.00',
        reportAmount: '0.00',
        invoiceAmount: '0.00',
        diff: '-1900.00',
        status: 'UNBALANCED',
        checkedAt: now(-6),
        diffs: [{ type: 'NO_REPORT', message: '该差旅没有报销单，无法完成三方对账' }],
      },
    ],

    /* ==================== 单飞占用（监控用） ==================== */
    opsSingleFlight: ['sf:agent:trip-plan:5001', 'sf:agent:expense:9001'],
  }
}