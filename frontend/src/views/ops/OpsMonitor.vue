<template>
  <div class="tea-page">
    <!-- ==================== 页头 + 工具栏 ==================== -->
    <div class="tea-page-title">
      <div>
        <h2>运维监控</h2>
        <span class="sub">运维视角 · 仅租户管理员可见</span>
      </div>
      <div class="tea-gap-8">
        <span class="tea-muted">自动刷新（10s）</span>
        <a-switch v-model="autoRefresh" size="small" />
        <a-button size="small" :loading="refreshing" @click="refreshAll(false)">
          <template #icon><icon-refresh /></template>
          手动刷新
        </a-button>
        <span class="tea-muted">
          最近更新：{{ lastUpdatedAt ? `${datetime(lastUpdatedAt, 'HH:mm:ss')}（${timeAgo(lastUpdatedAt)}）` : '-' }}
        </span>
      </div>
    </div>

    <div class="tea-risk is-info ops-note">
      运维视角：聚合 Agent 运行、供应商连通性与「差旅 / 报销 / 发票」三方对账。自动刷新只更新数据，不影响正在查看的抽屉；单个接口失败只在对应卡片内提示，不会白屏。
    </div>

    <!-- ==================== 指标卡（6 个） ==================== -->
    <a-spin :loading="metricsLoading" style="width: 100%">
      <div class="metric-grid">
        <div v-for="card in metricCards" :key="card.key" class="tea-block metric-card">
          <div class="metric-title">{{ card.title }}</div>
          <div class="metric-value">
            {{ card.value }}<span class="metric-unit">{{ card.unit }}</span>
          </div>
          <div class="tea-muted metric-note">{{ card.note }}</div>
        </div>
      </div>
    </a-spin>
    <a-alert v-if="metricsError" type="error" show-icon class="block-error">
      <template #title>指标加载失败</template>
      {{ metricsError }}
      <a-button type="text" size="mini" @click="loadMetrics(false)">重试</a-button>
    </a-alert>

    <!-- ==================== 趋势 + 供应商健康 ==================== -->
    <div class="ops-two">
      <!-- 请求量趋势：纯 CSS 柱状图，不引入图表库 -->
      <div class="tea-block">
        <div class="tea-block-title">
          请求量趋势
          <span class="tea-muted block-sub">最近 1 小时 · 每 5 分钟一个点</span>
        </div>
        <a-spin :loading="metricsLoading" style="width: 100%">
          <div v-if="trendBars.length" class="trend-chart">
            <a-tooltip
              v-for="(bar, index) in trendBars"
              :key="index"
              :content="`${bar.ts} · ${bar.value} 次请求`"
              position="top"
            >
              <div class="trend-col">
                <div class="trend-bar" :style="{ height: `${bar.height}px` }"></div>
                <div class="trend-label">{{ bar.ts }}</div>
              </div>
            </a-tooltip>
          </div>
          <a-empty v-else description="暂无趋势数据" />
        </a-spin>
      </div>

      <!-- 供应商健康 -->
      <div class="tea-block">
        <div class="tea-block-title">
          供应商健康
          <span class="tea-muted block-sub">探活只做一次最小请求</span>
        </div>
        <a-spin :loading="providerLoading" style="width: 100%">
          <div v-if="healthRows.length">
            <div v-for="row in healthRows" :key="row.code" class="health-row">
              <div class="health-name">
                <span>{{ row.name }}</span>
                <a-tag v-if="row.configured === false" size="small" color="gray">未配置</a-tag>
              </div>
              <StatusTag kind="supplierStatus" :value="row.status" />
              <span class="tea-muted health-latency">
                {{ row.latencyMs === null || row.latencyMs === undefined ? '-' : `${row.latencyMs} ms` }}
              </span>
              <span class="tea-muted health-time">
                {{ row.lastCheckAt ? datetime(row.lastCheckAt) : '尚未检查' }}
              </span>
              <a-button
                size="small"
                :loading="!!probing[row.code]"
                :disabled="!!probing[row.code]"
                @click="handleProbe(row)"
              >
                探活
              </a-button>
            </div>
            <div class="tea-muted health-hint">演示前先探活，避免讲到一半发现 key / 网络不可用。</div>
          </div>
          <a-empty v-else description="暂无供应商配置" />
        </a-spin>
        <a-alert v-if="providerError" type="error" class="block-error">{{ providerError }}</a-alert>
      </div>
    </div>

    <!-- ==================== Agent 运行列表 ==================== -->
    <div class="tea-block ops-block">
      <div class="tea-flex-between block-head">
        <div class="tea-block-title">
          Agent 运行列表
          <span class="tea-muted block-sub">共 {{ runsTotal }} 条</span>
        </div>
        <a-select v-model="runStatusFilter" size="small" style="width: 132px" @change="onRunStatusChange">
          <a-option value="ALL">全部状态</a-option>
          <a-option value="SUCCEEDED">成功</a-option>
          <a-option value="FAILED">失败</a-option>
          <a-option value="TIMEOUT">超时</a-option>
          <a-option value="RUNNING">执行中</a-option>
        </a-select>
      </div>

      <a-alert v-if="runsError" type="error" show-icon class="block-error">
        <template #title>运行记录加载失败</template>
        {{ runsError }}
        <a-button type="text" size="mini" @click="loadRuns(false)">重试</a-button>
      </a-alert>

      <a-table
        :columns="runColumns"
        :data="runs"
        row-key="runId"
        size="small"
        :loading="runsLoading"
        :pagination="runPagination"
        :bordered="{ cell: true }"
        @page-change="onRunPageChange"
        @page-size-change="onRunSizeChange"
      >
        <template #user="{ record }">
          <div>{{ record.userName || '-' }}</div>
          <div class="tea-muted">#{{ record.userId ?? '-' }}</div>
        </template>
        <template #scene="{ record }">
          <StatusTag kind="sessionScene" :value="record.scene" />
        </template>
        <template #status="{ record }">
          <StatusTag kind="runStatus" :value="record.status" />
        </template>
        <template #cost="{ record }">
          <span v-if="record.costMs === null || record.costMs === undefined">
            {{ record.status === 'RUNNING' ? '进行中' : '-' }}
          </span>
          <span v-else>{{ formatDuration(record.costMs) }}</span>
        </template>
        <template #tools="{ record }">{{ record.toolCallCount ?? 0 }}</template>
        <template #startedAt="{ record }">{{ datetime(record.startedAt) }}</template>
        <template #actions="{ record }">
          <a-button type="text" size="small" @click="openRunDetail(record)">详情</a-button>
        </template>
      </a-table>
    </div>

    <!-- ==================== 对账 ==================== -->
    <div class="tea-block ops-block">
      <div class="tea-flex-between block-head">
        <div class="tea-block-title">
          对账（差旅 / 报销 / 发票）
          <span class="tea-muted block-sub">差额 = 报销金额 - 发票金额</span>
        </div>
        <div class="tea-gap-8">
          <span class="tea-muted">仅看不平</span>
          <a-switch v-model="unbalancedOnly" size="small" @change="onUnbalancedToggle" />
        </div>
      </div>

      <a-alert v-if="reconError" type="error" show-icon class="block-error">
        <template #title>对账数据加载失败</template>
        {{ reconError }}
        <a-button type="text" size="mini" @click="loadReconciliation(false)">重试</a-button>
      </a-alert>

      <a-spin :loading="reconLoading" style="width: 100%">
        <div class="recon-summary">
          <div class="recon-stat">
            <span class="recon-stat-label">对账单数</span>
            <span class="recon-stat-value">{{ reconSummary.total ?? 0 }}</span>
          </div>
          <div class="recon-stat">
            <span class="recon-stat-label">已平</span>
            <span class="recon-stat-value">{{ reconSummary.balanced ?? 0 }}</span>
          </div>
          <div class="recon-stat">
            <span class="recon-stat-label">不平</span>
            <span class="recon-stat-value is-danger">{{ reconSummary.unbalanced ?? 0 }}</span>
          </div>
          <div class="recon-stat">
            <span class="recon-stat-label">差额合计</span>
            <span class="recon-stat-value is-danger">{{ money(reconSummary.diffAmount, 'CNY', true) }}</span>
          </div>
        </div>

        <a-table
          :columns="reconColumns"
          :data="reconItems"
          row-key="tripId"
          size="small"
          :pagination="false"
          :bordered="{ cell: true }"
        >
          <template #tripNo="{ record }">
            <span class="tea-mono">{{ record.tripNo || '-' }}</span>
          </template>
          <template #reportNo="{ record }">
            <span class="tea-mono">{{ record.reportNo || '无' }}</span>
          </template>
          <template #tripAmount="{ record }">{{ money(record.tripAmount) }}</template>
          <template #reportAmount="{ record }">{{ money(record.reportAmount) }}</template>
          <template #invoiceAmount="{ record }">{{ money(record.invoiceAmount) }}</template>
          <template #diff="{ record }">
            <span :class="Number(record.diff) === 0 ? 'recon-diff-ok' : 'recon-diff-danger'">
              {{ money(record.diff) }}
            </span>
          </template>
          <template #status="{ record }">
            <a-tag :color="record.status === 'BALANCED' ? 'green' : 'red'" size="small">
              {{ record.status === 'BALANCED' ? '已平' : '不平' }}
            </a-tag>
          </template>
        </a-table>
      </a-spin>
    </div>

    <!-- ==================== 运行详情抽屉 ==================== -->
    <a-drawer
      v-model:visible="drawerVisible"
      title="Agent 运行详情"
      :width="580"
      :footer="false"
      unmount-on-close
    >
      <a-spin :loading="runDetailLoading" style="width: 100%">
        <template v-if="runDetail">
          <div class="tea-block-title">基本信息</div>
          <dl class="tea-kv drawer-kv">
            <dt>运行 ID</dt>
            <dd class="tea-mono">{{ runDetail.runId || '-' }}</dd>
            <dt>状态</dt>
            <dd><StatusTag kind="runStatus" :value="runDetail.status" /></dd>
            <dt>用户</dt>
            <dd>
              {{ runDetail.userName || '-' }}
              <span v-if="runDetail.userId" class="tea-muted">（#{{ runDetail.userId }}）</span>
            </dd>
            <dt>场景</dt>
            <dd><StatusTag kind="sessionScene" :value="runDetail.scene" /></dd>
            <dt>开始时间</dt>
            <dd>{{ datetime(runDetail.startedAt) }}</dd>
            <dt>结束时间</dt>
            <dd>{{ datetime(runDetail.finishedAt) }}</dd>
            <dt>耗时</dt>
            <dd>{{ formatDuration(runDetail.costMs ?? runDetail.durationMs) }}</dd>
            <dt>Token</dt>
            <dd>输入 {{ runDetail.tokensIn ?? 0 }} / 输出 {{ runDetail.tokensOut ?? 0 }}</dd>
            <dt>工具调用</dt>
            <dd>{{ runDetail.toolCallCount ?? 0 }} 次</dd>
            <dt>用户问题</dt>
            <dd>{{ runDetail.question || '-' }}</dd>
            <dt v-if="runDetail.errorMsg">错误信息</dt>
            <dd v-if="runDetail.errorMsg" class="error-text">{{ runDetail.errorMsg }}</dd>
            <dt>结果摘要</dt>
            <dd>{{ displayValue(runDetail.result) }}</dd>
          </dl>

          <div class="drawer-section-title">步骤时间线（{{ (runDetail.steps || []).length }} 步）</div>
          <a-timeline v-if="(runDetail.steps || []).length">
            <a-timeline-item
              v-for="step in runDetail.steps"
              :key="step.seq"
              :dot-color="stepDotColor(step)"
            >
              <div class="step-head">
                <a-tag size="small" :color="step.type === 'LLM' ? 'arcoblue' : 'orange'">
                  {{ step.type }}
                </a-tag>
                <span class="step-name">{{ step.name }}</span>
                <span class="tea-muted">{{ formatDuration(step.durationMs) }}</span>
              </div>
              <div class="step-meta">
                <span class="tea-muted">状态：</span>
                <StatusTag kind="runStatus" :value="step.status" />
              </div>
              <div class="tea-muted step-line">输入：{{ step.inputSummary || '-' }}</div>
              <div class="tea-muted step-line">输出：{{ step.outputSummary || '-' }}</div>
            </a-timeline-item>
          </a-timeline>
          <a-empty v-else description="暂无可展示的步骤" />
        </template>
        <a-empty v-else description="暂无运行详情" />
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { datetime, money, timeAgo } from '@/utils/format'
import {
  getOpsAgentRun,
  getOpsMetrics,
  getOpsProviders,
  getOpsReconciliation,
  getOpsSingleFlight,
  getOpsUnbalancedReconciliation,
  listOpsAgentRuns,
  probeAmadeusProvider,
  probeDuffelProvider,
} from '@/api/modules/ops'

