<template>
  <div class="tea-page workbench">
    <!-- ========== 欢迎区 ========== -->
    <div class="welcome">
      <div class="welcome-left">
        <div class="welcome-title">
          {{ greeting }}，{{ auth.userName }}
          <StatusTag kind="role" :value="auth.role" />
        </div>
        <div class="welcome-sub tea-muted">
          {{ auth.deptName || '—' }} · 今天有
          <b>{{ stats.pendingApprovals }}</b> 项待审批、
          <b>{{ stats.pendingReports }}</b> 张报销单待处理、
          <b>{{ stats.missingInvoices }}</b> 张发票缺失
        </div>
      </div>
      <div class="welcome-actions">
        <a-button size="small" @click="go('/expenses/reports')">
          <template #icon><icon-file /></template>
          我的报销
        </a-button>
        <a-button size="small" @click="go('/policy-qa')">
          <template #icon><icon-book /></template>
          制度问答
        </a-button>
        <a-button type="primary" size="small" @click="go('/approvals')" v-if="canApprove">
          <template #icon><icon-check-circle /></template>
          去审批（{{ stats.pendingApprovals }}）
        </a-button>
      </div>
    </div>

    <!-- ========== 指标卡 ========== -->
    <a-row :gutter="12" class="stat-row">
      <a-col :span="6" v-for="card in statCards" :key="card.label">
        <div class="stat-card">
          <div class="stat-label">
            <component :is="card.icon" />
            {{ card.label }}
          </div>
          <div class="stat-value" :class="card.tone">{{ card.value }}</div>
          <div class="stat-hint tea-muted">{{ card.hint }}</div>
        </div>
      </a-col>
    </a-row>

    <!-- ========== 核心：双模同源入口 ========== -->
    <div class="section-head">
      <div class="section-title">
        <span class="bar"></span>
        新建差旅申请
        <a-tag size="small" color="arcoblue">双模同源</a-tag>
      </div>
      <span class="tea-muted section-desc">
        快捷表单与 AI 对话共用同一份草稿槽位，任一侧修改都会同步到另一侧
      </span>
    </div>

    <DualModeEntry
      :mode="entryMode"
      scene="TRIP_APPLY"
      @ready="onDraftReady"
      @committed="onCommitted"
      @change="onDraftChange"
    />

    <!-- ========== 最近差旅 ========== -->
    <div class="section-head">
      <div class="section-title">
        <span class="bar"></span>
        最近差旅
      </div>
      <a-button type="text" size="small" @click="go('/trips')">
        查看全部
        <template #icon><icon-right /></template>
      </a-button>
    </div>

    <div class="tea-block">
      <a-table
        :data="recentTrips"
        :loading="loadingTrips"
        :pagination="false"
        row-key="tripId"
        size="small"
        :bordered="false"
        @row-click="onTripRowClick"
      >
        <template #columns>
          <a-table-column title="单号" data-index="tripNo" :width="170">
            <template #cell="{ record }">
              <span class="tea-mono">{{ record.tripNo || '-' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="事由" data-index="purpose" ellipsis />
          <a-table-column title="行程" :width="170">
            <template #cell="{ record }">
              {{ record.origin || '-' }} → {{ record.destination || '-' }}
            </template>
          </a-table-column>
          <a-table-column title="日期" :width="190">
            <template #cell="{ record }">
              {{ record.startDate || '-' }} ~ {{ record.endDate || '-' }}
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="100">
            <template #cell="{ record }">
              <StatusTag kind="trip" :value="record.status" />
            </template>
          </a-table-column>
          <a-table-column title="预估金额" :width="120" align="right">
            <template #cell="{ record }">
              {{ money(record.totalAmount || record.budgetAmount) }}
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="90">
            <template #cell="{ record }">
              <a-button type="text" size="mini" @click.stop="go(`/trips/${record.tripId}`)">
                详情
              </a-button>
            </template>
          </a-table-column>
        </template>
        <template #empty>
          <div class="tea-empty">
            还没有差旅记录，在上方用「快捷表单」或「AI 对话」创建第一笔申请
          </div>
        </template>
      </a-table>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import DualModeEntry from '@/components/DualModeEntry.vue'
import StatusTag from '@/components/StatusTag.vue'
import { useAuthStore } from '@/stores/auth'
import { http } from '@/api/request'
import { money } from '@/utils/format'

/**
 * 员工工作台
 * 核心是「双模同源入口」：同一份草稿同时被快捷表单与 Agent 对话编辑
 * 顶部指标通过已有接口聚合（失败时静默降级为 -，不影响主流程）
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const loadingTrips = ref(false)
const recentTrips = ref([])
const stats = reactive({
  pendingApprovals: '-',
  pendingReports: '-',
  missingInvoices: '-',
  monthAmount: '-',
})

/** 从 /workbench?mode=chat 进入时默认打开对话 Tab */
const entryMode = computed(() => (route.query.mode === 'chat' ? 'CHAT' : 'FORM'))

const canApprove = computed(() => auth.hasRole(['APPROVER', 'FINANCE', 'TENANT_ADMIN']))

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 12) return '上午好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const statCards = computed(() => [
  {
    label: '待我审批',
    value: stats.pendingApprovals,
    hint: '进入审批工作台处理',
    icon: 'icon-check-circle',
    tone: Number(stats.pendingApprovals) > 0 ? 'is-warn' : '',
  },
  {
    label: '待处理报销',
    value: stats.pendingReports,
    hint: '草稿 / 待补材料',
    icon: 'icon-file',
    tone: '',
  },
  {
    label: '缺失发票',
    value: stats.missingInvoices,
    hint: '补齐后才可提交',
    icon: 'icon-exclamation-circle',
    tone: Number(stats.missingInvoices) > 0 ? 'is-danger' : '',
  },
  {
    label: '本月差旅预估',
    value: stats.monthAmount,
    hint: '含草稿与审批中',
    icon: 'icon-bar-chart',
    tone: '',
  },
])

