<template>
  <div class="tea-page">
    <!-- 顶部：返回 + 单号 + 状态 + 操作 -->
    <div class="tea-page-title">
      <div class="title-left">
        <a-button type="text" class="back-btn" @click="goBack">
          <template #icon><icon-arrow-left /></template>
          返回
        </a-button>
        <h2>{{ trip?.tripNo || '差旅详情' }}</h2>
        <StatusTag v-if="trip" kind="trip" :value="trip.status" />
        <span v-if="trip" class="sub">{{ trip.purpose }}</span>
      </div>
      <div v-if="trip" class="title-actions">
        <a-popconfirm
          v-if="trip.status === 'DRAFT'"
          content="确认提交审批？提交后行程不可再编辑。"
          @ok="onSubmit"
        >
          <a-button type="primary" :loading="actionLoading.submit">提交审批</a-button>
        </a-popconfirm>
        <a-popconfirm v-if="canCancel" content="确认取消该差旅？取消后不可恢复。" @ok="onCancel">
          <a-button status="danger" :loading="actionLoading.cancel">取消差旅</a-button>
        </a-popconfirm>
        <a-button @click="goExpenses">
          <template #icon><icon-file /></template>
          一键报销
        </a-button>
      </div>
    </div>

    <!-- 差旅不存在 -->
    <a-result v-if="notFound" status="404" title="差旅不存在" subtitle="链接可能有误，或该差旅已被删除">
      <template #extra>
        <a-button type="primary" @click="goBack">返回差旅列表</a-button>
      </template>
    </a-result>

    <a-spin v-else :loading="loading" class="detail-spin" tip="加载差旅详情…">
      <template v-if="trip">
        <!-- ==================== 基本信息 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">基本信息</div>
          <dl class="tea-kv">
            <dt>出差事由</dt>
            <dd>{{ trip.purpose || '-' }}</dd>
            <dt>差旅类型</dt>
            <dd>
              <a-tag size="small" :bordered="false">{{ typeLabel }}</a-tag>
            </dd>
            <dt>城市等级</dt>
            <dd>
              <a-tag size="small" :bordered="false">{{ cityLevelLabel }}</a-tag>
            </dd>
            <dt>出发 / 目的</dt>
            <dd>{{ trip.origin }} → {{ trip.destination }}</dd>
            <dt>行程日期</dt>
            <dd>{{ date(trip.startDate) }} ~ {{ date(trip.endDate) }}（{{ days }} 天）</dd>
            <dt>预算 / 实际</dt>
            <dd>
              预算 <b>{{ money(trip.budgetAmount, trip.currency) }}</b> 元 / 实际
              <b>{{ money(trip.totalAmount, trip.currency) }}</b> 元
            </dd>
            <dt>超标原因</dt>
            <dd>{{ trip.overLimitReason || '-' }}</dd>
            <dt>创建时间</dt>
            <dd class="tea-muted">{{ datetime(trip.createdAt) }}</dd>
          </dl>
        </div>

        <!-- ==================== 行程卡片（plan-card 聚合视图） ==================== -->
        <PlanCard
          :plan-card="planCard"
          :loading="cardLoading"
          :confirm-loading="confirming"
          @confirm="onConfirm"
          @refresh="onRefresh"
          @edit="onEdit"
        />

        <!-- ==================== 行程段时间线 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>行程段</span>
            <span class="tea-muted">{{ segments.length }} 段</span>
          </div>
          <a-timeline v-if="segments.length">
            <a-timeline-item
              v-for="(seg, index) in segments"
              :key="`${seg.type}-${index}`"
              :dot-color="segmentMeta(seg).dot"
            >
              <div class="seg-head">
                <a-tag size="small" :color="segmentMeta(seg).color">{{ segmentMeta(seg).label }}</a-tag>
                <span class="seg-title">{{ segmentTitle(seg) }}</span>
                <span class="seg-amount">{{ money(seg.amount ?? seg.price, trip.currency) }} 元</span>
              </div>
              <div class="tea-muted seg-meta">{{ segmentMetaText(seg) }}</div>
            </a-timeline-item>
          </a-timeline>
          <div v-else class="tea-empty">暂无行程段</div>
        </div>

        <!-- ==================== 审批记录 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>审批记录</span>
            <span class="tea-muted">{{ approvals.length }} 条</span>
          </div>
          <a-timeline v-if="approvals.length">
            <a-timeline-item
              v-for="item in approvals"
              :key="item.approvalId"
              :dot-color="approvalDot(item)"
            >
              <div class="appr-head">
                <StatusTag kind="approvalNode" :value="item.node" />
                <span class="appr-user">{{ item.assigneeName || `审批人 #${item.assigneeId || '-'}` }}</span>
                <StatusTag kind="approvalItem" :value="item.status" />
                <StatusTag v-if="item.action" kind="approvalAction" :value="item.action" />
                <span class="tea-muted appr-time">
                  {{ item.decidedAt ? datetime(item.decidedAt) : datetime(item.createdAt) }}
                </span>
              </div>
              <div class="appr-opinion" :class="{ 'tea-muted': !item.opinion }">
                {{ item.opinion ? `意见：${item.opinion}` : '等待审批中' }}
              </div>
            </a-timeline-item>
          </a-timeline>
          <div v-else class="tea-empty">尚无审批记录（草稿提交审批后生成）</div>
        </div>

        <!-- ==================== 已有订单 ==================== -->
        <div v-if="bookings.length" class="tea-block">
          <div class="tea-block-title">
            <span>已有订单</span>
            <span class="tea-muted">{{ bookings.length }} 笔</span>
          </div>
          <a-table
            :data="bookings"
            :columns="bookingColumns"
            :pagination="false"
            row-key="id"
            size="small"
            :bordered="false"
          >
            <template #bStatus="{ record }">
              <StatusTag kind="booking" :value="record.status" />
            </template>
            <template #bAmount="{ record }">
              <span>{{ money(record.amount, record.currency) }}</span>
            </template>
          </a-table>
        </div>
      </template>
    </a-spin>

    <!-- ==================== 编辑行程（仅草稿可改） ==================== -->
    <a-modal
      v-model:visible="editVisible"
      title="编辑行程"
      :ok-loading="editLoading"
      :on-before-ok="saveEdit"
      :width="520"
      unmount-on-close
    >
      <a-form :model="editForm" layout="vertical">
        <a-form-item label="出差事由" required>
          <a-input v-model="editForm.purpose" placeholder="请填写出差事由" :max-length="100" />
        </a-form-item>
        <a-form-item label="行程日期" required>
          <a-range-picker v-model="editForm.range" value-format="YYYY-MM-DD" :allow-clear="false" />
        </a-form-item>
        <a-form-item label="预算（元）">
          <a-input-number v-model="editForm.budgetAmount" :min="0" :precision="2" placeholder="预算金额" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import PlanCard from '@/components/PlanCard.vue'