/**
 * 运维监控面板（TENANT_ADMIN 路由可见）
 * - 指标卡 / 纯 CSS 请求量柱状图 / 供应商探活 / Agent 运行列表（分页 + 详情时间线）/ 三方对账
 * - 10s 自动刷新，组件卸载时清理定时器；接口失败局部提示，不阻塞其它卡片
 */
const AUTO_REFRESH_MS = 10000

const autoRefresh = ref(true)
const lastUpdatedAt = ref('')
let refreshTimer = null

/* ---------------- 指标 ---------------- */
const metrics = ref(null)
const metricsLoading = ref(false)
const metricsError = ref('')
const singleFlightKeys = ref([])

/* ---------------- 供应商 ---------------- */
const providers = ref([])
const providerLoading = ref(false)
const providerError = ref('')
const probing = ref({})

/* ---------------- 运行列表 ---------------- */
const runs = ref([])
const runsTotal = ref(0)
const runsLoading = ref(false)
const runsError = ref('')
const runPage = ref(1)
const runSize = ref(10)
const runStatusFilter = ref('ALL')

/* ---------------- 运行详情 ---------------- */
const drawerVisible = ref(false)
const runDetail = ref(null)
const runDetailLoading = ref(false)

/* ---------------- 对账 ---------------- */
const reconciliation = ref(null)
const reconItems = ref([])
const reconLoading = ref(false)
const reconError = ref('')
const unbalancedOnly = ref(false)

