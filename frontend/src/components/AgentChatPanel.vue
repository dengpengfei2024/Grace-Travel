<template>
  <div class="agent-chat" :style="{ height }">
    <!-- 工具调用过程（真实后端目前不发 tool 事件，Mock 模式会推送） -->
    <div class="chat-body" ref="bodyRef">
      <div v-if="messages.length === 0" class="chat-empty">
        <div class="empty-title">
          <icon-robot />
          AI 差旅助手
        </div>
        <p class="tea-muted">
          直接用一句话描述出差需求，我会抽取槽位、做差标校验并返回比价结果。
          抽取结果会实时回填到左侧表单，两边共用同一份草稿。
        </p>
        <div class="suggestions">
          <a-tag
            v-for="s in suggestions"
            :key="s"
            class="suggestion-tag"
            @click="handleSend(s)"
          >
            {{ s }}
          </a-tag>
        </div>
      </div>

      <div
        v-for="msg in messages"
        :key="msg.id"
        class="msg-row"
        :class="msg.role === 'user' ? 'is-user' : 'is-agent'"
      >
        <a-avatar :size="26" class="msg-avatar" :class="msg.role === 'user' ? 'user' : 'agent'">
          <template v-if="msg.role === 'user'">{{ userInitial }}</template>
          <icon-robot v-else />
        </a-avatar>

        <div class="msg-main">
          <!-- 工具调用状态条 -->
          <div v-if="showTools && msg.tools && msg.tools.length" class="tool-strip">
            <div class="tool-head">
              <icon-thunderbolt />
              工具调用
              <span class="tea-muted">{{ toolDoneCount(msg.tools) }}/{{ msg.tools.length }}</span>
            </div>
            <div v-for="tool in msg.tools" :key="tool.name" class="tool-line">
              <icon-loading v-if="tool.status === 'RUNNING'" class="spin" />
              <icon-check-circle-fill v-else-if="tool.status === 'SUCCESS'" class="ok" />
              <icon-exclamation-circle-fill v-else class="fail" />
              <span class="tool-name">{{ tool.label || tool.name }}</span>
              <span class="tool-summary tea-muted">{{ tool.summary || '执行中…' }}</span>
              <span v-if="tool.durationMs" class="tool-duration tea-muted">{{ tool.durationMs }}ms</span>
            </div>
          </div>

          <!-- 正文（打字机效果） -->
          <div class="msg-content">{{ msg.content }}<span v-if="msg.streaming" class="caret"></span></div>

          <!-- 失败重试 -->
          <div v-if="msg.error" class="msg-error">
            <icon-exclamation-circle />
            {{ msg.error }}
            <a-button type="text" size="mini" @click="handleSend(msg.question || '')">重试</a-button>
          </div>

          <div class="msg-meta tea-muted">
            {{ msg.time }}
            <span v-if="msg.role === 'assistant' && !msg.streaming && msg.content">· 已生成</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 进度条：plan_update 事件驱动 -->
    <div v-if="streaming && planTotal > 0" class="chat-progress">
      <a-progress :percent="planPercent" :show-text="false" size="small" />
      <span class="tea-muted">第 {{ planStep }}/{{ planTotal }} 步</span>
    </div>

    <!-- 输入区 -->
    <div class="chat-input">
      <a-textarea
        v-model="inputText"
        :placeholder="placeholder"
        :auto-size="{ minRows: 2, maxRows: 4 }"
        :disabled="sending"
        @keydown.enter.exact.prevent="handleSend()"
      />
      <div class="input-actions">
        <span class="tea-muted hint">Enter 发送 / Shift+Enter 换行</span>
        <div class="btns">
          <a-button v-if="streaming" size="small" status="danger" @click="handleStop">
            <template #icon><icon-stop /></template>
            停止
          </a-button>
          <a-button
            type="primary"
            size="small"
            :loading="sending || streaming"
            :disabled="!inputText.trim()"
            @click="handleSend()"
          >
            <template #icon><icon-send /></template>
            发送
          </a-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { createSession, sendMessage } from '@/api/modules/agent'
import { streamAgentReply } from '@/api/sse'
import { useAuthStore } from '@/stores/auth'

