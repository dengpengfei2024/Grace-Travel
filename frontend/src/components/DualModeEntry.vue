<template>
  <div class="dual-mode">
    <!-- 顶部：模式切换 + 保存状态 + 提交 -->
    <div class="dual-head">
      <div class="mode-switch">
        <a-radio-group v-model="activeTab" type="button" size="small">
          <a-radio value="FORM">
            <template #icon><icon-form /></template>
            快捷表单
          </a-radio>
          <a-radio value="CHAT">
            <template #icon><icon-robot /></template>
            AI 对话 Agent
          </a-radio>
        </a-radio-group>
        <span class="mode-hint tea-muted">
          {{ activeTab === 'FORM' ? '表单与对话共用同一份草稿' : '对话抽取的槽位会实时回填左侧表单' }}
        </span>
      </div>

      <div class="head-right">
        <a-tag :color="missingKeys.length ? 'orange' : 'green'" size="small">
          必填 {{ requiredTotal - missingKeys.length }}/{{ requiredTotal }}
        </a-tag>
        <a-tag size="small" color="gray">v{{ version }}</a-tag>
        <span class="save-state tea-muted">
          <icon-loading v-if="saving" class="spin" />
          <icon-check v-else-if="!saving && draft" />
          {{ saving ? '保存中…' : '已保存' }}
        </span>
        <a-button
          type="primary"
          size="small"
          :loading="committing"
          :disabled="!canSubmit || saving || extracting"
          @click="handleCommit"
        >
          提交差旅申请
        </a-button>
      </div>
    </div>

    <!-- 缺少必填提示 -->
    <a-alert
      v-if="missingKeys.length"
      type="warning"
      class="dual-alert"
      :title="`还有 ${missingLabels.length} 个必填项未填写：${missingLabels.join('、')}`"
      :show-icon="true"
    />

    <div class="dual-body">
      <!-- 左侧：双子视图（同源） -->
      <div class="dual-main" :class="{ 'is-plain': !showInspector }">
        <a-spin :loading="loading" style="width: 100%">
          <!-- 视图 1：快捷表单 -->
          <template v-if="activeTab === 'FORM'">
            <div v-if="!draft" class="tea-empty">草稿尚未就绪…</div>
            <FormRenderer
              v-else
              :steps="schema?.steps || []"
              :slots="slots"
              :low-confidence-keys="lowConfidenceKeys"
              :disabled="saving || committing"
              @change="onFormChange"
            />
          </template>

          <!-- 视图 2：AI 对话（SSE 流式） -->
          <template v-else>
            <AgentChatPanel
              :key="'chat-' + draftId"
              scene="TRIP_PLAN"
              :draft-id="draftId"
              height="520px"
              :suggestions="chatSuggestions"
              @done="onChatDone"
            />
          </template>
        </a-spin>
      </div>

      <!-- 右侧：槽位检查面板（双模同源的可视化证据） -->
      <aside v-if="showInspector" class="dual-inspector">
        <div class="inspector-title">
          <span>槽位明细</span>
          <a-tooltip content="槽位是表单与对话共用的数据结构，source 表示这个值是谁写的">
            <icon-info-circle class="tea-muted" />
          </a-tooltip>
        </div>

        <!-- 来源统计 -->
        <div class="source-stats">
          <a-tag
            v-for="s in sourceStats"
            :key="s.source"
            size="small"
            :color="s.count ? 'arcoblue' : 'gray'"
          >
            {{ s.label }} {{ s.count }}
          </a-tag>
        </div>

        <!-- 槽位清单 -->
        <div class="slot-list">
          <div
            v-for="field in slotFields"
            :key="field.key"
            class="slot-item"
            :class="{ 'is-missing': isMissing(field.key), 'is-low': isLow(field.key) }"
          >
            <div class="slot-line">
              <span class="slot-label">
                <span class="dot" :class="dotClass(field.key)"></span>
                {{ field.label }}
              </span>
              <StatusTag
                v-if="slotOf(field.key)"
                kind="slotSource"
                :value="slotOf(field.key).source"
                size="mini"
              />
              <a-tag v-else size="mini" color="gray">未填写</a-tag>
            </div>
            <div class="slot-value">
              <span v-if="displaySlot(field.key)" class="value-text">{{ displaySlot(field.key) }}</span>
              <span v-else class="tea-muted">{{ isMissing(field.key) ? '必填未填' : '未填写' }}</span>
              <span v-if="isLow(field.key)" class="conf">
                置信度 {{ ((slotOf(field.key)?.confidence ?? 0) * 100).toFixed(0) }}%
                <a-button type="text" size="mini" @click="confirmSlot(field.key)">确认</a-button>
              </span>
            </div>
          </div>
        </div>

        <div class="inspector-foot tea-muted">
          草稿 #{{ draftId || '-' }} · 最后更新 {{ lastUpdated }}
        </div>
      </aside>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import FormRenderer from '@/components/FormRenderer.vue'
