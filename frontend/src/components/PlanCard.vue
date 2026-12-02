<template>
  <!-- 行程卡片（plan-card）聚合视图：概览 / 比价 / 合规风险 / 部门预算 / 操作条 -->
  <a-spin :loading="loading" tip="加载行程卡片…" class="plan-card-spin">
    <div class="plan-card">
      <div v-if="!planCard" class="tea-block tea-empty">暂无行程卡片数据</div>

      <template v-else>
        <!-- ==================== 1. 行程概览 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>行程概览</span>
            <span class="title-extra tea-muted">卡片版本 v{{ cardVersion }}</span>
          </div>
          <dl class="tea-kv">
            <dt>出差事由</dt>
            <dd>{{ purposeText }}</dd>
            <dt>出发 / 目的</dt>
            <dd class="tea-gap-8">
              <span>{{ originText }} → {{ destinationText }}</span>
              <a-tag size="small" :bordered="false">{{ cityLevelLabel }}</a-tag>
            </dd>
            <dt>行程日期</dt>
            <dd>{{ dateText }}<span class="tea-muted">（{{ days }} 天）</span></dd>
            <dt>当前状态</dt>
            <dd class="tea-gap-8">
              <StatusTag kind="trip" :value="tripStatus" />
              <a-tag v-if="confirmed" size="small" color="green">已确认</a-tag>
              <a-tag v-else-if="tripStatus === 'APPROVED'" size="small" color="orange">待确认行程</a-tag>
            </dd>
            <dt>预算 / 预估</dt>
            <dd class="tea-gap-8">
              <span>预算 <b>{{ money(budgetAmount, tripCurrency) }}</b> 元</span>
              <span>预估 <b :class="{ 'is-over': isOverBudget }">{{ money(estimatedTotal, tripCurrency) }}</b> 元</span>
              <a-tag v-if="isOverBudget" size="small" color="red">超预算</a-tag>
            </dd>
            <dt>行程段</dt>
            <dd>{{ itineraryCount }} 段<span class="tea-muted">（{{ segmentSummary }}）</span></dd>
          </dl>
        </div>

        <!-- ==================== 2. 供应商比价 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>供应商比价</span>
            <span class="title-extra tea-muted">
              {{ supplierCount }} 家供应商 · 搜索于 {{ searchedAtText }}
            </span>
            <a-button class="title-action" size="small" :loading="loading" @click="emit('refresh')">
              <template #icon><icon-refresh /></template>
              重新比价
            </a-button>
          </div>

          <div v-if="timeoutSupplierNames.length" class="offer-timeout tea-risk">
            {{ timeoutSupplierNames.join('、') }} 超时降级，比价结果可能不完整
          </div>

          <a-table
            v-if="offerRows.length"
            :data="offerRows"
            :columns="offerColumns"
            :pagination="false"
            row-key="quoteId"
            size="small"
            :bordered="false"
          >
            <template #supplier="{ record }">
              <div class="supplier-cell">
                <span class="supplier-name">{{ record.supplierName || supplierName(record.supplier) }}</span>
                <StatusTag
                  v-if="record.supplierStatus"
                  kind="supplierStatus"
                  :value="record.supplierStatus"
                />
              </div>
            </template>

            <template #product="{ record }">
              <div class="product-cell">
                <span>{{ productTitle(record) }}</span>
                <span v-if="record.cabin || record.roomType" class="tea-muted">
                  {{ record.cabin || record.roomType }}
                </span>
              </div>
            </template>

            <template #time="{ record }">
              <span class="tea-muted">{{ timeText(record) }}</span>
            </template>

            <template #duration="{ record }">
              <span class="tea-muted">{{ durationText(record) }}</span>
            </template>

            <template #price="{ record }">
              <div class="price-cell">
                <span class="price-text">{{ money(record.comparablePrice ?? record.price, record.currency) }}</span>
                <a-tag v-if="isBestPrice(record)" size="small" color="green">最低价</a-tag>
              </div>
            </template>

            <template #policy="{ record }">
              <div class="policy-cell">
                <a-tag v-if="record.policyPass === true" size="small" color="green">合规</a-tag>
                <a-tag v-else-if="record.policyPass === false" size="small" color="orange">超标</a-tag>
                <span v-else class="tea-muted">-</span>
                <span v-if="record.policyPass === false && Number(record.excess || 0) > 0" class="excess-text">
                  超 {{ money(record.excess, record.currency) }}
                </span>
              </div>
            </template>

            <template #action="{ record }">
              <a-radio-group
                :model-value="selectedQuoteId"
                @change="(val) => (selectedQuoteId = String(val))"
              >
                <a-radio :value="record.quoteId">选此方案</a-radio>
              </a-radio-group>
            </template>
          </a-table>

          <div v-else class="tea-empty">暂无可用报价，请点击「重新比价」</div>
        </div>

        <!-- ==================== 3. 合规与风险 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>合规与风险</span>
            <span class="title-extra tea-muted">
              预估总额 {{ money(complianceTotal, tripCurrency) }} 元 · 差标内
              {{ money(complianceAllowed, tripCurrency) }} 元
            </span>
          </div>

          <div class="compliance-head">
            <StatusTag kind="compliance" :value="compliance.result" size="medium" />
            <span class="tea-muted">{{ complianceHint }}</span>
          </div>

          <div v-if="violations.length" class="violation-wrap">
            <a-table
              :data="violations"
              :columns="violationColumns"
              :pagination="false"
              row-key="ruleCode"
              size="small"
              :bordered="false"
            >
              <template #vCategory="{ record }">
                <a-tag size="small" :bordered="false">{{ categoryLabel(record.category) }}</a-tag>
              </template>
              <template #vActual="{ record }">
                <span>{{ money(record.actual, tripCurrency) }}</span>
              </template>
              <template #vLimit="{ record }">
                <span class="tea-muted">{{ money(record.limit, tripCurrency) }}</span>
              </template>
              <template #vExcess="{ record }">
                <span class="excess-text">+{{ money(record.excess, tripCurrency) }}</span>
              </template>
            </a-table>
          </div>

          <RiskAlert :risks="risks" title="风险提示" dense class="risk-embed" />
        </div>

        <!-- ==================== 4. 部门预算预览 ==================== -->
        <div class="tea-block">
          <div class="tea-block-title">
            <span>部门预算预览</span>
            <span class="title-extra tea-muted">{{ budget.deptName || '当前部门' }}</span>
          </div>

          <a-progress
            :percent="Math.min(usageRate, 100) / 100"
            :color="budgetColor"
            :show-text="false"
            :stroke-width="8"
          />
          <div class="budget-nums">
            <span>额度 <b>{{ money(budgetQuota, tripCurrency) }}</b></span>
            <span>已用 <b>{{ money(budgetUsed, tripCurrency) }}</b></span>
            <span>
              本次预估
              <b class="budget-estimated">{{ money(budgetEstimated, tripCurrency) }}</b>
            </span>
            <span class="budget-rate" :style="{ color: budgetColor }">
              确认后使用率 {{ usageRate }}%
            </span>
          </div>

          <div class="tea-risk budget-tip" :class="budgetTipClass">{{ budgetTip }}</div>
        </div>

        <!-- ==================== 5. 底部操作条（sticky） ==================== -->
        <div class="plan-actions">
          <div class="plan-actions-left">
            <a-button @click="emit('refresh')">
              <template #icon><icon-refresh /></template>
              重新比价
            </a-button>
            <a-button @click="emit('edit')">
              <template #icon><icon-edit /></template>
              编辑行程
            </a-button>
            <span class="tea-muted">报价更新时间：{{ searchedAtText }}</span>
          </div>
          <div class="plan-actions-right">
            <a-tooltip v-if="!canConfirm" :content="confirmDisabledReason">
              <span>
                <a-button type="primary" disabled>{{ confirmed ? '已确认' : '确认行程' }}</a-button>
              </span>
            </a-tooltip>
            <a-button v-else type="primary" :loading="confirmLoading" @click="openConfirm">
              <template #icon><icon-check-circle /></template>
              确认行程
            </a-button>
          </div>
        </div>
      </template>
    </div>

    <!-- 确认行程二次确认：金额 + 风险摘要（超标场景需填写理由） -->
    <a-modal
      v-model:visible="confirmVisible"
      title="确认行程卡片"
      :ok-loading="confirmLoading"
      :on-before-ok="beforeConfirm"
      :width="580"
      unmount-on-close
    >
      <div class="confirm-body">
        <dl class="tea-kv">
          <dt>出差事由</dt>
          <dd>{{ purposeText }}</dd>
          <dt>行程</dt>
          <dd>{{ originText }} → {{ destinationText }}（{{ days }} 天）</dd>
          <dt>已选方案</dt>
          <dd>
            <template v-if="selectedOffer">
              {{ selectedOffer.supplierName || supplierName(selectedOffer.supplier) }} ·
              {{ productTitle(selectedOffer) }} ·
              <b>{{ money(selectedOffer.comparablePrice ?? selectedOffer.price, selectedOffer.currency) }}</b>
              元
            </template>
            <span v-else class="tea-muted">未选择具体报价</span>
          </dd>
          <dt>预估总额</dt>
          <dd><b>{{ money(estimatedTotal, tripCurrency) }}</b> 元</dd>
          <dt>合规结论</dt>
          <dd><StatusTag kind="compliance" :value="compliance.result" /></dd>
        </dl>

        <div class="confirm-section">
          <div class="confirm-label">风险摘要</div>
          <RiskAlert :risks="risks" title="" dense />
        </div>

        <div v-if="isOverLimit" class="confirm-section">
          <a-checkbox v-model="acceptedOverLimit">我已了解超标项，接受超标并提交理由</a-checkbox>
          <a-textarea
            v-model="overLimitReason"
            class="overlimit-reason"
            placeholder="请填写超标说明（不少于 10 个字）"
            :max-length="200"
            show-word-limit
            :rows="3"
          />
        </div>
      </div>
    </a-modal>
  </a-spin>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import RiskAlert from '@/components/RiskAlert.vue'