/**
 * Agent SSE 流式对话面板
 * 链路：POST /agent/sessions -> POST /agent/sessions/{sid}/messages（同步生成回复）
 *      -> GET /agent/sessions/{sid}/stream（SSE 回放 token 打字机）
 * 事件：plan_update / token / done / error（mock 额外有 tool）
 */
const props = defineProps({
  scene: { type: String, default: 'TRIP_PLAN' },
  tripId: { type: [Number, String], default: null },
  draftId: { type: [Number, String], default: null },
  height: { type: String, default: '460px' },
  placeholder: { type: String, default: '例如：下周从北京去上海，3 天，预算 3000 元，住得近一点' },
  suggestions: {
    type: Array,
    default: () => [
      '下周从北京去上海，3 天，预算 3000 元',
      '帮我看看上海住宿差标是多少',
      '这次出差需要提前审批吗？',
    ],
  },
  showTools: { type: Boolean, default: true },
})

const emit = defineEmits(['slots', 'session', 'done'])

const auth = useAuthStore()
const userInitial = computed(() => (auth.userName || '我').slice(0, 1))

const bodyRef = ref(null)
const inputText = ref('')
const messages = ref([])
const sending = ref(false)
const streaming = ref(false)
const planStep = ref(0)
const planTotal = ref(0)

const sessionId = ref('')
let abortController = null
let msgSeq = 0

const planPercent = computed(() =>
  planTotal.value ? Math.min(Math.round((planStep.value / planTotal.value) * 100), 100) : 0,
)

function nowTime() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

function toolDoneCount(tools) {
  return tools.filter((t) => t.status === 'SUCCESS' || t.status === 'FAILED').length
}

function scrollToBottom() {
  nextTick(() => {
    if (bodyRef.value) bodyRef.value.scrollTop = bodyRef.value.scrollHeight
  })
}

/** 确保会话存在（懒创建，避免每次进页面都建会话） */
async function ensureSession() {
  if (sessionId.value) return sessionId.value
  const res = await createSession({ scene: props.scene, tripId: props.tripId || undefined })
  sessionId.value = res.sessionId || res.id
  emit('session', sessionId.value)
  return sessionId.value
}

/**
 * 发送消息
 * @param {string} [text] 不传则取输入框内容（快捷提问直接传）
 */
async function handleSend(text) {
  const content = String(text ?? inputText.value).trim()
  if (!content || streaming.value) return
  if (content.length > 500) {
    Message.warning('单条消息不要超过 500 字')
    return
  }

  inputText.value = ''
  messages.value.push({
    id: `u-${(msgSeq += 1)}`,
    role: 'user',
    content,
    time: nowTime(),
    tools: [],
    streaming: false,
  })
  scrollToBottom()

  sending.value = true
  let assistant = null
  try {
    const sid = await ensureSession()
    const res = await sendMessage(sid, { content, clientMsgId: `c-${Date.now()}` })

    // 助手占位消息（工具条 + 打字机内容都写在这条消息上）
    assistant = reactive({
      id: `a-${(msgSeq += 1)}`,
      role: 'assistant',
      content: '',
      time: nowTime(),
      tools: [],
      streaming: true,
      error: '',
      question: content,
    })
    messages.value.push(assistant)

    planStep.value = 1
    planTotal.value = 0
    streaming.value = true
    abortController = new AbortController()

    await streamAgentReply({
      sessionId: sid,
      runId: res.runId,
      streamUrl: res.streamUrl,
      signal: abortController.signal,
      onEvent: (evt) => {
        const { event, data } = evt
        if (event === 'plan_update') {
          planStep.value = data.step || planStep.value
          planTotal.value = data.total || planTotal.value
        } else if (event === 'tool') {
          // 同名工具：RUNNING 时插入，SUCCESS 时更新
          const exist = assistant.tools.find((t) => t.name === data.name)
          if (exist) {
            exist.status = data.status
            exist.summary = data.summary || exist.summary
            exist.durationMs = data.durationMs || exist.durationMs
          } else {
            assistant.tools.push({ ...data })
          }
        } else if (event === 'token') {
          assistant.content += data.delta || ''
          scrollToBottom()
        } else if (event === 'done') {
          assistant.streaming = false
          planStep.value = planTotal.value
        } else if (event === 'error') {
          assistant.streaming = false
          assistant.error = data.message || '生成失败'
        }
      },
    })

    // 正常结束后：通知父级做槽位抽取（DualModeEntry 负责调 extract）
    if (!assistant.error && assistant.content) {
      emit('done', { text: content, reply: assistant.content, runId: res.runId })
      emit('slots', { text: content, runId: res.runId })
    }
  } catch (e) {
    if (e?.name === 'AbortError') {
      if (assistant) {
        assistant.streaming = false
        assistant.content += '\n（已停止生成）'
      }
    } else {
      if (assistant) {
        assistant.streaming = false
        assistant.error = e.message || '对话失败'
      } else {
        Message.error(e.message || '对话失败')
      }
    }
  } finally {
    sending.value = false
    streaming.value = false
    scrollToBottom()
  }
}