import {
  getTrip,
  getPlanCard,
  confirmPlanCard,
  submitTrip,
  cancelTrip,
  updateTrip,
} from '@/api/modules/trip'
import { money, date, datetime, dayCount } from '@/utils/format'
import { tagOf } from '@/utils/status'

const route = useRoute()
const router = useRouter()
const tripId = computed(() => route.params.id)

const trip = ref(null)
const planCard = ref(null)
const loading = ref(false)
const cardLoading = ref(false)
const confirming = ref(false)
const notFound = ref(false)
const actionLoading = reactive({ submit: false, cancel: false })

const editVisible = ref(false)
const editLoading = ref(false)
const editForm = reactive({ purpose: '', range: [], budgetAmount: null })

/* ------------------------------ 只读派生数据 ------------------------------ */
const segments = computed(() => (Array.isArray(trip.value?.segments) ? trip.value.segments : []))
const approvals = computed(() => (Array.isArray(trip.value?.approvals) ? trip.value.approvals : []))
const bookings = computed(() => (Array.isArray(trip.value?.bookings) ? trip.value.bookings : []))
const days = computed(() => dayCount(trip.value?.startDate, trip.value?.endDate))
const typeLabel = computed(() =>
  trip.value?.tripType ? tagOf('tripType', trip.value.tripType).label : '-',
)
const cityLevelLabel = computed(() =>
  trip.value?.cityLevel ? tagOf('cityLevel', trip.value.cityLevel).label : '-',
)
const canCancel = computed(() =>
  trip.value ? !['COMPLETED', 'CANCELLED'].includes(trip.value.status) : false,
)