import { money, date, dayCount, datetime } from '@/utils/format'
import { tagOf } from '@/utils/status'

const props = defineProps({
  /** GET /employee/trips/{id}/plan-card 返回的聚合卡片（字段缺失时组件按默认值兜底） */
  planCard: { type: Object, default: null },
  /** 卡片加载中 */
  loading: { type: Boolean, default: false },
  /** 确认操作进行中（父级调接口期间禁用按钮） */
  confirmLoading: { type: Boolean, default: false },
})

const emit = defineEmits(['confirm', 'refresh', 'edit'])

/** 卡片可能为 null / 字段缺失，统一兜底 */
const pc = computed(() => props.planCard || {})
const trip = computed(() => pc.value.trip || {})
const summary = computed(() => pc.value.summary || {})
const offers = computed(() => pc.value.offers || {})
const compliance = computed(() => pc.value.compliance || {})
const budget = computed(() => pc.value.budget || {})

const offerRows = computed(() => (Array.isArray(offers.value.items) ? offers.value.items : []))
const violations = computed(() =>
  Array.isArray(compliance.value.violations) ? compliance.value.violations : [],
)
const risks = computed(() => (Array.isArray(pc.value.risks) ? pc.value.risks : []))
const itinerary = computed(() => {
  if (Array.isArray(pc.value.itinerary) && pc.value.itinerary.length) return pc.value.itinerary
  return Array.isArray(pc.value.segments) ? pc.value.segments : []
})

