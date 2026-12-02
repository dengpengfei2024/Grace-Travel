<template>
  <div class="tea-page">
    <!-- 页头：标题 + 主要入口 -->
    <div class="tea-page-title">
      <h2>
        我的报销
        <span class="sub">共 {{ counts.ALL || 0 }} 张单据</span>
      </h2>
      <div class="tea-gap-8">
        <a-button type="primary" @click="openCreateModal">
          <template #icon><icon-plus /></template>
          新建报销单
        </a-button>
        <a-button @click="openQuickModal">
          <template #icon><icon-thunderbolt /></template>
          一键报销（从差旅）
        </a-button>
      </div>
    </div>

    <div class="tea-block">
      <!-- 状态页签：数量角标来自全量列表统计 -->
      <a-tabs v-model:active-key="activeTab" @change="handleTabChange">
        <a-tab-pane v-for="tab in tabs" :key="tab.key">
          <template #title>
            <span>{{ tab.label }}</span>
            <span v-if="counts[tab.key]" class="tab-count">{{ counts[tab.key] }}</span>
          </template>
        </a-tab-pane>
      </a-tabs>

      <!-- 筛选区 -->
      <div class="tea-toolbar filter-bar">
        <div class="tea-gap-8">
          <a-input
            v-model="filters.keyword"
            placeholder="搜索单号 / 事由 / 差旅编号"
            allow-clear
            class="keyword-input"
            @press-enter="handleSearch"
          >
            <template #prefix><icon-search /></template>
          </a-input>
          <a-range-picker
            v-model="filters.dateRange"
            value-format="YYYY-MM-DD"
            :placeholder="['提交开始日期', '提交结束日期']"
            class="range-picker"
            allow-clear
          />
          <a-button type="primary" :loading="loading" @click="handleSearch">查询</a-button>
          <a-button @click="handleReset">重置</a-button>
        </div>
        <span class="tea-muted">共 {{ total }} 条记录</span>
      </div>

      <!-- 列表 -->
      <a-table
        :data="rows"
        :columns="columns"
        :loading="loading"
        :pagination="false"
        row-key="reportId"
        :bordered="false"
        class="tea-table-dense"
      >
        <template #reportNo="{ record }">
          <a-link class="cell-no" @click="goDetail(record)">{{ record.reportNo }}</a-link>
        </template>
        <template #title="{ record }">
          <div class="cell-title">{{ record.title || '-' }}</div>
          <div class="tea-muted">{{ record.tripTitle || '-' }}</div>
        </template>
        <template #trip="{ record }">
          <a-link v-if="record.tripId" @click="goTrip(record)">
            {{ record.tripNo || record.tripId }}
          </a-link>
          <span v-else class="tea-muted">-</span>
        </template>
        <template #amount="{ record }">
          <span class="amount">¥{{ money(record.totalAmount) }}</span>
        </template>
        <template #itemCount="{ record }">
          <span class="tea-muted">{{ record.itemCount || 0 }} 项</span>
        </template>
        <template #status="{ record }">
          <StatusTag kind="report" :value="record.status" />
        </template>
        <template #submittedAt="{ record }">
          <span class="tea-muted">{{ datetime(record.submittedAt) }}</span>
        </template>
        <template #node="{ record }">
          <span v-if="record.approvalNode">{{ nodeLabel(record.approvalNode) }}</span>
          <span v-else class="tea-muted">-</span>
        </template>
        <template #actions="{ record }">
          <div class="row-actions">
            <a-link @click="goDetail(record)">查看</a-link>
            <a-link v-if="record.status === 'DRAFT'" @click="goEdit(record)">编辑</a-link>
            <a-popconfirm
              v-if="canSubmitRow(record)"
              content="提交后将进入审批流程，确认提交？"
              @before-ok="() => handleSubmit(record)"
            >
              <a-link :loading="isActioning(record.reportId, 'submit')">提交</a-link>
            </a-popconfirm>
            <a-popconfirm
              v-if="canWithdrawRow(record)"
              content="撤回后单据回到草稿，需重新提交审批，确认撤回？"
              @before-ok="() => handleWithdraw(record)"
            >
              <a-link :loading="isActioning(record.reportId, 'withdraw')">撤回</a-link>
            </a-popconfirm>
            <a-link
              :loading="isActioning(record.reportId, 'export')"
              @click="handleExport(record)"
            >
              导出
            </a-link>
          </div>
        </template>
        <template #empty>
          <a-empty description="暂无符合条件的报销单" />
        </template>
      </a-table>

      <div class="pager">
        <a-pagination
          :current="pagination.page"
          :page-size="pagination.size"
          :total="total"
          :show-total="true"
          :show-page-size="true"
          :page-size-options="[10, 20, 50]"
          @change="handlePageChange"
          @page-size-change="handlePageSizeChange"
        />
      </div>
    </div>

    <!-- 新建报销单：选择已完成差旅，按 tripId 幂等生成 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建报销单"
      :on-before-ok="handleCreate"
      ok-text="生成报销单"
      cancel-text="取消"
      :mask-closable="false"
    >
      <a-form :model="createForm" layout="vertical">
        <a-form-item label="选择已完成差旅" required>
          <a-select
            v-model="createForm.tripId"
            placeholder="请选择需要报销的差旅"
            :loading="tripLoading"
            allow-search
          >
            <a-option v-for="trip in tripOptions" :key="trip.tripId" :value="trip.tripId">
              {{ trip.tripNo }} · {{ trip.purpose }}
              <span v-if="trip.destination">（{{ trip.destination }}）</span>
            </a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="自动归集行程费用">
          <a-switch v-model="createForm.autoCollect" />
          <span class="field-tip">开启后按行程明细自动生成费用项并标出缺票项</span>
        </a-form-item>
        <div class="tea-risk is-info">
          <icon-info-circle />
          <span>同一差旅重复创建会直接复用已有报销单，不会产生重复单据。</span>
        </div>
      </a-form>
    </a-modal>

    <!-- 一键报销：先预检（dryRun），再落库并跳转详情 -->
    <a-modal
      v-model:visible="quickVisible"
      title="一键报销（从差旅）"
      :on-before-ok="handleQuickConfirm"
      :ok-text="quickPreview?.reportId ? '打开报销单' : '生成报销单'"
      cancel-text="取消"
      :mask-closable="false"
      :width="600"
    >
      <a-form layout="vertical">
        <a-form-item label="选择已完成差旅" required>
          <a-select
            v-model="quickTripId"
            placeholder="请选择需要一键报销的差旅"
            :loading="tripLoading"
            allow-search
            @change="handleQuickPreview"
          >
            <a-option v-for="trip in tripOptions" :key="trip.tripId" :value="trip.tripId">
              {{ trip.tripNo }} · {{ trip.purpose }}
            </a-option>
          </a-select>
        </a-form-item>
      </a-form>

      <a-spin :loading="quickLoading" class="quick-preview">
        <div v-if="quickPreview" class="preview-card">
          <div class="preview-head">
            <span>预检结果</span>
            <span class="preview-total">¥{{ money(quickPreview.totalAmount) }}</span>
          </div>
          <div class="tea-gap-8 preview-tags">
            <a-tag v-for="(item, index) in quickPreview.items" :key="index" color="gray">
              {{ categoryLabel(item.category) }} ¥{{ money(item.amount) }}
              <span :class="item.invoiceMatched ? 'ok' : 'warn'">
                {{ item.invoiceMatched ? '已匹配' : '缺票' }}
              </span>
            </a-tag>
          </div>
          <div v-if="quickPreview.reportId" class="tea-risk is-info">
            <icon-info-circle />
            <div>
              <div class="tea-risk-title">该差旅已有报销单</div>
              <div>系统按 tripId 幂等匹配到已有单据，确认后将直接打开，不会重复生成。</div>
            </div>
          </div>
          <div v-else-if="quickPreview.missingInvoices?.length" class="tea-risk is-warning">
            <icon-exclamation-circle />
            <div>
              <div class="tea-risk-title">
                预检发现 {{ quickPreview.missingInvoices.length }} 项待补票
              </div>
              <div>生成报销单后需补齐发票才能提交审批。</div>
            </div>
          </div>
          <div v-else class="tea-risk is-success">
            <icon-check-circle />
            <span>预检通过，无缺票阻断项。</span>
          </div>
        </div>
        <a-empty v-else description="选择差旅后自动预检费用与缺票情况" />
      </a-spin>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { money, datetime } from '@/utils/format'