/** 行程段类型展示配置（契约 type ∈ FLIGHT/HOTEL/CAR/TRAIN） */
const SEGMENT_META = {
  FLIGHT: { label: '机票', color: 'arcoblue', dot: '#165dff' },
  HOTEL: { label: '酒店', color: 'green', dot: '#00b42a' },
  CAR: { label: '用车', color: 'orange', dot: '#ff7d00' },
  TRAIN: { label: '火车', color: 'purple', dot: '#722ed1' },
}

function segmentMeta(seg = {}) {
  return SEGMENT_META[seg.type] || { label: '行程', color: 'gray', dot: '#86909c' }
}

function segmentTitle(seg = {}) {
  if (seg.type === 'HOTEL') return seg.hotelName || seg.city || '酒店'
  const from = seg.fromCity || seg.from || ''
  const to = seg.toCity || seg.to || ''
  return from && to ? `${from} → ${to}` : seg.from || seg.to || '行程'
}

function segmentMetaText(seg = {}) {
  const parts = []
  if (seg.type === 'FLIGHT') parts.push(seg.airline, seg.flightNo, seg.cabin)
  if (seg.type === 'TRAIN') parts.push(seg.trainNo, seg.seatClass)
  if (seg.type === 'CAR') parts.push(seg.carType)
  if (seg.type === 'HOTEL') {
    parts.push(`${date(seg.checkIn)} ~ ${date(seg.checkOut)}`, `${seg.nights || 1} 晚`, seg.roomType)
  }
  if (seg.type !== 'HOTEL') {
    if (seg.startTime) parts.push(datetime(seg.startTime))
    if (seg.endTime) parts.push(datetime(seg.endTime, 'HH:mm'))
  }
  return parts.filter(Boolean).join(' · ') || '-'
}

function approvalDot(item = {}) {
  if (['APPROVED', 'AUTO_APPROVED'].includes(item.status)) return '#00b42a'
  if (['REJECTED', 'AUTO_REJECTED', 'RETURNED'].includes(item.status)) return '#f53f3f'
  if (['PENDING', 'HOLDING', 'DELEGATED'].includes(item.status)) return '#ff7d00'
  return '#86909c'
}

const bookingColumns = [
  { title: '订单号', dataIndex: 'orderNo', width: 190 },
  { title: '预订内容', dataIndex: 'title', ellipsis: true, tooltip: true },
  { title: '供应商', dataIndex: 'supplierName', width: 110 },
  { title: '状态', dataIndex: 'status', slotName: 'bStatus', width: 100 },
  { title: '金额（元）', dataIndex: 'amount', slotName: 'bAmount', align: 'right', width: 110 },
]

/* ------------------------------ 数据加载 ------------------------------ */
async function loadDetail() {
  loading.value = true
  try {
    const data = await getTrip(tripId.value, { silent: true })
    trip.value = data
    notFound.value = false
  } catch (err) {
    trip.value = null
    if (err?.code === 404 || err?.code === 20001) {
      notFound.value = true
    } else {
      Message.error(err?.message || '差旅详情加载失败')
    }
  } finally {
    loading.value = false
  }
}