const tripStatus = computed(() => trip.value.status || pc.value.status || '')
const confirmed = computed(() => pc.value.confirmed === true || !!trip.value.confirmedAt)
const cardVersion = computed(() => Number(pc.value.planCardVersion ?? trip.value.planCardVersion ?? 0))
const tripCurrency = computed(() => trip.value.currency || offers.value.currency || 'CNY')

const purposeText = computed(() => trip.value.purpose || summary.value.purpose || '-')
const originText = computed(() => trip.value.origin || summary.value.origin || '-')
const destinationText = computed(() => trip.value.destination || summary.value.destination || '-')
const cityLevelLabel = computed(() => {
  const value = trip.value.cityLevel || summary.value.cityLevel
  return value ? tagOf('cityLevel', value).label : '城市等级未定'
})
const startDate = computed(() => trip.value.startDate || summary.value.startDate || '')
const endDate = computed(() => trip.value.endDate || summary.value.endDate || '')
const days = computed(() => dayCount(startDate.value, endDate.value) || Number(summary.value.days || 0))
const dateText = computed(() => {
  if (!startDate.value || !endDate.value) return '-'
  return `${date(startDate.value)} ~ ${date(endDate.value)}`
})

const budgetAmount = computed(() => trip.value.budgetAmount ?? 0)
const estimatedTotal = computed(
  () => compliance.value.totalAmount || trip.value.totalAmount || budget.value.estimated || 0,
)
const isOverBudget = computed(
  () => Number(budgetAmount.value) > 0 && Number(estimatedTotal.value) > Number(budgetAmount.value),
)