function handleStop() {
  if (abortController) {
    abortController.abort()
    abortController = null
  }
  streaming.value = false
}

onBeforeUnmount(() => {
  if (abortController) abortController.abort()
})

defineExpose({ send: handleSend, stop: handleStop })
</script>

<style scoped lang="less">
.agent-chat {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  background: #fafbfc;
  overflow: hidden;
}

.chat-body {
  flex: 1;
  overflow-y: auto;
  padding: 14px 16px;
}

.chat-empty {
  padding: 12px 4px;

  .empty-title {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 13px;
    font-weight: 600;
    color: var(--tea-text-1);
    margin-bottom: 8px;
  }

  p {
    margin: 0 0 12px;
    line-height: 1.7;
    font-size: 12px;
  }
}

.suggestions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.suggestion-tag {
  cursor: pointer;
  background: #fff;
}

.msg-row {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;

  &.is-user {
    flex-direction: row-reverse;

    .msg-main {
      align-items: flex-end;
    }

    .msg-content {
      background: var(--tea-primary-light);
      border-color: #bedaff;
    }
  }
}

.msg-avatar {
  flex: 0 0 26px;
  font-size: 12px;

  &.user {
    background: var(--tea-primary);
    color: #fff;
  }

  &.agent {
    background: #e8ffea;
    color: var(--tea-success);
  }
}

.msg-main {
  display: flex;
  flex-direction: column;
  max-width: 88%;
  min-width: 0;
}

.msg-content {
  padding: 8px 12px;
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: 4px;
  font-size: 13px;
  line-height: 1.75;
  color: var(--tea-text-1);
  white-space: pre-wrap;
  word-break: break-word;
}

.caret {
  display: inline-block;
  width: 2px;
  height: 13px;
  background: var(--tea-primary);
  margin-left: 2px;
  vertical-align: -2px;
  animation: blink 1s step-end infinite;
}

@keyframes blink {
  50% {
    opacity: 0;
  }
}

.tool-strip {
  width: 100%;
  margin-bottom: 6px;
  padding: 8px 10px;
  background: #fff;
  border: 1px dashed #d9dde3;
  border-radius: 4px;
}

.tool-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--tea-text-2);
  margin-bottom: 4px;
}

.tool-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  line-height: 20px;
  color: var(--tea-text-2);
}

.tool-name {
  flex: 0 0 auto;
  color: var(--tea-text-1);
}

.tool-summary {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tool-duration {
  flex: 0 0 auto;
}

.spin {
  animation: spin 1s linear infinite;
  color: var(--tea-primary);
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.ok {
  color: var(--tea-success);
}

.fail {
  color: var(--tea-danger);
}

.msg-error {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--tea-danger);
}

.msg-meta {
  font-size: 11px;
  margin-top: 4px;
}

.chat-progress {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px 6px;

  :deep(.arco-progress) {
    flex: 1;
  }
}

.chat-input {
  border-top: 1px solid var(--tea-border);
  background: #fff;
  padding: 10px 12px;
}

.input-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}

.hint {
  font-size: 11px;
}

.btns {
  display: flex;
  gap: 8px;
}
</style>