async function loadCard(params = {}) {
  cardLoading.value = true
  try {
    planCard.value = await getPlanCard(tripId.value, params, { silent: true })
  } catch (err) {
    planCard.value = null
    if (err?.code !== 404) Message.error(err?.message || '行程卡片加载失败')
  } finally {
    cardLoading.value = false
  }
}

async function reloadAll() {
  await Promise.all([loadDetail(), loadCard()])
}

onMounted(reloadAll)

/* ------------------------------ 顶部操作 ------------------------------ */
function goBack() {
  router.push('/trips')
}

function goExpenses() {
  router.push('/expenses/reports')
}

async function onSubmit() {
  if (actionLoading.submit) return
  actionLoading.submit = true
  try {
    await submitTrip(tripId.value)
    Message.success('已提交审批')
    await reloadAll()
  } finally {
    actionLoading.submit = false
  }
}

async function onCancel() {
  if (actionLoading.cancel) return
  actionLoading.cancel = true
  try {
    await cancelTrip(tripId.value)
    Message.success('差旅已取消')
    await reloadAll()
  } finally {
    actionLoading.cancel = false
  }
}

/* ------------------------------ 行程卡片事件 ------------------------------ */
/** 确认行程：POST plan-card/confirm 后重新拉取卡片（版本号会 +1） */
async function onConfirm(payload = {}) {
  if (confirming.value) return
  confirming.value = true
  try {
    const res = await confirmPlanCard(tripId.value, payload)
    Message.success(
      res?.planCardVersion ? `行程已确认（卡片 v${res.planCardVersion}）` : '行程已确认',
    )
    await reloadAll()
  } finally {
    confirming.value = false
  }
}

/** 重新比价：带新 searchId 重新请求，mock 会随机让某供应商超时降级或改价 */
async function onRefresh() {
  if (cardLoading.value) return
  await loadCard({ searchId: `s_${tripId.value}_${Date.now().toString(36)}` })
  Message.success('已重新比价，报价已更新')
}

/** 编辑行程：仅草稿可改，改完 PUT 更新并刷新卡片 */
function onEdit() {
  if (!trip.value) return
  if (trip.value.status !== 'DRAFT') {
    Message.warning('仅草稿状态可编辑行程')
    return
  }
  editForm.purpose = trip.value.purpose || ''
  editForm.range = [trip.value.startDate, trip.value.endDate]
  editForm.budgetAmount = Number(trip.value.budgetAmount || 0)
  editVisible.value = true
}

async function saveEdit() {
  if (!String(editForm.purpose || '').trim()) {
    Message.warning('请填写出差事由')
    return false
  }
  if (!Array.isArray(editForm.range) || editForm.range.length !== 2) {
    Message.warning('请选择行程日期')
    return false
  }
  editLoading.value = true
  try {
    await updateTrip(tripId.value, {
      purpose: String(editForm.purpose).trim(),
      startDate: editForm.range[0],
      endDate: editForm.range[1],
      budgetAmount: editForm.budgetAmount,
    })
    Message.success('行程已更新')
    await reloadAll()
    return true
  } catch (err) {
    return false
  } finally {
    editLoading.value = false
  }
}
</script>

<style scoped lang="less">
.title-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.back-btn {
  flex: none;
}

.title-left h2 {
  white-space: nowrap;
}

.title-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.detail-spin {
  display: block;
  width: 100%;
}

.seg-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.seg-title {
  font-weight: 600;
  color: var(--tea-text-1);
}

.seg-amount {
  margin-left: auto;
  font-weight: 600;
}

.seg-meta {
  margin-top: 2px;
  line-height: 1.6;
}

.appr-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.appr-user {
  font-weight: 600;
}

.appr-time {
  margin-left: auto;
}

.appr-opinion {
  margin-top: 4px;
  line-height: 1.6;
}
</style>