const itineraryCount = computed(() => itinerary.value.length)
const segmentSummary = computed(() => {
  const LABELS = { FLIGHT: '机票', HOTEL: '酒店', CAR: '用车', TRAIN: '火车' }
  const names = itinerary.value.map((seg) => LABELS[seg.type] || '行程')
  return names.length ? names.join(' · ') : '暂无行程段'
})

const supplierCount = computed(
  () => new Set(offerRows.value.map((item) => item.supplier || item.supplierName)).size,
)
const searchedAtText = computed(() => {
  const value = offers.value.searchedAt
  if (!value) return '-'
  const text = datetime(value, 'MM-DD HH:mm')
  return text === '-' ? '-' : text
})
const timeoutSupplierNames = computed(() => {
  const names = offerRows.value
    .filter((item) => item.supplierStatus === 'TIMEOUT' || item.supplierStatus === 'FAILED')
    .map((item) => item.supplierName || supplierName(item.supplier))
  return [...new Set(names)].filter(Boolean)
})

const complianceTotal = computed(
  () => compliance.value.totalAmount || trip.value.totalAmount || estimatedTotal.value,
)
const complianceAllowed = computed(
  () => compliance.value.allowedAmount || compliance.totalAmount || complianceTotal.value,
)
const complianceHint = computed(() => {
  const result = compliance.value.result
  if (result === 'PASS') return '当前报价全部符合差旅标准，可直接确认'
  if (result === 'OVER_LIMIT') return '存在超标项，确认后需部门经理特批'
  if (result === 'NEED_APPROVAL') return '需上级特批后方可确认'
  if (result === 'FORBIDDEN') return '制度禁止该行程，无法确认'
  return '制度校验结果未知，请刷新后重试'
})
const isOverLimit = computed(() =>
  ['OVER_LIMIT', 'NEED_APPROVAL'].includes(compliance.value.result),
)

