<template>
  <div class="tea-page">
    <a-spin :loading="loading" class="detail-spin">
      <!-- 正常详情 -->
      <template v-if="detail">
        <!-- 1. 顶部概览卡 -->
        <div class="tea-block head-card">
          <div class="head-main">
            <div class="head-line">
              <span class="report-no">{{ detail.reportNo }}</span>
              <StatusTag kind="report" :value="detail.status" size="medium" />
              <a-tag v-if="isDraft" color="gray">草稿可编辑</a-tag>
              <a-tag v-if="detail.currency && detail.currency !== 'CNY'" color="gray">
                {{ detail.currency }}
              </a-tag>
            </div>
            <div class="head-meta">
              <span>
                <icon-user />
                提交人：{{ detail.submitterName || '-' }}
                <span class="tea-muted">（{{ detail.submitterDept || '-' }}）</span>
              </span>
              <span class="meta-sep"></span>
              <span>
                <icon-clock-circle />
                提交时间：{{ datetime(detail.submittedAt) }}
              </span>
              <span class="meta-sep"></span>
              <span>
                <icon-send />
                关联差旅：
                <a-link v-if="detail.tripId" @click="goTrip">
                  {{ detail.tripNo || detail.tripId }}
                </a-link>
                <span v-else class="tea-muted">-</span>
                <span v-if="detail.tripTitle" class="tea-muted"> · {{ detail.tripTitle }}</span>
              </span>
              <span class="meta-sep"></span>
              <span>
                当前节点：
                <span v-if="detail.approvalNode">{{ nodeLabel(detail.approvalNode) }}</span>
                <span v-else class="tea-muted">-</span>
              </span>
            </div>
            <div class="head-amount">
              <span class="amount-label">报销金额</span>
              <span class="amount-value"><span class="currency">¥</span>{{ money(detail.totalAmount) }}</span>
            </div>
          </div>
          <div class="head-actions">
            <a-popconfirm
              v-if="canSubmit"
              content="提交后将进入审批流程，确认提交？"
              @before-ok="handleSubmit"
            >
              <a-button type="primary" :loading="actionLoading.submit">
                <template #icon><icon-send /></template>
                提交审批
              </a-button>
            </a-popconfirm>
            <a-popconfirm
              v-if="canWithdraw"
              content="撤回后单据回到草稿，需重新提交，确认撤回？"
              @before-ok="handleWithdraw"
            >
              <a-button :loading="actionLoading.withdraw">
                <template #icon><icon-undo /></template>
                撤回
              </a-button>
            </a-popconfirm>
            <a-button :loading="actionLoading.export" @click="handleExport">
              <template #icon><icon-download /></template>
              导出 PDF
            </a-button>
          </div>
        </div>

        <!-- 阻断提示条：BLOCK + OPEN 的发票问题 / 缺票 -->
        <a-alert
          v-if="blockingIssues.length || missingList.length"
          type="error"
          show-icon
          class="block-alert"
        >
          <template #title>
            存在 {{ blockingIssues.length + missingList.length }} 项提交阻断问题，请先处理后再提交审批
          </template>
          <div class="alert-lines">
            <div v-if="missingList.length">
              缺票 {{ missingList.length }} 张，合计 ¥{{ money(totalMissingGap) }}，需补齐发票或说明不可开票原因。
            </div>
            <div v-for="issue in blockingIssues" :key="issue.issueId">
              {{ issueTypeLabel(issue.issueType) }}：{{ issue.message }}
            </div>
          </div>
        </a-alert>

        <a-row :gutter="12" class="detail-body">
          <!-- 左侧主内容 -->
          <a-col :span="16">
            <!-- 2. 审批进度 -->
            <div class="tea-block">
              <div class="tea-block-title">审批进度</div>
              <a-steps :current="approvalSteps.current" class="approval-steps">
                <a-step
                  v-for="(step, index) in approvalSteps.steps"
                  :key="index"
                  :title="step.title"
                  :description="step.description"
                  :status="step.status"
                />
              </a-steps>
            </div>

            <!-- 3. 缺票提醒模块 -->
            <div class="tea-block">
              <div class="tea-block-title">缺票提醒</div>
              <a-spin :loading="missingLoading">
                <MissingInvoicePanel
                  :report-id="detail.reportId"
                  :missing-list="missingList"
                  @remind="handleReminded"
                  @refresh="reload"
                />
              </a-spin>
            </div>

            <!-- 4. 财务补充材料要求 -->
            <div class="tea-block">
              <div class="tea-flex-between">
                <div class="tea-block-title">财务补充材料要求</div>
                <a-tag v-if="pendingSupplements.length" color="orange">
                  财务要求补充 {{ pendingSupplements.length }} 项材料
                </a-tag>
              </div>
              <a-alert
                v-if="pendingSupplements.length"
                type="warning"
                class="supp-alert"
              >
                财务已发起补充材料要求，请在截止时间前提交，否则单据将持续挂起。
              </a-alert>
              <div v-if="detail.supplements && detail.supplements.length" class="supp-list">
                <div
                  v-for="supplement in detail.supplements"
                  :key="supplement.supplementId"
                  class="supp-card"
                  :class="{ 'is-pending': supplement.status === 'REQUESTED' }"
                >
                  <div class="supp-head">
                    <div class="tea-gap-8">
                      <icon-user />
                      <strong>{{ supplement.requesterName || '财务' }}</strong>
                      <StatusTag kind="role" :value="supplement.requesterRole" />
                      <StatusTag kind="supplementStatus" :value="supplement.status" />
                    </div>
                    <a-button
                      v-if="supplement.status === 'REQUESTED'"
                      type="primary"
                      size="small"
                      @click="openSupplement(supplement)"
                    >
                      提交材料
                    </a-button>
                  </div>
                  <div class="supp-content">{{ supplementContent(supplement) }}</div>
                  <div class="supp-meta">
                    <span class="type-tags">
                      <a-tag
                        v-for="type in supplementTypes(supplement)"
                        :key="type"
                        color="gray"
                      >
                        {{ supplementTypeLabel(type) }}
                      </a-tag>
                    </span>
                    <span :class="isOverdue(supplement) ? 'text-danger' : 'tea-muted'">
                      截止：{{ datetime(supplement.dueAt) }}
                      <template v-if="isOverdue(supplement)">（已超期）</template>
                    </span>
                    <span class="tea-muted">发起：{{ datetime(supplement.createdAt) }}</span>
                  </div>
                </div>
              </div>
              <a-empty v-else description="财务未要求补充材料" />
            </div>

            <!-- 5. 费用项表格 -->
            <div class="tea-block">
              <div class="tea-flex-between item-head">
                <div class="tea-block-title">费用项（{{ detail.items?.length || 0 }}）</div>
                <a-button v-if="isDraft" type="primary" size="small" @click="openAddItem">
                  <template #icon><icon-plus /></template>
                  添加费用项
                </a-button>
              </div>
              <a-table
                :data="detail.items || []"
                :columns="itemColumns"
                :pagination="false"
                row-key="itemId"
                :bordered="false"
                size="small"
                class="tea-table-dense"
              >
                <template #category="{ record }">
                  <StatusTag kind="expenseCategory" :value="record.category" />
                </template>
                <template #description="{ record }">
                  {{ record.remark || record.description || '-' }}
                </template>
                <template #expenseDate="{ record }">{{ date(record.expenseDate) }}</template>
                <template #amount="{ record }">
                  <span class="amount">¥{{ money(record.amount) }}</span>
                </template>
                <template #invoice="{ record }">
                  <div class="invoice-cell">
                    <span v-if="record.invoiceNo" class="invoice-no">{{ record.invoiceNo }}</span>
                    <span v-else class="tea-muted">未关联发票</span>
                    <StatusTag kind="invoiceVerify" :value="record.invoiceStatus" />
                  </div>
                </template>
                <template #source="{ record }">
                  <StatusTag kind="expenseSource" :value="record.source" />
                </template>
                <template #overLimit="{ record }">
                  <span v-if="Number(record.overLimitAmount) > 0" class="text-danger">
                    超 ¥{{ money(record.overLimitAmount) }}
                  </span>
                  <span v-else-if="record.budgetLimit" class="tea-muted">
                    标准 ¥{{ money(record.budgetLimit) }}
                  </span>
                  <span v-else class="tea-muted">-</span>
                </template>
                <template #itemActions="{ record }">
                  <div v-if="isDraft" class="row-actions">
                    <a-link @click="openEditItem(record)">编辑</a-link>
                    <a-popconfirm
                      content="删除后金额合计会重新计算，确认删除该费用项？"
                      @before-ok="() => handleDeleteItem(record)"
                    >
                      <a-link status="danger">删除</a-link>
                    </a-popconfirm>
                  </div>
                  <span v-else class="tea-muted">-</span>
                </template>
              </a-table>
            </div>

            <!-- 6. 发票问题 -->
            <div class="tea-block">
              <div class="tea-block-title">发票问题（{{ detail.invoiceIssues?.length || 0 }}）</div>
              <a-table
                :data="detail.invoiceIssues || []"
                :columns="issueColumns"
                :pagination="false"
                row-key="issueId"
                :bordered="false"
                size="small"
                class="tea-table-dense"
              >
                <template #issueType="{ record }">
                  <StatusTag kind="invoiceIssueType" :value="record.issueType" />
                </template>
                <template #severity="{ record }">
                  <a-tag :color="record.severity === 'BLOCK' ? 'red' : 'orange'">
                    {{ record.severity === 'BLOCK' ? '阻断' : '提醒' }}
                  </a-tag>
                </template>
                <template #issueStatus="{ record }">
                  <StatusTag kind="issueStatus" :value="record.status" />
                </template>
                <template #message="{ record }">{{ record.message || record.remark || '-' }}</template>
                <template #issueAmount="{ record }">
                  <span v-if="record.amount">¥{{ money(record.amount) }}</span>
                  <span v-else class="tea-muted">-</span>
                </template>
                <template #issueSuggestion="{ record }">
                  <span class="tea-muted">{{ record.suggestion || '-' }}</span>
                </template>
                <template #empty>
                  <a-empty description="未发现发票问题" />
                </template>
              </a-table>
            </div>
          </a-col>

          <!-- 右侧摘要 -->
          <a-col :span="8">
            <!-- 金额构成 -->
            <div class="tea-block">
              <div class="tea-block-title">金额构成</div>
              <div v-if="categorySummary.length" class="summary-list">
                <div v-for="(item, index) in categorySummary" :key="item.category" class="summary-row">
                  <div class="summary-row-head">
                    <span>{{ item.label }}</span>
                    <span class="summary-amount">¥{{ money(item.amount) }}</span>
                  </div>
                  <div class="bar">
                    <div
                      class="bar-inner"
                      :style="{ width: `${item.percent}%`, background: barColors[index % barColors.length] }"
                    ></div>
                  </div>
                  <div class="tea-muted summary-percent">{{ item.percent }}%</div>
                </div>
                <div class="summary-total">
                  <span>合计</span>
                  <span>¥{{ money(detail.totalAmount) }}</span>
                </div>
              </div>
              <a-empty v-else description="暂无费用项" />
            </div>

            <!-- 审批时间线 -->
            <div class="tea-block">
              <div class="tea-block-title">审批时间线</div>
              <a-timeline v-if="timeline.length" class="approval-timeline">
                <a-timeline-item
                  v-for="(item, index) in timeline"
                  :key="index"
                  :dot-color="timelineDotColor(item)"
                  :label="datetime(item.time)"
                >
                  <div class="timeline-title">
                    <span>{{ item.operator }}</span>
                    <StatusTag
                      v-if="item.approvalAction"
                      kind="approvalAction"
                      :value="item.approvalAction"
                    />
                    <a-tag v-else color="gray" size="small">{{ item.actionLabel }}</a-tag>
                    <span class="tea-muted">{{ item.role }}</span>
                  </div>
                  <div class="tea-muted timeline-desc">
                    {{ item.node ? `${item.node} · ` : '' }}{{ item.opinion || '无审批意见' }}
                  </div>
                </a-timeline-item>
              </a-timeline>
              <a-empty v-else description="暂无审批记录" />
            </div>

            <!-- 快捷操作 -->
            <div class="tea-block">
              <div class="tea-block-title">快捷操作</div>
              <div class="quick-actions">
                <a-button long @click="copyReportNo">
                  <template #icon><icon-copy /></template>
                  复制单号
                </a-button>
                <a-button long @click="handlePrint">
                  <template #icon><icon-printer /></template>
                  打印报销单
                </a-button>
              </div>
            </div>
          </a-col>
        </a-row>
      </template>

      <!-- 异常 / 空态 -->
      <a-result
        v-else-if="loadError"
        status="error"
        title="报销单加载失败"
        :subtitle="loadError"
      >
        <template #extra>
          <a-button type="primary" @click="reload">重新加载</a-button>
        </template>
      </a-result>
      <a-empty v-else-if="!loading" description="报销单不存在或已删除" />
    </a-spin>

    <!-- 提交补充材料弹窗 -->
    <a-modal
      v-model:visible="supplementVisible"
      title="提交补充材料"
      :on-before-ok="handleSupplementSubmit"
      ok-text="提交"
      cancel-text="取消"
      :mask-closable="false"
    >
      <div v-if="activeSupplement" class="supp-require">
        <div class="supp-require-title">财务要求</div>
        <div>{{ activeSupplement.content }}</div>
        <div class="supp-meta">
          <span class="tea-muted">截止：{{ datetime(activeSupplement.dueAt) }}</span>
        </div>
      </div>
      <a-form :model="supplementForm" layout="vertical">
        <a-form-item label="上传材料">
          <a-upload
            v-model:file-list="supplementFiles"
            :auto-upload="false"
            :limit="3"
            accept="image/*,.pdf"
            draggable
            tip="支持 jpg / png / pdf，最多 3 个文件"
          />
        </a-form-item>
        <a-form-item label="补充说明" required>
          <a-textarea
            v-model="supplementForm.remark"
            placeholder="请说明已补充的材料与不可开票原因"
            :max-length="300"
            show-word-limit
            :auto-size="{ minRows: 3, maxRows: 5 }"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新增 / 编辑费用项弹窗（仅草稿） -->
    <a-modal
      v-model:visible="itemVisible"
      :title="editingItem ? '编辑费用项' : '添加费用项'"
      :on-before-ok="handleItemSubmit"
      ok-text="保存"
      cancel-text="取消"
      :mask-closable="false"
    >
      <a-form :model="itemForm" layout="vertical">
        <a-form-item label="费用类别" required>
          <a-select v-model="itemForm.category" placeholder="请选择费用类别">
            <a-option value="AIRFARE">机票</a-option>
            <a-option value="HOTEL">住宿</a-option>
            <a-option value="MEAL">餐费</a-option>
            <a-option value="TRANSPORT">交通</a-option>
            <a-option value="OTHER">其他</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="金额（元）" required>
          <a-input-number
            v-model="itemForm.amount"
            placeholder="请输入费用金额"
            :min="0.01"
            :precision="2"
            :step="10"
            class="full-width"
          />
        </a-form-item>
        <a-form-item label="费用日期" required>
          <a-date-picker
            v-model="itemForm.date"
            value-format="YYYY-MM-DD"
            placeholder="请选择费用发生日期"
            class="full-width"
          />
        </a-form-item>
        <a-form-item label="发票号码">
          <a-input v-model="itemForm.invoiceNo" placeholder="可选，填写后需财务核验" allow-clear />
        </a-form-item>
        <a-form-item label="费用说明">
          <a-input v-model="itemForm.description" placeholder="如：上海客户现场工作餐" allow-clear />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import MissingInvoicePanel from '@/components/MissingInvoicePanel.vue'
