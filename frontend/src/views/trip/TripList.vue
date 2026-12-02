<template>
  <div class="tea-page">
    <!-- 标题 + 新建入口 -->
    <div class="tea-page-title">
      <h2>我的差旅</h2>
      <a-button type="primary" @click="goCreate">
        <template #icon><icon-plus /></template>
        新建差旅
      </a-button>
    </div>

    <div class="tea-block">
      <!-- 状态 Tabs（带数量角标）+ 关键字搜索 -->
      <div class="tea-toolbar list-toolbar">
        <a-tabs :active-key="activeStatus" class="status-tabs" @change="onTabChange">
          <a-tab-pane v-for="tab in TABS" :key="tab.value">
            <template #title>
              <span>{{ tab.label }}</span>
              <span v-if="tabCount(tab.value)" class="tab-count">{{ tabCount(tab.value) }}</span>
            </template>
          </a-tab-pane>
        </a-tabs>
        <a-input-search
          v-model="keyword"
          class="keyword-input"
          placeholder="搜索单号 / 事由 / 城市"
          allow-clear
          @search="onSearch"
        />
      </div>

      <a-table
        :data="list"
        :columns="columns"
        :loading="loading"
        :pagination="false"
        :scroll="{ x: 1180 }"
        row-key="tripId"
        :bordered="false"
        class="trip-table"
        @row-click="onRowClick"
      >
        <template #tripNo="{ record }">
          <span class="trip-no">{{ record.tripNo }}</span>
        </template>

        <template #route="{ record }">
          <div class="route-cell">
            <span>{{ record.origin }}</span>
            <icon-arrow-right class="route-arrow" />
            <span>{{ record.destination }}</span>
          </div>
        </template>

        <template #dates="{ record }">
          <div class="date-cell">
            <span>{{ date(record.startDate) }} ~ {{ date(record.endDate) }}</span>
            <span class="tea-muted">{{ dayCount(record.startDate, record.endDate) }} 天</span>
          </div>
        </template>

        <template #budget="{ record }">
          <span>{{ money(record.budgetAmount, record.currency) }}</span>
        </template>

        <template #total="{ record }">
          <span :class="{ 'amount-over': isOverBudget(record) }">
            {{ money(record.totalAmount, record.currency) }}
          </span>
        </template>

        <template #status="{ record }">
          <StatusTag kind="trip" :value="record.status" />
        </template>

        <template #version="{ record }">
          <span class="tea-muted">{{ record.planCardVersion ? `v${record.planCardVersion}` : '未生成' }}</span>
        </template>

        <template #actions="{ record }">
          <div class="action-cell" @click.stop>
            <a-button type="text" size="small" @click="goDetail(record)">详情</a-button>

            <a-popconfirm
              v-if="record.status === 'DRAFT'"
              content="确认提交审批？提交后行程不可再编辑。"
              @ok="onSubmit(record)"
            >
              <a-button type="text" size="small" :loading="busy('submit', record.tripId)">
                提交
              </a-button>
            </a-popconfirm>

            <a-popconfirm
              v-if="record.status === 'APPROVED'"
              :content="`确认后将生成预订订单，金额 ${money(record.totalAmount, record.currency)} 元`"
              @ok="onConfirm(record)"
            >
              <a-button type="text" size="small" :loading="busy('confirm', record.tripId)">
                确认行程
              </a-button>
            </a-popconfirm>

            <a-popconfirm
              v-if="canCancel(record)"
              content="确认取消该差旅？取消后不可恢复。"
              @ok="onCancel(record)"
            >
              <a-button type="text" size="small" status="danger" :loading="busy('cancel', record.tripId)">
                取消
              </a-button>
            </a-popconfirm>
          </div>
        </template>

        <template #empty>
          <a-empty description="暂无差旅记录" />
        </template>
      </a-table>

      <div class="pager">
        <a-pagination
          :current="page"
          :page-size="size"
          :total="total"
          show-total
          show-jumper
          @change="onPageChange"
        />
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { listTrips, submitTrip, cancelTrip, confirmPlanCard } from '@/api/modules/trip'
import { money, date, dayCount } from '@/utils/format'

const router = useRouter()

/** 状态 Tabs：value 为空表示全部 */
const TABS = [
  { value: '', label: '全部' },
  { value: 'DRAFT', label: '草稿' },
  { value: 'APPROVING', label: '审批中' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'BOOKED', label: '已预订' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'CANCELLED', label: '已取消' },
]

const list = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const activeStatus = ref('')
const keyword = ref('')
const loading = ref(false)
/** 各状态数量（来自一次全量查询，用于 Tabs 角标） */
const counts = ref({})
/** 行内操作 loading：key = `${action}-${tripId}` */
const actionLoading = ref({})