import { tagOf } from '@/utils/status'
import { USE_MOCK } from '@/api/request'
import {
  listReports,
  submitReport,
  withdrawReport,
  exportReportPdf,
  createReport,
  quickReimburse,
  listCompletedTrips,
} from '@/api/modules/expense'

/**
 * 我的报销列表
 * - 页签按状态过滤，角标数量用全量列表统计（Mock 数据量小，一次拉 100 条足够）
 * - 关键字 / 提交时间范围由 Mock 扩展支持，真实后端忽略这两个参数
 * - 提交 / 撤回用 Popconfirm 二次确认，操作成功后刷新列表与页签计数
 */
const router = useRouter()

/* ---------------- 页签与筛选 ---------------- */
const tabs = [
  { key: 'ALL', label: '全部', statuses: [] },
  { key: 'DRAFT', label: '草稿', statuses: ['DRAFT'] },
  { key: 'APPROVING', label: '审批中', statuses: ['SUBMITTED', 'APPROVING'] },
  { key: 'NEED_SUPPLEMENT', label: '待补材料', statuses: ['NEED_SUPPLEMENT'] },
  { key: 'APPROVED', label: '已通过', statuses: ['APPROVED'] },
  { key: 'PAID', label: '已打款', statuses: ['PAID'] },
  { key: 'RETURNED', label: '已退回', statuses: ['RETURNED'] },
]