import { money, date, datetime } from '@/utils/format'
import { tagOf } from '@/utils/status'
import { USE_MOCK } from '@/api/request'
import {
  getReport,
  submitReport,
  withdrawReport,
  exportReportPdf,
  getMissingInvoices,
  submitSupplementRequest,
  addReportItem,
  updateReportItem,
  deleteReportItem,
} from '@/api/modules/expense'

/**
 * 报销单详情
 * - 两列布局：左侧审批进度 / 缺票 / 补充材料 / 费用项 / 发票问题，右侧金额构成 / 时间线 / 快捷操作
 * - 缺票明细优先取详情内联数据，再调 /employee/expenses/missing-invoices 按 reportId 拉取（失败降级）
 * - 所有状态变更（提交 / 撤回 / 补材料 / 费用项增删改）后整页重新拉详情
 */
const route = useRoute()
const router = useRouter()

const detail = ref(null)
const loading = ref(false)
const loadError = ref('')
const missingList = ref([])
const missingLoading = ref(false)

const actionLoading = reactive({ submit: false, withdraw: false, export: false })

const isDraft = computed(() => detail.value?.status === 'DRAFT')
const canSubmit = computed(() => {
  if (!detail.value) return false
  if (typeof detail.value.canSubmit === 'boolean') return detail.value.canSubmit
  return ['DRAFT', 'RETURNED'].includes(detail.value.status)
})
const canWithdraw = computed(() => {
  if (!detail.value) return false
  if (typeof detail.value.canWithdraw === 'boolean') return detail.value.canWithdraw
  return detail.value.status === 'APPROVING'
})