const refreshing = computed(
  () =>
    metricsLoading.value ||
    providerLoading.value ||
    runsLoading.value ||
    reconLoading.value,
)

/* ==================== 数据加载 ==================== */
async function loadMetrics(silent = false) {
  if (!silent) metricsLoading.value = true
  try {
    metrics.value = await getOpsMetrics()
    metricsError.value = ''
    lastUpdatedAt.value = new Date().toISOString()
  } catch (err) {
    metricsError.value = err?.message || '指标接口异常'
  } finally {
    if (!silent) metricsLoading.value = false
  }
}

async function loadProviders(silent = false) {
  if (!silent) providerLoading.value = true
  try {
    providers.value = normalizeProviders(await getOpsProviders())
    providerError.value = ''
  } catch (err) {
    providerError.value = err?.message || '供应商接口异常'
  } finally {
    if (!silent) providerLoading.value = false
  }
}

async function loadRuns(silent = false) {
  if (!silent) runsLoading.value = true
  try {
    const res = await listOpsAgentRuns({
      status: runStatusFilter.value === 'ALL' ? undefined : runStatusFilter.value,
      page: runPage.value,
      size: runSize.value,
    })
    runs.value = res?.list || []
    runsTotal.value = Number(res?.total ?? runs.value.length)
    runsError.value = ''
  } catch (err) {
    runsError.value = err?.message || '运行记录接口异常'
  } finally {
    if (!silent) runsLoading.value = false
  }
}