import AgentChatPanel from '@/components/AgentChatPanel.vue'
import StatusTag from '@/components/StatusTag.vue'
import { useDraft } from '@/composables/useDraft'
import { datetime } from '@/utils/format'

/**
 * 双模同源入口
 * ┌ 快捷表单（FORM）  ┐
 * │                   ├─ 共用同一 draft.slots（一个 draftId + version）
 * └ AI 对话 Agent（CHAT）┘
 * 表单写入：source=FORM（优先级最高，AI 不覆盖）
 * 对话抽取：source=CHAT（带 confidence，低置信度需人工确认）
 */
const props = defineProps({
  draftId: { type: [Number, String], default: null },
  scene: { type: String, default: 'TRIP_APPLY' },
  mode: { type: String, default: 'FORM' },
  showInspector: { type: Boolean, default: true },
})

const emit = defineEmits(['ready', 'committed', 'change', 'error'])

const activeTab = ref(props.mode === 'CHAT' ? 'CHAT' : 'FORM')

const {
  draft,
  schema,
  loading,
  saving,
  extracting,
  committing,
  errorMsg,
  draftId,
  version,
  slots,
  missingKeys,
  lowConfidenceKeys,
  canSubmit,
  fieldMap,
  slotOf,
  isLowConfidence,
  init,
  setSlot,
  extract,
  commit,
} = useDraft({ draftId: props.draftId, scene: props.scene, mode: props.mode })

const chatSuggestions = [
  '下周从北京去上海，3 天，预算 3000 元，住得近一点',
  '客户现场实施，11 月 24 号出发，26 号回来',
  '帮我看看去上海出差的住宿标准',
]

/* ---------------- 派生展示 ---------------- */
const requiredTotal = computed(() => schema.value?.requiredKeys?.length || 0)
const missingLabels = computed(() =>
  missingKeys.value.map((k) => fieldMap.value[k]?.label || k),
)

/** 槽位面板要展示的字段顺序（按 schema 顺序，只展示有意义的字段） */
const slotFields = computed(() =>
  Object.keys(fieldMap.value)
    .map((k) => fieldMap.value[k])
    .filter((f) => f.key !== 'trip.currency'),
)

const SOURCE_LABELS = { SYSTEM: '系统', TEMPLATE: '模板', FORM: '表单', CHAT: '对话' }

const sourceStats = computed(() => {
  const counts = { SYSTEM: 0, TEMPLATE: 0, FORM: 0, CHAT: 0 }
  Object.values(slots.value).forEach((s) => {
    if (s && s.value !== null && s.value !== '' && counts[s.source] !== undefined) counts[s.source] += 1
  })
  return Object.keys(counts).map((source) => ({
    source,
    label: SOURCE_LABELS[source],
    count: counts[source],
  }))
})

const lastUpdated = computed(() => {
  const ts = draft.value?.updatedAt
  if (!ts) return '-'
  const latest = Object.values(slots.value)
    .map((s) => s?.updatedAt)
    .filter(Boolean)
    .sort()
    .pop()
  return datetime(latest || ts, 'HH:mm:ss')
})

function isMissing(key) {
  return missingKeys.value.includes(key)
}

function isLow(key) {
  return isLowConfidence(key)
}

function dotClass(key) {
  if (isMissing(key)) return 'is-missing'
  if (isLow(key)) return 'is-low'
  return 'is-ok'
}

function displaySlot(key) {
  const v = slotOf(key)?.value
  if (v === null || v === undefined || v === '') return ''
  if (Array.isArray(v)) return `${v.length} 段行程`
  return String(v)
}

/* ---------------- 交互 ---------------- */
/** 表单字段变化：写入同一份草稿（source=FORM） */
function onFormChange({ key, value }) {
  setSlot(key, value)
}