const totalMissingGap = computed(() =>
  missingList.value.reduce((sum, item) => sum + Number(item.gapAmount || item.amount || 0), 0),
)

const blockingIssues = computed(() =>
  (detail.value?.invoiceIssues || []).filter(
    (issue) => issue.severity === 'BLOCK' && issue.status === 'OPEN',
  ),
)

const pendingSupplements = computed(() =>
  (detail.value?.supplements || []).filter((item) => item.status === 'REQUESTED'),
)

/* ---------------- 详情加载 ---------------- */
async function loadDetail() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await getReport(route.params.id)
    detail.value = data
    await loadMissingInvoices(data)
  } catch (e) {
    loadError.value = e?.message || '加载报销单失败，请稍后重试'
    detail.value = null
  } finally {
    loading.value = false
  }
}

/** 缺票明细：优先用详情内联数据，再按 tripId + reportId 拉缺票清单，保证与缺票接口口径一致 */
async function loadMissingInvoices(data) {
  missingList.value = data?.missingInvoices || []
  if (!data?.tripId) return
  missingLoading.value = true
  try {
    const res = await getMissingInvoices({ tripId: data.tripId, reportId: data.reportId })
    missingList.value = res?.items || []
  } catch (e) {
    // 缺票接口失败时继续用详情内联数据，页面保持可用
  } finally {
    missingLoading.value = false
  }
}