const activeTab = ref('ALL')
const filters = reactive({ keyword: '', dateRange: [] })
const pagination = reactive({ page: 1, size: 10 })
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const counts = ref({})
const actioning = ref({})

const columns = [
  { title: '单号', dataIndex: 'reportNo', slotName: 'reportNo', width: 150 },
  { title: '事由', dataIndex: 'title', slotName: 'title', ellipsis: true, tooltip: true },
  { title: '关联差旅', dataIndex: 'tripNo', slotName: 'trip', width: 150 },
  { title: '金额', dataIndex: 'totalAmount', slotName: 'amount', width: 120 },
  { title: '费用项', dataIndex: 'itemCount', slotName: 'itemCount', width: 90 },
  { title: '状态', dataIndex: 'status', slotName: 'status', width: 100 },
  { title: '提交时间', dataIndex: 'submittedAt', slotName: 'submittedAt', width: 150 },
  { title: '当前节点', dataIndex: 'approvalNode', slotName: 'node', width: 110 },
  { title: '操作', slotName: 'actions', width: 230 },
]

/** 当前页签对应的后端 status 参数（多值逗号分隔） */
const queryStatus = computed(() => {
  const tab = tabs.find((t) => t.key === activeTab.value)
  return tab && tab.statuses.length ? tab.statuses.join(',') : undefined
})

function nodeLabel(node) {
  return tagOf('approvalNode', node).label
}

function categoryLabel(category) {
  return tagOf('expenseCategory', category).label
}