function go(path) {
  router.push(path)
}

function onTripRowClick(record) {
  go(`/trips/${record.tripId}`)
}

function onDraftReady(draft) {
  // 草稿就绪（可用于埋点或标题展示）
  if (draft?.draftId) {
    // 示例：把草稿号同步到浏览器标题，方便面试时展示"同源"
    document.title = `草稿 #${draft.draftId} · 工作台`
  }
}

function onDraftChange() {
  // 槽位变更：此处可做自动保存提示，useDraft 内已处理持久化
}

/** 提交成功 -> 跳行程详情并提示确认行程卡片 */
function onCommitted(res) {
  Message.success(`已提交差旅申请 ${res?.tripNo || ''}，请确认行程卡片`)
  if (res?.nextAction === 'CONFIRM_PLAN_CARD' && res.tripId) {
    router.push(`/trips/${res.tripId}`)
  } else if (res?.bizType === 'EXPENSE' && res?.bizId) {
    router.push(`/expenses/reports/${res.bizId}`)
  } else {
    router.push('/trips')
  }
}

/** 并发拉取聚合指标：任一接口失败不影响其余 */
async function loadStats() {
  // 缺票接口按差旅维度查询，取最近一条差旅；没有差旅则跳过
  const latestTripId = recentTrips.value[0]?.tripId

  const [approvals, reports, missing] = await Promise.allSettled([
    http.get('/employee/approvals', { page: 1, size: 50 }),
    http.get('/expenses/reports', { page: 1, size: 50 }),
    latestTripId
      ? http.get('/employee/expenses/missing-invoices', { tripId: latestTripId })
      : Promise.resolve({ list: [] }),
  ])

  if (approvals.status === 'fulfilled') {
    const data = approvals.value
    const list = Array.isArray(data) ? data : data?.list || []
    stats.pendingApprovals = list.filter((a) => a.status === 'PENDING').length
  }
  if (reports.status === 'fulfilled') {
    const data = reports.value
    const list = Array.isArray(data) ? data : data?.list || []
    stats.pendingReports = list.filter((r) =>
      ['DRAFT', 'NEED_SUPPLEMENT', 'SUBMITTED'].includes(r.status),
    ).length
    const now = new Date()
    const monthPrefix = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
    const sum = list
      .filter((r) => String(r.submittedAt || '').startsWith(monthPrefix))
      .reduce((acc, r) => acc + Number(r.totalAmount || 0), 0)
    stats.monthAmount = money(sum, 'CNY', true)
  }
  if (missing.status === 'fulfilled') {
    const data = missing.value
    const list = Array.isArray(data) ? data : data?.list || []
    stats.missingInvoices = list.length
  }
}

async function loadTrips() {
  loadingTrips.value = true
  try {
    const data = await http.get('/employee/trips', { page: 1, size: 5 })
    recentTrips.value = Array.isArray(data) ? data : data?.list || []
  } catch (e) {
    recentTrips.value = []
  } finally {
    loadingTrips.value = false
  }
}

onMounted(async () => {
  // 先取差旅列表（缺票统计依赖最近一条差旅），再聚合指标
  await loadTrips()
  await loadStats()
})
</script>

<style scoped lang="less">
.welcome {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 16px 20px;
  margin-bottom: 12px;
}

.welcome-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.welcome-sub {
  margin-top: 6px;
  font-size: 13px;

  b {
    color: var(--tea-text-1);
    font-weight: 600;
    padding: 0 2px;
  }
}

.welcome-actions {
  display: flex;
  gap: 8px;
}

.stat-row {
  margin-bottom: 16px;
}

.stat-card {
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 14px 16px;
}

.stat-label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--tea-text-3);
}

.stat-value {
  margin-top: 6px;
  font-size: 22px;
  font-weight: 600;
  line-height: 28px;
  color: var(--tea-text-1);

  &.is-warn {
    color: var(--tea-warning);
  }

  &.is-danger {
    color: var(--tea-danger);
  }
}

.stat-hint {
  margin-top: 2px;
  font-size: 11px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 18px 0 10px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.section-title .bar {
  width: 3px;
  height: 14px;
  border-radius: 2px;
  background: var(--tea-primary);
}

.section-desc {
  font-size: 12px;
}
</style>