async function loadSingleFlight() {
  try {
    const res = await getOpsSingleFlight()
    singleFlightKeys.value = Array.isArray(res) ? res : []
  } catch (err) {
    // 单飞只用于指标说明，失败不提示
    singleFlightKeys.value = []
  }
}

async function loadReconciliation(silent = false) {
  if (!silent) reconLoading.value = true
  try {
    const res = await getOpsReconciliation()
    reconciliation.value = res || null
    let items = res?.items || []
    if (unbalancedOnly.value) {
      const list = await getOpsUnbalancedReconciliation(20)
      items = Array.isArray(list) ? list : []
    }
    reconItems.value = items
    reconError.value = ''
  } catch (err) {
    reconError.value = err?.message || '对账接口异常'
  } finally {
    if (!silent) reconLoading.value = false
  }
}

/** 全量刷新：四块数据并发，互不阻塞 */
async function refreshAll(silent = false) {
  await Promise.all([
    loadMetrics(silent),
    loadProviders(silent),
    loadRuns(silent),
    loadReconciliation(silent),
    loadSingleFlight(),
  ])
}

/* ==================== 自动刷新 ==================== */
function startAutoRefresh() {
  stopAutoRefresh()
  refreshTimer = window.setInterval(() => refreshAll(true), AUTO_REFRESH_MS)
}

function stopAutoRefresh() {
  if (refreshTimer) {
    window.clearInterval(refreshTimer)
    refreshTimer = null
  }
}