function reload() {
  return loadDetail()
}

watch(
  () => route.params.id,
  () => {
    detail.value = null
    missingList.value = []
    loadDetail()
  },
  { immediate: true },
)

/* ---------------- 审批进度 ---------------- */
const approvalSteps = computed(() => {
  const d = detail.value
  if (!d) return { current: 0, steps: [] }
  const approvals = d.approvals || []
  const manager = approvals.find((a) => a.node === 'MANAGER')
  const finance = approvals.find((a) => a.node === 'FINANCE')
  const statusOf = (a) => tagOf('approvalItem', a?.status).label

  const descs = [
    d.submittedAt ? `${datetime(d.submittedAt)} 已提交` : '待提交',
    manager
      ? manager.decidedAt
        ? `${datetime(manager.decidedAt)} ${statusOf(manager)}`
        : '部门经理审批中…'
      : '待审批',
    finance
      ? finance.decidedAt
        ? `${datetime(finance.decidedAt)} ${statusOf(finance)}`
        : d.status === 'NEED_SUPPLEMENT'
          ? '待补材料中…'
          : '财务复核中…'
      : '待复核',
    d.paidAt ? `${datetime(d.paidAt)} 已打款` : d.status === 'APPROVED' ? '待打款' : '待打款',
  ]

  const statuses = ['wait', 'wait', 'wait', 'wait']
  let current = 0

  switch (d.status) {
    case 'DRAFT':
      break
    case 'SUBMITTED':
    case 'APPROVING':
      statuses[0] = 'finish'
      if (manager && manager.status === 'PENDING') {
        statuses[1] = 'process'
        current = 2
      } else {
        statuses[1] = 'finish'
        statuses[2] = 'process'
        current = 3
      }
      break
    case 'NEED_SUPPLEMENT':
    case 'SUPPLEMENT_EXPIRED':
      statuses[0] = 'finish'
      statuses[1] = 'finish'
      statuses[2] = d.status === 'SUPPLEMENT_EXPIRED' ? 'error' : 'process'
      current = 3
      break
    case 'APPROVED':
      statuses[0] = 'finish'
      statuses[1] = 'finish'
      statuses[2] = 'finish'
      statuses[3] = 'process'
      current = 4
      break
    case 'PAID':
      statuses = ['finish', 'finish', 'finish', 'finish']
      current = 4
      break
    case 'RETURNED': {
      statuses[0] = 'finish'
      const returned = [...approvals]
        .reverse()
        .find((a) => ['RETURNED', 'REJECTED', 'AUTO_REJECTED'].includes(a.status))
      if (returned?.node === 'MANAGER') {
        statuses[1] = 'error'
        current = 2
      } else {
        statuses[1] = 'finish'
        statuses[2] = 'error'
        current = 3
      }
      break
    }
    default:
      break
  }

  const titles = ['提交', '部门经理', '财务复核', '打款']
  return {
    current,
    steps: titles.map((title, index) => ({
      title,
      description: descs[index],
      status: statuses[index],
    })),
  }
})

