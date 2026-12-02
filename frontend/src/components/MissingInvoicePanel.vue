<template>
  <div class="missing-invoice-panel">
    <!-- 有缺票：红色阻断提示 + 明细 + 操作 -->
    <template v-if="list.length > 0">
      <div class="tea-risk is-danger">
        <icon-exclamation-circle-fill class="risk-icon" />
        <div>
          <div class="tea-risk-title">
            缺票 {{ list.length }} 张，合计 ¥{{ money(totalGap) }}
          </div>
          <div>缺票属于提交阻断项，补齐发票前无法提交审批，将影响报销进度。</div>
        </div>
      </div>

      <div class="panel-toolbar">
        <span class="tea-muted">缺票明细（{{ list.length }}）</span>
        <div class="tea-gap-8">
          <a-popover trigger="click" position="br">
            <a-button size="small" type="text">
              <template #icon><icon-question-circle /></template>
              查看缺票规则
            </a-button>
            <template #content>
              <ol class="rule-list">
                <li>差旅结束后 7 天内补齐发票，逾期财务有权驳回单据。</li>
                <li>住宿类发票由系统自动匹配；机票、餐费、交通需上传对应发票。</li>
                <li>确实无法开票的，请在补充材料中说明原因，由部门经理确认。</li>
              </ol>
            </template>
          </a-popover>
          <a-button size="small" :loading="reminding" :disabled="reminded" @click="handleRemind">
            <template #icon><icon-notification /></template>
            {{ reminded ? '已提醒提交人' : '一键提醒提交人' }}
          </a-button>
          <a-button size="small" type="primary" @click="openUpload">
            <template #icon><icon-upload /></template>
            上传补票
          </a-button>
        </div>
      </div>

      <a-table
        :data="list"
        :columns="columns"
        :pagination="false"
        row-key="missingId"
        size="small"
        :bordered="false"
        class="tea-table-dense"
      >
        <template #trip="{ record }">
          <div class="cell-main">{{ record.tripNo || '-' }}</div>
          <div class="tea-muted">{{ record.route || record.tripTitle || '-' }}</div>
        </template>
        <template #category="{ record }">
          <StatusTag kind="expenseCategory" :value="record.category" />
        </template>
        <template #amount="{ record }">
          <span class="amount">¥{{ money(record.gapAmount || record.expectedAmount || record.amount) }}</span>
        </template>
        <template #date="{ record }">{{ date(record.date) }}</template>
        <template #reason="{ record }">
          <div>{{ record.reason || '未匹配到发票' }}</div>
          <div v-if="record.matchedAmount" class="tea-muted">
            已匹配 ¥{{ money(record.matchedAmount) }}
          </div>
        </template>
        <template #suggestion="{ record }">
          <span class="suggestion">{{ record.suggestion || '请补充发票' }}</span>
        </template>
      </a-table>
    </template>

    <!-- 无缺票：绿色空态 -->
    <div v-else class="tea-risk is-success">
      <icon-check-circle-fill class="risk-icon" />
      <div>
        <div class="tea-risk-title">发票齐全，可正常提交</div>
        <div>系统未检测到缺票阻断项，报销单可正常提交审批。</div>
      </div>
    </div>

    <!-- 上传补票弹窗：Mock 演示只做登记，真实上传走发票域 /invoices/upload -->
    <a-modal
      v-model:visible="uploadVisible"
      title="上传补票"
      :on-before-ok="handleUpload"
      ok-text="提交"
      cancel-text="取消"
      :mask-closable="false"
      @cancel="resetUpload"
    >
      <a-form :model="uploadForm" layout="vertical">
        <a-form-item label="发票文件" required>
          <a-upload
            v-model:file-list="fileList"
            :auto-upload="false"
            :limit="1"
            accept="image/*,.pdf"
            draggable
            tip="支持 jpg / png / pdf，单个文件不超过 20MB"
          />
        </a-form-item>
        <a-form-item label="发票号码" required>
          <a-input
            v-model="uploadForm.invoiceNo"
            placeholder="请输入发票号码（8~20 位数字）"
            allow-clear
            :max-length="20"
          />
        </a-form-item>
        <a-form-item label="发票金额（元）" required>
          <a-input-number
            v-model="uploadForm.amount"
            placeholder="请输入发票金额"
            :min="0.01"
            :precision="2"
            :step="10"
            class="full-width"
          />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { money, date } from '@/utils/format'