const budgetQuota = computed(() => budget.value.quota || budget.value.budget || 0)
const budgetUsed = computed(() => budget.value.used || 0)
const budgetEstimated = computed(() => budget.value.estimated || estimatedTotal.value || 0)
const usageRate = computed(() => {
  const raw = Number(budget.value.usageRate)
  if (Number.isFinite(raw) && raw > 0) return Math.round(raw)
  const quota = Number(budgetQuota.value)
  if (!quota) return 0
  return Math.round(((Number(budgetUsed.value) + Number(budgetEstimated.value)) / quota) * 100)
})
const budgetColor = computed(() => {
  if (usageRate.value > 100) return '#f53f3f'
  if (usageRate.value > 90) return '#ff7d00'
  return '#165dff'
})
const budgetTip = computed(() => {
  if (usageRate.value > 100) {
    return `确认后将超出部门预算，使用率达 ${usageRate.value}%，需追加预算或压缩行程成本`
  }
  if (usageRate.value > 90) {
    return `确认后部门预算使用率将达 ${usageRate.value}%，接近上限，请注意控制后续支出`
  }
  return `确认后部门预算使用率约 ${usageRate.value}%，预算充足`
})
const budgetTipClass = computed(() => {
  if (usageRate.value > 100) return 'is-danger'
  if (usageRate.value > 90) return ''
  return 'is-success'
})

/** 确认按钮可用性：仅 APPROVED 且未确认时可点（与后端 30007 校验一致） */
const canConfirm = computed(() => {
  if (confirmed.value) return false
  if (!props.planCard) return false
  return tripStatus.value === 'APPROVED'
})
const confirmDisabledReason = computed(() => {
  if (confirmed.value) return '行程已确认，无需重复确认'
  if (tripStatus.value === 'APPROVED') return '确认后进入预订流程'
  if (['DRAFT', 'APPROVING', 'BOOKING'].includes(tripStatus.value)) {
    return '需审批通过后才能确认行程'
  }
  return '当前状态不可确认行程'
})

/** 比价表格：选中方案默认取 offers.selected，其次最低价 */
const selectedQuoteId = ref('')
const selectedOffer = computed(
  () =>
    offerRows.value.find((item) => item.quoteId === selectedQuoteId.value) ||
    offers.value.selected ||
    null,
)

function supplierName(code) {
  return code ? tagOf('supplier', code).label : '供应商'
}

function productTitle(record = {}) {
  if (record.productType === 'HOTEL') return record.hotelName || '酒店'
  if (record.productType === 'CAR') return record.carType || '用车'
  return [record.flightNo, record.airline].filter(Boolean).join(' ') || record.flightNo || '航班'
}

function timeText(record = {}) {
  if (record.productType === 'HOTEL') {
    if (!record.checkIn || !record.checkOut) return '-'
    return `${date(record.checkIn)} ~ ${date(record.checkOut)}`
  }
  if (!record.departTime || !record.arriveTime) return '-'
  return `${datetime(record.departTime, 'MM-DD HH:mm')} ~ ${datetime(record.arriveTime, 'HH:mm')}`
}

function durationText(record = {}) {
  if (Number(record.nights)) return `${record.nights} 晚`
  const minutes = Number(record.durationMinutes)
  if (!minutes) return '-'
  const hours = Math.floor(minutes / 60)
  const rest = minutes % 60
  if (!hours) return `${rest} 分钟`
  return rest ? `${hours} 小时 ${rest} 分` : `${hours} 小时`
}

const bestPriceQuoteId = computed(() => {
  let best = null
  offerRows.value.forEach((item) => {
    const price = Number(item.comparablePrice ?? item.price ?? 0)
    if (!best || price < Number(best.comparablePrice ?? best.price ?? 0)) best = item
  })
  return best?.quoteId || ''
})

function isBestPrice(record = {}) {
  if (record.bestByPrice === true) return true
  return record.quoteId === bestPriceQuoteId.value
}

const CATEGORY_LABELS = {
  HOTEL: '住宿',
  FLIGHT: '机票',
  TRAIN: '火车',
  CAR: '用车',
  MEAL: '餐费',
  OTHER: '其他',
}

function categoryLabel(category) {
  return CATEGORY_LABELS[category] || category || '-'
}