/* ---------------- 金额构成 / 时间线 ---------------- */
const barColors = ['#165dff', '#00b42a', '#ff7d00', '#f53f3f', '#86909c']

const categorySummary = computed(() => {
  const d = detail.value
  if (!d?.items?.length) return []
  const map = {}
  d.items.forEach((item) => {
    map[item.category] = (map[item.category] || 0) + Number(item.amount || 0)
  })
  const total = Number(d.totalAmount || 0) || 1
  return Object.keys(map)
    .map((category) => ({
      category,
      label: tagOf('expenseCategory', category).label,
      amount: map[category],
      percent: Math.round((map[category] / total) * 100),
    }))
    .sort((a, b) => b.amount - a.amount)
})

const timeline = computed(() => {
  const d = detail.value
  if (!d) return []
  const list = []
  if (d.submittedAt) {
    list.push({
      time: d.submittedAt,
      operator: d.submitterName || '提交人',
      role: `提交人 · ${d.submitterDept || ''}`,
      actionLabel: '提交',
      approvalAction: '',
      status: 'SUBMITTED',
      opinion: '提交报销单，进入审批流程',
    })
  }
  ;(d.approvals || []).forEach((approval) => {
    let actionLabel = '待处理'
    if (approval.action) {
      actionLabel = tagOf('approvalAction', approval.action).label
    } else if (['RETURNED', 'REJECTED'].includes(approval.status)) {
      actionLabel = tagOf('approvalItem', approval.status).label
    }
    list.push({
      time: approval.decidedAt || approval.createdAt,
      operator: approval.assigneeName || '审批人',
      role: tagOf('approvalNode', approval.node).label,
      actionLabel,
      approvalAction: approval.action || '',
      status: approval.status,
      opinion: approval.opinion,
      node: tagOf('approvalNode', approval.node).label,
    })
  })
  if (d.paidAt) {
    list.push({
      time: d.paidAt,
      operator: '财务',
      role: '打款',
      actionLabel: '打款完成',
      approvalAction: '',
      status: 'PAID',
      opinion: '报销款已支付至员工账户',
    })
  }
  return list.sort((a, b) => String(a.time || '').localeCompare(String(b.time || '')))
})