const columns = [
  { title: '单号', dataIndex: 'tripNo', slotName: 'tripNo', width: 160 },
  { title: '事由', dataIndex: 'purpose', ellipsis: true, tooltip: true, width: 180 },
  { title: '行程', dataIndex: 'origin', slotName: 'route', width: 150 },
  { title: '日期 / 天数', dataIndex: 'startDate', slotName: 'dates', width: 190 },
  { title: '预算（元）', dataIndex: 'budgetAmount', slotName: 'budget', align: 'right', width: 110 },
  { title: '实际（元）', dataIndex: 'totalAmount', slotName: 'total', align: 'right', width: 110 },
  { title: '状态', dataIndex: 'status', slotName: 'status', width: 100 },
  { title: '卡片版本', dataIndex: 'planCardVersion', slotName: 'version', width: 100 },
  { title: '操作', dataIndex: 'tripId', slotName: 'actions', width: 250 },
]

function tabCount(status) {
  if (!status) return Object.values(counts.value).reduce((sum, n) => sum + n, 0)
  return counts.value[status] || 0
}

function busy(action, tripId) {
  return !!actionLoading.value[`${action}-${tripId}`]
}

function isOverBudget(record) {
  return Number(record.totalAmount || 0) > Number(record.budgetAmount || 0)
}

function canCancel(record) {
  return !['COMPLETED', 'CANCELLED'].includes(record.status)
}

/** 查询当前页列表 */
async function loadList() {
  loading.value = true
  try {
    const params = { page: page.value, size: size.value }
    if (activeStatus.value) params.status = activeStatus.value
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    const res = await listTrips(params)
    list.value = Array.isArray(res?.list) ? res.list : []
    total.value = Number(res?.total || 0)
  } finally {
    loading.value = false
  }
}

/** 查询全量数据统计各状态数量（Tabs 角标） */
async function loadCounts() {
  try {
    const res = await listTrips({ page: 1, size: 200 }, { silent: true })
    const rows = Array.isArray(res?.list) ? res.list : []
    counts.value = rows.reduce((acc, item) => {
      acc[item.status] = (acc[item.status] || 0) + 1
      return acc
    }, {})
  } catch (e) {
    counts.value = {}
  }
}

async function refreshAll() {
  await Promise.all([loadList(), loadCounts()])
}

function onTabChange(key) {
  activeStatus.value = String(key || '')
  page.value = 1
  loadList()
}

function onSearch() {
  page.value = 1
  loadList()
}

function onPageChange(current) {
  page.value = current
  loadList()
}

function goCreate() {
  router.push('/workbench?new=1')
}

function goDetail(record) {
  router.push(`/trips/${record.tripId}`)
}

function onRowClick(record) {
  goDetail(record)
}

/** 提交审批 */
async function onSubmit(record) {
  const key = `submit-${record.tripId}`
  if (actionLoading.value[key]) return
  actionLoading.value[key] = true
  try {
    await submitTrip(record.tripId)
    Message.success('已提交审批')
    await refreshAll()
  } finally {
    actionLoading.value[key] = false
  }
}

/** 取消差旅 */
async function onCancel(record) {
  const key = `cancel-${record.tripId}`
  if (actionLoading.value[key]) return
  actionLoading.value[key] = true
  try {
    await cancelTrip(record.tripId)
    Message.success('差旅已取消')
    await refreshAll()
  } finally {
    actionLoading.value[key] = false
  }
}

/** 确认行程卡片（APPROVED → BOOKED） */
async function onConfirm(record) {
  const key = `confirm-${record.tripId}`
  if (actionLoading.value[key]) return
  actionLoading.value[key] = true
  try {
    await confirmPlanCard(record.tripId, { planCardVersion: record.planCardVersion })
    Message.success('行程已确认，已生成预订订单')
    await refreshAll()
  } finally {
    actionLoading.value[key] = false
  }
}

onMounted(refreshAll)
</script>

<style scoped lang="less">
.list-toolbar {
  align-items: flex-end;
}

.status-tabs {
  flex: 1;
  min-width: 0;
}

.status-tabs :deep(.arco-tabs-content) {
  display: none;
}

.tab-count {
  display: inline-block;
  min-width: 18px;
  margin-left: 4px;
  padding: 0 5px;
  border-radius: 9px;
  background: var(--tea-split);
  color: var(--tea-text-3);
  font-size: 12px;
  line-height: 18px;
  text-align: center;
}

.keyword-input {
  width: 240px;
  margin-bottom: 4px;
}

.trip-table {
  cursor: pointer;
}

.trip-no {
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 12px;
  color: var(--tea-text-2);
}

.route-cell {
  display: flex;
  align-items: center;
  gap: 4px;
}

.route-arrow {
  color: var(--tea-text-3);
  font-size: 12px;
}

.date-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
  font-size: 13px;
}

.amount-over {
  color: var(--tea-danger);
  font-weight: 600;
}

.action-cell {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-wrap: wrap;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>