watch(autoRefresh, (enabled) => {
  if (enabled) startAutoRefresh()
  else stopAutoRefresh()
})

onMounted(async () => {
  await refreshAll(false)
  if (autoRefresh.value) startAutoRefresh()
})

onBeforeUnmount(stopAutoRefresh)

/* ==================== 展示计算 ==================== */
/** 数字格式化：空值显示 '-'，千分位 + 指定小数位 */
function formatNumber(value, digits = 0) {
  if (value === null || value === undefined || value === '') return '-'
  const num = Number(value)
  if (!Number.isFinite(num)) return String(value)
  return num.toLocaleString('zh-CN', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

/** 毫秒耗时：<1s 显示 ms，否则显示秒 */
function formatDuration(ms) {
  if (ms === null || ms === undefined || ms === '') return '-'
  const num = Number(ms)
  if (!Number.isFinite(num)) return '-'
  if (num < 1000) return `${num} ms`
  return `${(num / 1000).toFixed(num < 10000 ? 2 : 1)} s`
}

/** 结果 / 对象字段展示 */
function displayValue(value) {
  if (value === null || value === undefined || value === '') return '-'
  if (typeof value === 'object') return JSON.stringify(value)
  return String(value)
}

const metricCards = computed(() => {
  const data = metrics.value || {}
  const successRate =
    data.successRate === null || data.successRate === undefined
      ? data.agentRuns
        ? (data.agentRuns - (data.failed || 0)) / data.agentRuns
        : 0
      : Number(data.successRate)
  return [
    { key: 'qps', title: 'QPS', value: formatNumber(data.qps, 2), unit: 'req/s', note: '近 1 分钟平均请求速率' },
    { key: 'p95', title: 'P95 耗时', value: formatNumber(data.p95Ms), unit: 'ms', note: '接口响应延迟 95 分位' },
    {
      key: 'success',
      title: '成功率',
      value: (successRate * 100).toFixed(1),
      unit: '%',
      note: `失败 ${data.failed ?? 0} 次 · 回放 ${data.replayed ?? 0} 次`,
    },
    {
      key: 'sf',
      title: '单飞命中',
      value: formatNumber(data.singleFlightHits),
      unit: '次',
      note: `当前占用 ${singleFlightKeys.value.length} 个单飞 key`,
    },
    {
      key: 'runs',
      title: '今日 Agent 运行',
      value: formatNumber(data.runsToday ?? data.agentRuns),
      unit: '次',
      note: `工具调用 ${data.toolCallsToday ?? 0} 次`,
    },
    { key: 'queue', title: '排队深度', value: formatNumber(data.queueDepth), unit: '个', note: '等待执行的 Agent 任务' },
  ]
})

/** 柱状图数据：高度按当前窗口最大值等比换算成像素（纯 CSS，无图表库） */
const trendBars = computed(() => {
  const windows = metrics.value?.windows || []
  const max = windows.reduce((acc, item) => Math.max(acc, Number(item.value) || 0), 1)
  return windows.map((item) => {
    const value = Number(item.value) || 0
    return { ts: item.ts || '', value, height: Math.max(Math.round((value / max) * 150), 4) }
  })
})

/** providers 接口兼容：优先扁平 list；无 list 时兼容契约对象结构 { duffel, amadeus } */
function normalizeProviders(res) {
  if (Array.isArray(res)) return res
  const list = Array.isArray(res?.list) ? res.list : []
  if (list.length) return list
  const labels = { duffel: 'Duffel', amadeus: 'Amadeus' }
  return ['duffel', 'amadeus']
    .filter((code) => res && res[code])
    .map((code) => ({
      code,
      name: labels[code] || code,
      configured: !!res[code]?.configured,
      enabled: !!res[code]?.enabled,
      note: res[code]?.note || '',
      tokenPrefix: res[code]?.tokenPrefix || '',
      baseUrl: res[code]?.baseUrl || '',
    }))
}

/** 供应商健康行：metrics.supplierHealth 与 providers 配置合并 */
const healthRows = computed(() => {
  const health = metrics.value?.supplierHealth || []
  const labels = { duffel: 'Duffel', amadeus: 'Amadeus' }
  const providerMap = {}
  providers.value.forEach((item) => {
    providerMap[item.code] = item
  })
  const codes = []
  health.forEach((item) => {
    if (item?.supplier && !codes.includes(item.supplier)) codes.push(item.supplier)
  })
  Object.keys(providerMap).forEach((code) => {
    if (!codes.includes(code)) codes.push(code)
  })
  return codes.map((code) => {
    const healthItem = health.find((item) => item.supplier === code) || {}
    const provider = providerMap[code] || {}
    return {
      code,
      name: provider.name || labels[code] || code,
      status: healthItem.status || (provider.configured ? 'OK' : 'FAILED'),
      latencyMs: healthItem.latencyMs ?? null,
      lastCheckAt: healthItem.lastCheckAt || null,
      configured: provider.configured,
    }
  })
})

/** 探活结果回写本地指标，避免额外请求 */
function patchHealth(code, patch) {
  if (!metrics.value) {
    metrics.value = { supplierHealth: [{ supplier: code, ...patch }] }
    return
  }
  const list = Array.isArray(metrics.value.supplierHealth) ? metrics.value.supplierHealth.slice() : []
  const row = list.find((item) => item.supplier === code)
  if (row) Object.assign(row, patch)
  else list.push({ supplier: code, ...patch })
  metrics.value.supplierHealth = list
}

/** 供应商探活 */
async function handleProbe(row) {
  if (probing.value[row.code]) return
  probing.value = { ...probing.value, [row.code]: true }
  try {
    let res = null
    if (row.code === 'duffel') {
      res = await probeDuffelProvider({ from: 'PEK', to: 'HKG' })
    } else if (row.code === 'amadeus') {
      res = await probeAmadeusProvider()
    } else {
      Message.warning(`暂不支持 ${row.code} 探活`)
      return
    }
    const checkedAt = new Date().toISOString()
    if (res?.ok) {
      Message.success(
        `${row.name} 探活成功：返回 ${res.offers ?? 0} 个报价，耗时 ${res.elapsedMs ?? '-'} ms`,
      )
      patchHealth(row.code, { status: 'OK', latencyMs: res.elapsedMs ?? null, lastCheckAt: checkedAt })
    } else {
      Message.error(`${row.name} 探活失败：${res?.reason || res?.message || '未配置凭据'}`)
      patchHealth(row.code, { status: 'FAILED', latencyMs: null, lastCheckAt: checkedAt })
    }
  } catch (err) {
    // 网络级错误已由 request.js 统一提示，这里只保证按钮 loading 结束
  } finally {
    probing.value = { ...probing.value, [row.code]: false }
  }
}

/* ==================== 运行列表 ==================== */
const runColumns = [
  { title: '运行 ID', dataIndex: 'runId', width: 110 },
  { title: '用户', slotName: 'user', width: 120 },
  { title: '场景', slotName: 'scene', width: 110 },
  { title: '状态', slotName: 'status', width: 100 },
  { title: '耗时', slotName: 'cost', width: 100 },
  { title: '工具调用', slotName: 'tools', width: 96 },
  { title: '开始时间', slotName: 'startedAt', width: 160 },
  { title: '操作', slotName: 'actions', width: 80 },
]

const runPagination = computed(() => ({
  current: runPage.value,
  pageSize: runSize.value,
  total: runsTotal.value,
  showTotal: true,
  showPageSize: true,
  pageSizeOptions: [10, 20, 50],
}))

function onRunPageChange(page) {
  runPage.value = page
  loadRuns(false)
}

function onRunSizeChange(size) {
  runSize.value = size
  runPage.value = 1
  loadRuns(false)
}

function onRunStatusChange() {
  runPage.value = 1
  loadRuns(false)
}

async function openRunDetail(record) {
  drawerVisible.value = true
  runDetailLoading.value = true
  runDetail.value = { ...record }
  try {
    const detail = await getOpsAgentRun(record.runId)
    runDetail.value = { ...record, ...(detail || {}) }
  } catch (err) {
    // 全局错误提示已处理，保留列表已有字段供展示
  } finally {
    runDetailLoading.value = false
  }
}

const STEP_STATUS_COLOR = {
  SUCCEEDED: '#00b42a',
  FAILED: '#f53f3f',
  TIMEOUT: '#ff7d00',
  RUNNING: '#165dff',
  QUEUED: '#c9cdd4',
  CANCELLED: '#c9cdd4',
}

function stepDotColor(step) {
  return STEP_STATUS_COLOR[step?.status] || '#c9cdd4'
}

/* ==================== 对账 ==================== */
const reconColumns = [
  { title: '差旅单号', slotName: 'tripNo', width: 150 },
  { title: '报销单号', slotName: 'reportNo', width: 160 },
  { title: '差旅金额', slotName: 'tripAmount', width: 110 },
  { title: '报销金额', slotName: 'reportAmount', width: 110 },
  { title: '发票金额', slotName: 'invoiceAmount', width: 110 },
  { title: '差额', slotName: 'diff', width: 110 },
  { title: '状态', slotName: 'status', width: 90 },
]

const reconSummary = computed(
  () => reconciliation.value?.summary || { total: 0, balanced: 0, unbalanced: 0, diffAmount: '0.00' },
)

function onUnbalancedToggle() {
  loadReconciliation(false)
}
</script>

<style scoped lang="less">
.ops-note {
  margin-bottom: 12px;
  line-height: 1.6;
}

/* ---------- 指标卡 ---------- */
.metric-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.metric-grid .tea-block + .tea-block {
  margin-top: 0;
}

.metric-card {
  padding: 14px 16px;
  min-width: 0;
  min-height: 96px;
}

.metric-title {
  font-size: 13px;
  color: var(--tea-text-3);
}

.metric-value {
  margin-top: 6px;
  font-size: 26px;
  line-height: 1.2;
  font-weight: 600;
  color: var(--tea-text-1);
  font-variant-numeric: tabular-nums;
}

.metric-unit {
  margin-left: 4px;
  font-size: 12px;
  font-weight: 400;
  color: var(--tea-text-3);
}

.metric-note {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.5;
}

/* ---------- 两栏卡片 ---------- */
.ops-two {
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
  gap: 12px;
  margin-top: 12px;
}

.ops-two .tea-block + .tea-block {
  margin-top: 0;
}

.block-sub {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 400;
}

.block-head {
  margin-bottom: 12px;
}

.block-head .tea-block-title {
  margin-bottom: 0;
}

.block-error {
  margin: 8px 0;
}

.ops-block {
  margin-top: 12px;
}

/* ---------- 纯 CSS 柱状图 ---------- */
.trend-chart {
  display: flex;
  align-items: flex-end;
  gap: 6px;
  height: 180px;
  padding-top: 8px;
}

.trend-col {
  flex: 1;
  height: 100%;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  align-items: center;
  gap: 4px;
}

.trend-bar {
  width: 72%;
  min-height: 4px;
  background: #4080ff;
  border-radius: 2px 2px 0 0;
}

.trend-col:hover .trend-bar {
  background: var(--tea-primary);
}

.trend-label {
  font-size: 10px;
  color: var(--tea-text-3);
  white-space: nowrap;
  transform: scale(0.92);
}

/* ---------- 供应商健康 ---------- */
.health-row {
  display: grid;
  grid-template-columns: minmax(110px, 1.2fr) auto 76px minmax(120px, 1fr) auto;
  align-items: center;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px dashed var(--tea-border);
  font-size: 13px;
}

.health-row:last-of-type {
  border-bottom: none;
}

.health-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 500;
  min-width: 0;
}

.health-latency,
.health-time {
  white-space: nowrap;
  font-size: 12px;
}

.health-hint {
  margin-top: 8px;
  font-size: 12px;
}

/* ---------- 对账 ---------- */
.recon-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}

.recon-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 14px;
  background: var(--tea-split);
  border-radius: var(--tea-radius);
}

.recon-stat-label {
  font-size: 12px;
  color: var(--tea-text-3);
}

.recon-stat-value {
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.recon-stat-value.is-danger {
  color: var(--tea-danger);
}

.recon-diff-danger {
  color: var(--tea-danger);
  font-weight: 500;
}

.recon-diff-ok {
  color: var(--tea-text-2);
}

/* ---------- 抽屉 ---------- */
.drawer-kv {
  grid-template-columns: 82px 1fr;
  row-gap: 8px;
}

.drawer-section-title {
  margin: 18px 0 10px;
  font-size: 14px;
  font-weight: 600;
}

.step-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.step-name {
  font-weight: 500;
}

.step-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 0;
  font-size: 12px;
}

.step-line {
  font-size: 12px;
  line-height: 1.6;
  word-break: break-all;
}

.error-text {
  color: var(--tea-danger);
}

@media (max-width: 1100px) {
  .ops-two {
    grid-template-columns: 1fr;
  }

  .recon-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .metric-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>