function timelineDotColor(item) {
  if (['RETURNED', 'REJECTED', 'AUTO_REJECTED'].includes(item.status)) return '#f53f3f'
  if (['APPROVED', 'AUTO_APPROVED', 'PAID', 'SUBMITTED'].includes(item.status)) return '#00b42a'
  if (['PENDING'].includes(item.status)) return '#ff7d00'
  return '#86909c'
}

/* ---------------- 展示辅助 ---------------- */
const SUPPLEMENT_TYPE_LABEL = {
  AIRFARE_INVOICE: '机票发票',
  TRANSPORT_TICKET: '交通票据',
  HOTEL_INVOICE: '酒店发票',
  MEAL_INVOICE: '餐费发票',
  VISIT_PROOF: '拜访/签到证明',
  INVOICE_SCREENSHOT: '发票查验截图',
  TRIP_ITINERARY: '行程说明',
}

function supplementTypeLabel(type) {
  return SUPPLEMENT_TYPE_LABEL[type] || type
}

/** 补充要求文案：Mock 用 content，真实后端只有 items[].reason，这里做兼容 */
function supplementContent(supplement) {
  if (supplement?.content) return supplement.content
  const reasons = (supplement?.items || []).map((item) => item.reason).filter(Boolean)
  return reasons.length ? reasons.join('；') : '请补充报销所需材料'
}

/** 需要材料类型：Mock 用 requiredTypes，真实后端从 items[].requiredFields 兜底 */
function supplementTypes(supplement) {
  if (supplement?.requiredTypes?.length) return supplement.requiredTypes
  return (supplement?.items || []).flatMap((item) => item.requiredFields || [])
}

function issueTypeLabel(type) {
  return tagOf('invoiceIssueType', type).label
}

function nodeLabel(node) {
  return tagOf('approvalNode', node).label
}

/** 截止时间是否已超期（兼容 'YYYY-MM-DD HH:mm:ss' 与 ISO 两种格式） */
function isOverdue(supplement) {
  const raw = String(supplement?.dueAt || '')
  if (!raw) return false
  // 只对待补（REQUESTED）状态提示超期，已提交的历史要求不再标红
  if (supplement?.status && supplement.status !== 'REQUESTED') return false
  const parsed = new Date(raw.replace(/-/g, '/').replace('T', ' '))
  if (Number.isNaN(parsed.getTime())) return false
  return parsed.getTime() < Date.now()
}

function todayStr() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function goTrip() {
  if (!detail.value?.tripId) return
  router.push({ name: 'TripDetail', params: { id: detail.value.tripId } })
}

/* ---------------- 页面级操作 ---------------- */
async function handleSubmit() {
  if (actionLoading.submit) return false
  actionLoading.submit = true
  try {
    await submitReport(detail.value.reportId)
    Message.success('提交成功，已进入审批流程')
    await reload()
    return true
  } catch (e) {
    // 缺票阻断（30008）/ 状态不允许（30007）由拦截器统一提示
    return false
  } finally {
    actionLoading.submit = false
  }
}

async function handleWithdraw() {
  if (actionLoading.withdraw) return false
  actionLoading.withdraw = true
  try {
    await withdrawReport(detail.value.reportId)
    Message.success('已撤回，单据回到草稿状态')
    await reload()
    return true
  } catch (e) {
    return false
  } finally {
    actionLoading.withdraw = false
  }
}