import { remindReport } from '@/api/modules/expense'

/**
 * 缺票提醒模块
 * - 展示缺票明细与合计缺口，缺票为提交阻断项
 * - 支持一键提醒提交人（调用后端 /expenses/reports/{id}/remind，4 小时节流）
 * - 支持上传补票（Mock 演示：本地校验后登记，真实环境对接发票上传接口）
 */
const props = defineProps({
  /** 报销单 ID */
  reportId: { type: [Number, String], default: null },
  /** 缺票明细数组，可空 */
  missingList: { type: Array, default: () => [] },
})

const emit = defineEmits(['remind', 'refresh'])

const list = computed(() => props.missingList || [])
const totalGap = computed(() =>
  list.value.reduce((sum, item) => sum + Number(item.gapAmount || item.amount || 0), 0),
)

const columns = [
  { title: '行程', dataIndex: 'tripNo', slotName: 'trip', width: 180 },
  { title: '类别', dataIndex: 'category', slotName: 'category', width: 90 },
  { title: '缺口金额', dataIndex: 'gapAmount', slotName: 'amount', width: 110 },
  { title: '发生日期', dataIndex: 'date', slotName: 'date', width: 110 },
  { title: '缺失原因', dataIndex: 'reason', slotName: 'reason' },
  { title: '建议操作', dataIndex: 'suggestion', slotName: 'suggestion', width: 220 },
]

/* ---------------- 一键提醒 ---------------- */
const reminding = ref(false)
const reminded = ref(false)

async function handleRemind() {
  if (reminding.value || reminded.value) return
  if (!props.reportId) {
    Message.warning('报销单信息缺失，无法提醒')
    return
  }
  reminding.value = true
  try {
    await remindReport(props.reportId)
    reminded.value = true
    // 成功提示交给父组件统一处理，面板只负责状态与 loading
    emit('remind')
  } catch (e) {
    // 频繁提醒（30022）等业务错误已由 request 拦截器统一提示
  } finally {
    reminding.value = false
  }
}

/* ---------------- 上传补票 ---------------- */
const uploadVisible = ref(false)
const uploading = ref(false)
const fileList = ref([])
const uploadForm = reactive({ invoiceNo: '', amount: null })

function openUpload() {
  uploadVisible.value = true
}

function resetUpload() {
  fileList.value = []
  uploadForm.invoiceNo = ''
  uploadForm.amount = null
  uploading.value = false
}

/** 上传补票：前端校验 → 模拟登记 → 通知父组件刷新详情 */
async function handleUpload() {
  if (uploading.value) return false
  if (!fileList.value.length) {
    Message.warning('请先选择发票文件')
    return false
  }
  if (!/^\d{8,20}$/.test(String(uploadForm.invoiceNo || '').trim())) {
    Message.warning('请输入 8~20 位数字的发票号码')
    return false
  }
  if (!(Number(uploadForm.amount) > 0)) {
    Message.warning('请输入大于 0 的发票金额')
    return false
  }
  uploading.value = true
  try {
    // Mock 环境没有发票上传接口，这里模拟一次异步登记耗时
    await new Promise((resolve) => setTimeout(resolve, 300))
    Message.success('补票信息已提交，财务将在 1 个工作日内核验')
    uploadVisible.value = false
    emit('refresh')
    return true
  } finally {
    uploading.value = false
  }
}

// 切换报销单时重置提醒状态，避免上一张单据的"已提醒"串场
watch(
  () => props.reportId,
  () => {
    reminded.value = false
  },
)
</script>

<style scoped lang="less">
.missing-invoice-panel {
  .risk-icon {
    color: var(--tea-danger);
    font-size: 16px;
    flex: 0 0 16px;
    margin-top: 2px;
  }
}

.is-success .risk-icon {
  color: var(--tea-success);
}

.panel-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 12px 0 8px;
  flex-wrap: wrap;
}

.cell-main {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  color: var(--tea-text-1);
}

.amount {
  font-weight: 600;
  color: var(--tea-danger);
}

.suggestion {
  color: var(--tea-text-2);
}

.rule-list {
  margin: 0;
  padding-left: 18px;
  max-width: 320px;
  line-height: 1.8;
  font-size: 13px;
}

.full-width {
  width: 100%;
}
</style>