/** 低置信度确认：等价于用户用表单改了一遍（source 变为 FORM、置信度 1.0） */
function confirmSlot(key) {
  const v = slotOf(key)?.value
  setSlot(key, v)
  Message.success(`已确认「${fieldMap.value[key]?.label || key}」`)
}

/** 对话完成：抽取槽位并回填（这就是"AI 对话 -> 表单"的方向） */
async function onChatDone({ text }) {
  try {
    const res = await extract(text)
    const count = Object.keys(res?.slots || {}).length
    if (count > 0) {
      Message.success(`已从对话抽取 ${count} 个槽位，并同步到表单`)
    } else {
      Message.info('这段描述没有抽到新的槽位，可以补充城市 / 日期 / 预算')
    }
    if (res?.needConfirmKeys?.length) {
      Message.warning(`有 ${res.needConfirmKeys.length} 个字段置信度较低，请在右侧确认`)
    }
  } catch (e) {
    // 错误提示已由请求层统一处理
  }
}

/** 提交：缺必填 -> 低置信度二次确认 -> commit */
async function handleCommit() {
  if (!canSubmit.value) {
    Message.warning(`请先补齐必填项：${missingLabels.value.join('、')}`)
    return
  }

  const doCommit = async (confirmLowConfidence) => {
    try {
      const res = await commit({ target: 'TRIP', confirmLowConfidence })
      emit('committed', res)
    } catch (e) {
      // 统一错误提示已处理
    }
  }

  if (lowConfidenceKeys.value.length > 0) {
    Modal.confirm({
      title: '存在低置信度字段',
      content: `以下字段由 AI 抽取且置信度较低：${lowConfidenceKeys.value
        .map((k) => fieldMap.value[k]?.label || k)
        .join('、')}。确认这些值无误并继续提交？`,
      okText: '确认并提交',
      cancelText: '我再看看',
      onOk: () => doCommit(true),
    })
    return
  }

  Modal.confirm({
    title: '提交差旅申请',
    content: '提交后将进入审批流程，同时生成行程卡片（plan-card）供你确认行程。',
    okText: '提交',
    cancelText: '取消',
    onOk: () => doCommit(false),
  })
}

/* ---------------- 生命周期 ---------------- */
onMounted(async () => {
  try {
    const d = await init()
    emit('ready', d)
  } catch (e) {
    emit('error', e)
  }
})

// 草稿变化通知父级（父页面可用于刷新列表 / 面包屑）
watch(
  () => draft.value?.version,
  () => {
    if (draft.value) emit('change', draft.value)
  },
)
</script>

<style scoped lang="less">
.dual-mode {
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 14px 16px 16px;
}

.dual-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.mode-switch {
  display: flex;
  align-items: center;
  gap: 10px;
}

.mode-hint {
  font-size: 12px;
}

.head-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.save-state {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  min-width: 62px;
}

.spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.dual-alert {
  margin-bottom: 10px;
}

.dual-body {
  display: flex;
  gap: 16px;
  align-items: stretch;
}

.dual-main {
  flex: 1;
  min-width: 0;

  &.is-plain {
    flex: 1 1 100%;
  }
}

.dual-inspector {
  flex: 0 0 260px;
  border-left: 1px solid var(--tea-split);
  padding-left: 16px;
  display: flex;
  flex-direction: column;
}

.inspector-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 8px;
}

.source-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
}

.slot-list {
  flex: 1;
  overflow-y: auto;
  max-height: 470px;
}

.slot-item {
  padding: 7px 8px;
  border-radius: 4px;
  border: 1px solid transparent;
  margin-bottom: 6px;
  background: #fafbfc;

  &.is-missing {
    background: #fff8f0;
  }

  &.is-low {
    background: #fffbe8;
  }
}

.slot-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  font-size: 12px;
  color: var(--tea-text-2);
}

.slot-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  truncate: true;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: 0 0 6px;

  &.is-ok {
    background: var(--tea-success);
  }

  &.is-low {
    background: var(--tea-warning);
  }

  &.is-missing {
    background: #c9cdd4;
  }
}

.slot-value {
  margin-top: 4px;
  font-size: 12px;
  color: var(--tea-text-1);
  line-height: 18px;
  word-break: break-all;
}

.value-text {
  font-weight: 500;
}

.conf {
  display: block;
  margin-top: 2px;
  font-size: 11px;
  color: var(--tea-warning);
}

.inspector-foot {
  padding-top: 8px;
  border-top: 1px solid var(--tea-split);
  font-size: 11px;
}
</style>