async function handleExport() {
  if (actionLoading.export || !detail.value) return
  actionLoading.export = true
  try {
    const res = await exportReportPdf(detail.value.reportId)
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
    link.download = `${detail.value.reportNo || 'expense-report'}.pdf`
    link.click()
    URL.revokeObjectURL(url)
    Message.success('导出成功')
  } catch (e) {
    // 统一错误提示已处理
  } finally {
    actionLoading.export = false
  }
}

/** 缺票提醒成功回调（面板负责 loading/已提醒状态，这里给出统一提示） */
function handleReminded() {
  Message.success('已提醒提交人，请关注补票进度')
}

async function copyReportNo() {
  const no = detail.value?.reportNo
  if (!no) return
  try {
    await navigator.clipboard.writeText(no)
    Message.success('单号已复制')
  } catch (e) {
    Message.warning('复制失败，请手动复制单号')
  }
}

function handlePrint() {
  window.print()
}

/* ---------------- 补充材料 ---------------- */
const supplementVisible = ref(false)
const activeSupplement = ref(null)
const supplementFiles = ref([])
const supplementSubmitting = ref(false)
const supplementForm = reactive({ remark: '' })

function openSupplement(supplement) {
  activeSupplement.value = supplement
  supplementForm.remark = ''
  supplementFiles.value = []
  supplementVisible.value = true
}

async function handleSupplementSubmit() {
  if (!activeSupplement.value || supplementSubmitting.value) return false
  if (!supplementForm.remark.trim() && !supplementFiles.value.length) {
    Message.warning('请上传材料或填写补充说明')
    return false
  }
  supplementSubmitting.value = true
  try {
    await submitSupplementRequest(
      detail.value.reportId,
      activeSupplement.value.supplementId,
      {
        remark: supplementForm.remark,
        attachments: supplementFiles.value.map((file) => file.name),
      },
    )
    Message.success('材料已提交，单据已回到审批中')
    supplementVisible.value = false
    await reload()
    return true
  } catch (e) {
    return false
  } finally {
    supplementSubmitting.value = false
  }
}

/* ---------------- 费用项增删改（草稿） ---------------- */
const itemVisible = ref(false)
const editingItem = ref(null)
const itemSubmitting = ref(false)
const deletingItemId = ref(null)
const itemForm = reactive({
  category: 'OTHER',
  amount: null,
  date: todayStr(),
  invoiceNo: '',
  description: '',
})

const itemColumns = [
  { title: '类别', dataIndex: 'category', slotName: 'category', width: 90 },
  { title: '说明', dataIndex: 'description', slotName: 'description', ellipsis: true, tooltip: true },
  { title: '日期', dataIndex: 'expenseDate', slotName: 'expenseDate', width: 110 },
  { title: '金额', dataIndex: 'amount', slotName: 'amount', width: 110 },
  { title: '发票号 / 状态', dataIndex: 'invoiceNo', slotName: 'invoice', width: 180 },
  { title: '来源', dataIndex: 'source', slotName: 'source', width: 100 },
  { title: '标准 / 超标', dataIndex: 'overLimitAmount', slotName: 'overLimit', width: 120 },
  { title: '操作', slotName: 'itemActions', width: 100 },
]

function openAddItem() {
  editingItem.value = null
  itemForm.category = 'OTHER'
  itemForm.amount = null
  itemForm.date = todayStr()
  itemForm.invoiceNo = ''
  itemForm.description = ''
  itemVisible.value = true
}

function openEditItem(item) {
  editingItem.value = item
  itemForm.category = item.category
  itemForm.amount = Number(item.amount || 0)
  itemForm.date = item.expenseDate || todayStr()
  itemForm.invoiceNo = item.invoiceNo || ''
  itemForm.description = item.remark || item.description || ''
  itemVisible.value = true
}

async function handleItemSubmit() {
  if (itemSubmitting.value) return false
  if (!itemForm.category) {
    Message.warning('请选择费用类别')
    return false
  }
  if (!(Number(itemForm.amount) > 0)) {
    Message.warning('请输入大于 0 的费用金额')
    return false
  }
  if (!itemForm.date) {
    Message.warning('请选择费用日期')
    return false
  }
  itemSubmitting.value = true
  try {
    const payload = {
      category: itemForm.category,
      amount: Number(itemForm.amount),
      currency: 'CNY',
      date: itemForm.date,
      remark: itemForm.description,
      invoiceNo: itemForm.invoiceNo || null,
    }
    if (editingItem.value) {
      await updateReportItem(editingItem.value.itemId, payload)
      Message.success('费用项已更新')
    } else {
      await addReportItem(detail.value.reportId, payload)
      Message.success('费用项已添加')
    }
    itemVisible.value = false
    await reload()
    return true
  } catch (e) {
    return false
  } finally {
    itemSubmitting.value = false
  }
}