const offerColumns = [
  { title: '供应商', dataIndex: 'supplierName', slotName: 'supplier', width: 150 },
  { title: '航班 / 酒店', dataIndex: 'quoteId', slotName: 'product', width: 190 },
  { title: '时间', dataIndex: 'quoteId', slotName: 'time', width: 150 },
  { title: '时长', dataIndex: 'quoteId', slotName: 'duration', width: 100 },
  { title: '价格（元）', dataIndex: 'comparablePrice', slotName: 'price', align: 'right', width: 150 },
  { title: '差标', dataIndex: 'policyPass', slotName: 'policy', width: 140 },
  { title: '操作', dataIndex: 'quoteId', slotName: 'action', width: 110 },
]

const violationColumns = [
  { title: '类别', dataIndex: 'category', slotName: 'vCategory', width: 90 },
  { title: '实际', dataIndex: 'actual', slotName: 'vActual', align: 'right', width: 100 },
  { title: '标准', dataIndex: 'limit', slotName: 'vLimit', align: 'right', width: 100 },
  { title: '差额', dataIndex: 'excess', slotName: 'vExcess', align: 'right', width: 100 },
]

/* ---------------------- 确认行程（二次确认） ---------------------- */
const confirmVisible = ref(false)
const acceptedOverLimit = ref(false)
const overLimitReason = ref('')

// 卡片刷新后同步选中方案；确认成功（confirmed 变 true）时关闭弹窗
watch(
  () => props.planCard,
  (val) => {
    const data = val || {}
    const selected = data.offers?.selected?.quoteId
    const best = (data.offers?.items || []).find((item) => item.bestByPrice)?.quoteId
    selectedQuoteId.value = selected || best || ''
    if (data.confirmed) confirmVisible.value = false
  },
  { immediate: true, deep: false },
)

function openConfirm() {
  acceptedOverLimit.value = false
  overLimitReason.value = ''
  confirmVisible.value = true
}

function beforeConfirm() {
  if (!canConfirm.value) {
    Message.warning(confirmDisabledReason.value)
    return false
  }
  if (isOverLimit.value) {
    if (!acceptedOverLimit.value) {
      Message.warning('请先勾选接受超标项')
      return false
    }
    if (String(overLimitReason.value).trim().length < 10) {
      Message.warning('超标说明不少于 10 个字')
      return false
    }
  }
  emit('confirm', {
    planCardVersion: cardVersion.value,
    acceptedOverLimit: acceptedOverLimit.value,
    overLimitReason: String(overLimitReason.value).trim(),
  })
  return true
}
</script>

<style scoped lang="less">
.plan-card-spin {
  display: block;
  width: 100%;
}

.plan-card {
  width: 100%;
}

.title-extra {
  margin-left: auto;
  font-weight: 400;
}

.title-action {
  flex: none;
}

.offer-timeout {
  margin-bottom: 10px;
}

.supplier-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.supplier-name {
  font-weight: 500;
}

.product-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
}

.price-cell {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}

.price-text {
  font-weight: 600;
  color: var(--tea-text-1);
}

.policy-cell {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.excess-text {
  color: var(--tea-danger);
  font-size: 12px;
}

.is-over {
  color: var(--tea-danger);
}

.compliance-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.violation-wrap {
  margin-bottom: 12px;
}

.risk-embed {
  margin-top: 4px;
}

.budget-nums {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  margin-top: 10px;
  font-size: 13px;
  color: var(--tea-text-2);
}

.budget-nums b {
  color: var(--tea-text-1);
}

.budget-estimated {
  color: var(--tea-primary);
}

.budget-rate {
  margin-left: auto;
  font-weight: 600;
}

.budget-tip {
  margin-top: 10px;
}

.plan-actions {
  position: sticky;
  bottom: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 12px;
  padding: 12px 16px;
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  box-shadow: 0 -2px 8px rgba(29, 33, 41, 0.06);
}

.plan-actions-left,
.plan-actions-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.confirm-body {
  padding: 4px 0;
}

.confirm-section {
  margin-top: 14px;
}

.confirm-label {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
}

.overlimit-reason {
  margin-top: 8px;
}

.confirm-success {
  margin-top: 8px;
}
</style>