/* ---------------- 数据加载 ---------------- */
async function loadList() {
  loading.value = true
  try {
    const res = await listReports({
      status: queryStatus.value,
      keyword: filters.keyword || undefined,
      startDate: filters.dateRange?.[0] || undefined,
      endDate: filters.dateRange?.[1] || undefined,
      page: pagination.page,
      size: pagination.size,
    })
    rows.value = res?.list || []
    total.value = res?.total || 0
  } catch (e) {
    // 错误提示已由 request 拦截器统一处理，这里保留页面可用
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

/** 全量拉一次统计各状态数量（页签角标） */
async function loadCounts() {
  try {
    const res = await listReports({
      page: 1,
      size: 100,
      keyword: filters.keyword || undefined,
      startDate: filters.dateRange?.[0] || undefined,
      endDate: filters.dateRange?.[1] || undefined,
    })
    const all = res?.list || []
    const map = {
      ALL: all.length,
      DRAFT: 0,
      APPROVING: 0,
      NEED_SUPPLEMENT: 0,
      APPROVED: 0,
      PAID: 0,
      RETURNED: 0,
    }
    all.forEach((row) => {
      if (row.status === 'SUBMITTED' || row.status === 'APPROVING') map.APPROVING += 1
      else if (map[row.status] !== undefined) map[row.status] += 1
    })
    counts.value = map
  } catch (e) {
    counts.value = {}
  }
}

async function refresh() {
  await Promise.all([loadCounts(), loadList()])
}

function handleTabChange() {
  pagination.page = 1
  loadList()
}

function handleSearch() {
  pagination.page = 1
  refresh()
}

function handleReset() {
  filters.keyword = ''
  filters.dateRange = []
  pagination.page = 1
  refresh()
}

function handlePageChange(page) {
  pagination.page = page
  loadList()
}

function handlePageSizeChange(size) {
  pagination.size = size
  pagination.page = 1
  loadList()
}

/* ---------------- 行操作 ---------------- */
function isActioning(reportId, type) {
  return Boolean(actioning.value[`${reportId}:${type}`])
}

function setAction(reportId, type, value) {
  actioning.value[`${reportId}:${type}`] = value
}

function canSubmitRow(row) {
  return ['DRAFT', 'RETURNED'].includes(row.status)
}

function canWithdrawRow(row) {
  return row.status === 'APPROVING'
}

function goDetail(row) {
  router.push({ name: 'ReportDetail', params: { id: row.reportId } })
}

function goEdit(row) {
  router.push({ name: 'ReportDetail', params: { id: row.reportId }, query: { edit: '1' } })
}

function goTrip(row) {
  router.push({ name: 'TripDetail', params: { id: row.tripId } })
}

/** 提交：Popconfirm 的 before-ok 返回 Promise，按钮自动进入 loading */
async function handleSubmit(row) {
  if (isActioning(row.reportId, 'submit')) return false
  setAction(row.reportId, 'submit', true)
  try {
    await submitReport(row.reportId)
    Message.success('提交成功，已进入审批流程')
    await refresh()
    return true
  } catch (e) {
    // 缺票阻断（30008）/ 状态不允许（30007）已由拦截器提示，这里保留弹窗关闭
    return false
  } finally {
    setAction(row.reportId, 'submit', false)
  }
}

async function handleWithdraw(row) {
  if (isActioning(row.reportId, 'withdraw')) return false
  setAction(row.reportId, 'withdraw', true)
  try {
    await withdrawReport(row.reportId)
    Message.success('已撤回，单据回到草稿状态')
    await refresh()
    return true
  } catch (e) {
    return false
  } finally {
    setAction(row.reportId, 'withdraw', false)
  }
}

/** 导出 PDF：Mock 模式给出占位提示，真实后端走 Blob 下载 */
async function handleExport(row) {
  if (isActioning(row.reportId, 'export')) return
  setAction(row.reportId, 'export', true)
  try {
    const res = await exportReportPdf(row.reportId)
    if (USE_MOCK) {
      Message.info('Mock 模式导出为占位文件')
      return
    }
    const blob = res instanceof Blob ? res : res?.data
    if (!blob) {
      Message.warning('导出失败，未获取到文件流')
      return
    }
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `${row.reportNo || 'expense-report'}.pdf`
    link.click()
    URL.revokeObjectURL(url)
    Message.success('导出成功')
  } catch (e) {
    // 统一错误提示已处理
  } finally {
    setAction(row.reportId, 'export', false)
  }
}

/* ---------------- 新建 / 一键报销弹窗 ---------------- */
const FALLBACK_TRIPS = [
  {
    tripId: 5001,
    tripNo: 'TR20261119001',
    purpose: '客户现场实施',
    destination: '上海',
    startDate: '2026-11-24',
    endDate: '2026-11-26',
    budgetAmount: '3000.00',
  },
  {
    tripId: 5002,
    tripNo: 'TR20261119002',
    purpose: '深圳客户方案汇报',
    destination: '深圳',
    startDate: '2026-12-01',
    endDate: '2026-12-03',
    budgetAmount: '2500.00',
  },
  {
    tripId: 5007,
    tripNo: 'TR20261130007',
    purpose: '苏州工厂巡检',
    destination: '苏州',
    startDate: '2026-11-30',
    endDate: '2026-12-01',
    budgetAmount: '2600.00',
  },
]

const tripOptions = ref([])
const tripLoading = ref(false)
let fallbackNotified = false

/** 拉取已完成差旅；差旅域 Mock 未实现时退化为内置演示数据，保证页面可演示 */
async function loadTrips() {
  if (tripLoading.value) return
  tripLoading.value = true
  try {
    const res = await listCompletedTrips()
    const list = (res?.list || []).filter((t) => t.tripId)
    if (list.length) {
      tripOptions.value = list
      return
    }
    tripOptions.value = FALLBACK_TRIPS
    notifyFallback()
  } catch (e) {
    tripOptions.value = FALLBACK_TRIPS
    notifyFallback()
  } finally {
    tripLoading.value = false
  }
}

function notifyFallback() {
  if (fallbackNotified) return
  fallbackNotified = true
  Message.info('未获取到差旅列表，已使用内置演示差旅')
}

/* 新建报销单 */
const createVisible = ref(false)
const createForm = reactive({ tripId: null, autoCollect: true })

function openCreateModal() {
  createForm.tripId = null
  createForm.autoCollect = true
  createVisible.value = true
  loadTrips()
}

async function handleCreate() {
  if (!createForm.tripId) {
    Message.warning('请选择需要报销的差旅')
    return false
  }
  try {
    const detail = await createReport({
      tripId: createForm.tripId,
      autoCollect: createForm.autoCollect,
    })
    Message.success('报销单已生成')
    createVisible.value = false
    refresh()
    router.push({ name: 'ReportDetail', params: { id: detail.reportId } })
    return true
  } catch (e) {
    return false
  }
}

/* 一键报销 */
const quickVisible = ref(false)
const quickTripId = ref(null)
const quickPreview = ref(null)
const quickLoading = ref(false)
const quickSubmitting = ref(false)

function openQuickModal() {
  quickTripId.value = null
  quickPreview.value = null
  quickVisible.value = true
  loadTrips()
}

async function handleQuickPreview(value) {
  quickPreview.value = null
  if (!value) return
  quickLoading.value = true
  try {
    quickPreview.value = await quickReimburse(value, { dryRun: true })
  } catch (e) {
    quickPreview.value = null
  } finally {
    quickLoading.value = false
  }
}

async function handleQuickConfirm() {
  if (!quickTripId.value) {
    Message.warning('请选择需要一键报销的差旅')
    return false
  }
  if (quickSubmitting.value) return false
  quickSubmitting.value = true
  // dryRun 预检返回了 reportId，说明该差旅已存在报销单（tripId 幂等）
  const reuseExisting = Boolean(quickPreview.value?.reportId)
  try {
    const res = await quickReimburse(quickTripId.value, { dryRun: false })
    Message.success(reuseExisting ? '该差旅已有报销单，已为你打开' : '报销单已生成')
    quickVisible.value = false
    refresh()
    if (res?.reportId) {
      router.push({ name: 'ReportDetail', params: { id: res.reportId } })
    }
    return true
  } catch (e) {
    return false
  } finally {
    quickSubmitting.value = false
  }
}

onMounted(() => {
  refresh()
})
</script>

<style scoped lang="less">
.tab-count {
  display: inline-block;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  margin-left: 6px;
  border-radius: 9px;
  background: var(--tea-split);
  color: var(--tea-text-3);
  font-size: 12px;
  line-height: 18px;
  text-align: center;
}

.filter-bar {
  margin: 4px 0 12px;
}

.keyword-input {
  width: 260px;
}

.range-picker {
  width: 280px;
}

.cell-no {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}

.cell-title {
  color: var(--tea-text-1);
  font-weight: 500;
}

.amount {
  font-weight: 600;
  color: var(--tea-text-1);
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.field-tip {
  margin-left: 8px;
  font-size: 12px;
  color: var(--tea-text-3);
}

.quick-preview {
  display: block;
  margin-top: 4px;
}

.preview-card {
  border: 1px solid var(--tea-border);
  border-radius: 4px;
  padding: 12px;
  background: #fafbfc;
}

.preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  font-weight: 600;
}

.preview-total {
  font-size: 18px;
  color: var(--tea-text-1);
}

.preview-tags {
  margin-bottom: 10px;
}

.ok {
  color: var(--tea-success);
  margin-left: 4px;
}

.warn {
  color: var(--tea-warning);
  margin-left: 4px;
}
</style>