async function handleDeleteItem(item) {
  if (deletingItemId.value) return false
  deletingItemId.value = item.itemId
  try {
    await deleteReportItem(item.itemId)
    Message.success('费用项已删除')
    await reload()
    return true
  } catch (e) {
    return false
  } finally {
    deletingItemId.value = null
  }
}

/* 发票问题表格列 */
const issueColumns = [
  { title: '问题类型', dataIndex: 'issueType', slotName: 'issueType', width: 110 },
  { title: '严重度', dataIndex: 'severity', slotName: 'severity', width: 90 },
  { title: '状态', dataIndex: 'status', slotName: 'issueStatus', width: 90 },
  { title: '问题说明', dataIndex: 'message', slotName: 'message' },
  { title: '涉及金额', dataIndex: 'amount', slotName: 'issueAmount', width: 110 },
  { title: '建议操作', dataIndex: 'suggestion', slotName: 'issueSuggestion', width: 220 },
]
</script>

<style scoped lang="less">
.detail-spin {
  display: block;
  min-height: 200px;
}

/* ---------- 顶部概览卡 ---------- */
.head-card {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.head-main {
  min-width: 0;
  flex: 1;
}

.head-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.report-no {
  font-family: Consolas, Monaco, monospace;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 0.4px;
}

.head-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 10px;
  font-size: 13px;
  color: var(--tea-text-2);

  svg {
    margin-right: 4px;
    color: var(--tea-text-3);
  }
}

.meta-sep {
  width: 1px;
  height: 12px;
  background: var(--tea-border);
}

.head-amount {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-top: 12px;
}

.amount-label {
  font-size: 13px;
  color: var(--tea-text-3);
}

.amount-value {
  font-size: 30px;
  line-height: 1.1;
  font-weight: 600;
  color: var(--tea-text-1);
}

.amount-value .currency {
  font-size: 18px;
  margin-right: 2px;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.block-alert {
  margin: 12px 0;
}

.alert-lines {
  font-size: 13px;
  line-height: 1.8;
}

/* ---------- 两列布局 ---------- */
.detail-body {
  margin-top: 0;
}

.approval-steps {
  padding: 4px 0;
}

.item-head {
  margin-bottom: 12px;
}

.item-head .tea-block-title {
  margin-bottom: 0;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.amount {
  font-weight: 600;
}

.text-danger {
  color: var(--tea-danger);
}

.invoice-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.invoice-no {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  color: var(--tea-text-2);
}

/* ---------- 补充材料卡片 ---------- */
.supp-alert {
  margin-bottom: 12px;
}

.supp-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.supp-card {
  border: 1px solid var(--tea-border);
  border-radius: 4px;
  padding: 12px;
  background: #fff;

  &.is-pending {
    border-left: 3px solid var(--tea-warning);
    background: #fffdf7;
  }
}

.supp-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  font-size: 13px;
}

.supp-content {
  font-size: 13px;
  line-height: 1.7;
  color: var(--tea-text-1);
}

.supp-meta {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12px;
}

.type-tags {
  display: inline-flex;
  gap: 6px;
  flex-wrap: wrap;
}

.supp-require {
  margin-bottom: 12px;
  padding: 10px 12px;
  background: #fff7e8;
  border-radius: 4px;
  font-size: 13px;
  line-height: 1.7;
}

.supp-require-title {
  font-weight: 600;
  margin-bottom: 4px;
}

/* ---------- 金额构成 ---------- */
.summary-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.summary-row-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  margin-bottom: 4px;
}

.summary-amount {
  font-weight: 600;
}

.bar {
  height: 6px;
  border-radius: 3px;
  background: var(--tea-split);
  overflow: hidden;
}

.bar-inner {
  height: 100%;
  border-radius: 3px;
  transition: width 0.2s ease;
}

.summary-percent {
  margin-top: 2px;
  font-size: 12px;
  text-align: right;
}

.summary-total {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 10px;
  margin-top: 2px;
  border-top: 1px dashed var(--tea-border);
  font-weight: 600;
}

/* ---------- 审批时间线 ---------- */
.approval-timeline {
  padding-left: 2px;
}

.timeline-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
  font-weight: 500;
}

.timeline-desc {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.6;
}

/* ---------- 快捷操作 ---------- */
.quick-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.full-width {
  width: 100%;
}
</style>