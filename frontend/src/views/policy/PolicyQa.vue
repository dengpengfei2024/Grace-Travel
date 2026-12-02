<template>
  <div class="tea-page">
    <!-- ==================== 页面标题 / 说明 ==================== -->
    <div class="tea-page-title">
      <h2>
        制度问答（RAG）
        <span class="sub">回答附带制度条款引用，引用来自已发布的制度文档</span>
      </h2>
      <div class="tea-gap-8">
        <a-tag v-if="rules.length" size="small" color="arcoblue">
          规则引擎 {{ rules.length }} 条
        </a-tag>
        <a-tag v-if="documents.length" size="small">
          已发布制度 {{ documents.length }} 份
        </a-tag>
      </div>
    </div>

    <!-- ==================== 两栏：左对话 16 / 右速查+引用 8 ==================== -->
    <a-row :gutter="12">
      <a-col :span="16">
        <div class="tea-block chat-block">
          <div class="tea-block-title">
            对话助手
            <span class="tea-muted">流式输出，可随时停止生成</span>
          </div>
          <!-- 对话与 SSE 全部由 AgentChatPanel 内部完成；页面只消费 session / done 事件 -->
          <AgentChatPanel
            ref="chatRef"
            scene="POLICY_QA"
            height="520px"
            placeholder="问制度问题，例如：上海出差住宿能报多少"
            :suggestions="SUGGESTIONS"
            @session="onSession"
            @slots="onSlots"
            @done="onChatDone"
          />
        </div>
      </a-col>

      <a-col :span="8">
        <!-- ---------- 制度速查（规则卡）：点击直接向左侧提问 ---------- -->
        <div class="tea-block">
          <div class="tea-block-title">
            制度速查
            <span class="tea-muted">点击规则可直接提问</span>
          </div>

          <a-skeleton v-if="rulesLoading" :animation="true" />
          <div v-else-if="rulesError" class="empty-line">
            <span class="tea-muted">规则加载失败</span>
            <a-button type="text" size="mini" @click="loadRules">重试</a-button>
          </div>
          <div v-else-if="!rules.length" class="tea-muted empty-line">暂无已发布的制度规则</div>
          <ul v-else class="rule-list">
            <li
              v-for="rule in rules"
              :key="rule.clauseId"
              class="rule-item"
              role="button"
              tabindex="0"
              @click="askRule(rule)"
              @keydown.enter="askRule(rule)"
            >
              <div class="rule-head">
                <status-tag kind="expenseCategory" :value="rule.category" />
                <span class="rule-limit">
                  {{ money(rule.ruleDsl?.limit?.value) }}<span class="unit">{{ unitOf(rule.category) }}</span>
                </span>
                <a-tag :color="actionOf(rule.ruleDsl?.action).color" size="small">
                  {{ actionOf(rule.ruleDsl?.action).label }}
                </a-tag>
              </div>
              <div class="rule-text tea-muted">{{ rule.text }}</div>
            </li>
          </ul>
        </div>

        <!-- ---------- 引用条款：最近一次提问命中的制度条款 ---------- -->
        <div class="tea-block">
          <div class="tea-block-title">
            引用条款
            <span v-if="lastQuestion" class="tea-muted cite-question">「{{ lastQuestion }}」</span>
          </div>
          <a-spin :loading="citationsLoading" class="cite-spin">
            <div v-if="citations.length" class="cite-list">
              <div
                v-for="(cite, index) in citations"
                :key="`${cite.clauseId || cite.docId}-${index}`"
                class="cite-item"
              >
                <div class="cite-head">
                  <span class="cite-no">#{{ cite.clauseId || cite.docId }}</span>
                  <span class="tea-muted">{{ docTitleOf(cite.docId) }}</span>
                </div>
                <div class="tea-muted cite-meta">
                  版本 v{{ cite.versionNo || '-' }} · 第 {{ cite.page || '-' }} 页 第
                  {{ cite.paragraph || '-' }} 段
                </div>
                <div class="cite-text">{{ cite.text }}</div>
              </div>
            </div>
            <div v-else class="tea-muted cite-empty">提问后这里会显示命中的制度条款</div>
          </a-spin>
          <div v-if="degraded" class="tea-risk is-info cite-degraded">
            未命中制度条款，当前回答为规则兜底话术，建议联系财务确认。
          </div>
        </div>
      </a-col>
    </a-row>

    <!-- ==================== 制度自检：不依赖 LLM，直调规则引擎 ==================== -->
    <div class="tea-block check-block">
      <div class="tea-block-title">
        制度自检
        <span class="tea-muted">规则引擎确定性判定（POST /policies/check），与大模型回答相互独立</span>
      </div>

      <a-form
        ref="checkFormRef"
        :model="checkForm"
        :rules="checkRules"
        layout="inline"
        class="check-form"
        @submit.prevent
      >
        <a-form-item field="category" label="费用类别">
          <a-select v-model="checkForm.category" class="field-select">
            <a-option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-option>
          </a-select>
        </a-form-item>
        <a-form-item field="cityLevel" label="城市等级">
          <a-select v-model="checkForm.cityLevel" class="field-select">
            <a-option v-for="opt in CITY_OPTIONS" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-option>
          </a-select>
        </a-form-item>
        <a-form-item field="amount" label="金额（元）">
          <a-input-number
            v-model="checkForm.amount"
            class="field-amount"
            :min="0"
            :precision="2"
            placeholder="请输入金额"
          />
        </a-form-item>
        <a-form-item>
          <a-button type="primary" :loading="checking" :disabled="checking" @click="submitCheck">
            开始自检
          </a-button>
        </a-form-item>
      </a-form>

      <!-- 自检结果：判定 Tag + 金额汇总 + 超标明细 + 命中条款 -->
      <div v-if="checkResult" class="check-result">
        <div class="tea-flex-between check-result-head">
          <div class="tea-gap-8">
            <span class="tea-muted">判定结果</span>
            <status-tag kind="compliance" :value="checkResult.result" />
          </div>
          <span class="tea-muted">规则版本 v{{ checkResult.ruleVersion ?? '-' }}</span>
        </div>

        <dl class="tea-kv check-kv">
          <dt>申报总额</dt>
          <dd>{{ money(checkResult.totalAmount) }} 元</dd>
          <dt>可报金额</dt>
          <dd>{{ money(checkResult.allowedAmount) }} 元</dd>
        </dl>

        <div v-if="checkResult.violations?.length" class="violation-list">
          <div v-for="(v, i) in checkResult.violations" :key="i" class="tea-risk">
            <div>
              <div class="tea-risk-title">
                <a-tag :color="severityOf(v.severity).color" size="small">
                  {{ severityOf(v.severity).label }}
                </a-tag>
                {{ CATEGORY_LABELS[v.category] || v.category }} 超标
                {{ money(v.excess) }} 元
              </div>
              <div>
                {{ v.message }}（实际 {{ money(v.actual) }} / 限额 {{ money(v.limit) }} 元）
              </div>
            </div>
          </div>
        </div>
        <div v-else class="tea-risk is-success">
          <div>未发现超标项，符合当前差旅标准。</div>
        </div>

        <div v-if="checkResult.citations?.length" class="check-citations">
          <div class="tea-muted check-citations-title">命中条款：</div>
          <div
            v-for="(cite, index) in checkResult.citations"
            :key="cite.clauseId || index"
            class="check-cite tea-muted"
          >
            · {{ cite.text }}
          </div>
        </div>
      </div>
    </div>

    <!-- ==================== 职责分离说明 ==================== -->
    <div class="tea-muted footer-note">
      回答由大模型生成，规则判定由 Policy-as-Code 引擎完成，二者职责分离
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import AgentChatPanel from '@/components/AgentChatPanel.vue'
import StatusTag from '@/components/StatusTag.vue'
import { http } from '@/api/request'
import {
  checkPolicy,
  explainPolicy,
  listPolicyDocuments,
  listPolicyRules,
} from '@/api/modules/policy'
import { money } from '@/utils/format'

/**
 * 制度 RAG 问答页（/policy-qa）
 * 左侧：AgentChatPanel 流式对话（POLICY_QA）
 * 右侧：规则速查（点击即提问）+ 最近一次回答命中的制度条款
 * 底部：制度自检 —— 直接调用 Policy-as-Code 规则引擎，不依赖大模型
 */

/* ---------------- 枚举 / 字典（展示用） ---------------- */
const SUGGESTIONS = ['一线城市住宿标准是多少？', '机票超标怎么审批？', '餐补怎么算？']

const CATEGORY_LABELS = {
  AIRFARE: '机票',
  HOTEL: '住宿',
  MEAL: '餐费',
  TRANSPORT: '市内交通',
  OTHER: '其他',
}

const CATEGORY_OPTIONS = [
  { label: '住宿', value: 'HOTEL' },
  { label: '机票', value: 'AIRFARE' },
  { label: '餐费', value: 'MEAL' },
  { label: '市内交通', value: 'TRANSPORT' },
  { label: '其他', value: 'OTHER' },
]

const CITY_OPTIONS = [
  { label: '一线城市', value: 'TIER_1' },
  { label: '二线城市', value: 'TIER_2' },
  { label: '其他城市', value: 'OTHER' },
  { label: '国际', value: 'INTL' },
]

/** 限额单位：住宿按晚、机票按张、餐补按天、交通按次 */
const UNIT_LABELS = {
  HOTEL: '元/晚',
  AIRFARE: '元/张',
  MEAL: '元/天',
  TRANSPORT: '元/次',
  OTHER: '元/次',
}

/** 规则 DSL 的 action -> 展示文案/颜色 */
const ACTION_TAGS = {
  DENY_EXCESS: { label: '超标自理', color: 'orange' },
  NEED_APPROVAL: { label: '需特批', color: 'orange' },
  FORBID: { label: '制度禁止', color: 'red' },
}

/** violations.severity -> 展示文案/颜色 */
const SEVERITY_TAGS = {
  DENY: { label: '制度禁止', color: 'red' },
  NEED_APPROVAL: { label: '需特批', color: 'orange' },
  WARN: { label: '超标提醒', color: 'orange' },
}

/* ---------------- 对话 / 引用状态 ---------------- */
const chatRef = ref(null)
const sessionId = ref('')
/** 最近一次提问，用于引用卡展示 */
const lastQuestion = ref('')
/** 页面主动发起的提问（点击规则卡），优先于会话消息解析 */
const pendingQuestion = ref('')
const citations = ref([])
const citationsLoading = ref(false)
const degraded = ref(false)

/* ---------------- 规则 / 文档状态 ---------------- */
const rules = ref([])
const rulesLoading = ref(false)
const rulesError = ref(false)
const documents = ref([])

const docTitleMap = computed(() => {
  const map = {}
  documents.value.forEach((doc) => {
    map[doc.docId] = doc.title
  })
  return map
})

/* ---------------- 自检表单状态 ---------------- */
const checkFormRef = ref(null)
const checkForm = reactive({ category: 'HOTEL', cityLevel: 'TIER_1', amount: 800 })
const checkResult = ref(null)
const checking = ref(false)

const checkRules = {
  amount: [
    { required: true, message: '请输入申报金额' },
    {
      validator: (value, callback) => {
        const amount = Number(value)
        if (!Number.isFinite(amount) || amount <= 0) callback('金额必须大于 0')
        else callback()
      },
    },
  ],
}

/* ---------------------------------------------------------------------
 * 数据加载
 * ------------------------------------------------------------------- */

/** 制度速查：拉取带 DSL 的规则列表（GET /admin/policies/rules） */
async function loadRules() {
  if (rulesLoading.value) return
  rulesLoading.value = true
  rulesError.value = false
  try {
    const res = await listPolicyRules({}, { silent: true })
    rules.value = Array.isArray(res?.list) ? res.list : []
  } catch (e) {
    // 接口异常不影响对话主流程，卡片内提供重试
    rulesError.value = true
  } finally {
    rulesLoading.value = false
  }
}

/** 制度文档：仅用于把引用里的 docId 映射成文档名（GET /admin/policies/documents） */
async function loadDocuments() {
  try {
    const res = await listPolicyDocuments({ page: 1, size: 20 }, { silent: true })
    documents.value = Array.isArray(res?.list) ? res.list : []
  } catch (e) {
    // 文档名映射失败时引用仍展示条款原文，不阻塞演示
  }
}

onMounted(() => {
  loadRules()
  loadDocuments()
})

/* ---------------------------------------------------------------------
 * 对话事件
 * ------------------------------------------------------------------- */

/** AgentChatPanel 创建会话后回传 sessionId */
function onSession(payload) {
  if (!payload) return
  const sid = typeof payload === 'string' ? payload : payload.sessionId
  if (sid) sessionId.value = String(sid)
}

/**
 * 组件若在 slots 事件里带回 citations（扩展字段）则直接复用；
 * 当前组件契约没有 citations 事件，这里只做兼容，不依赖。
 */
function onSlots(payload) {
  if (Array.isArray(payload?.citations) && payload.citations.length) {
    citations.value = payload.citations
    degraded.value = !!payload.degraded
  }
}

/** 一轮回答结束：取本轮问题并刷新引用条款 */
async function onChatDone(payload) {
  // 防御：若组件后续在 done 事件里回传 citations/degraded，优先使用
  if (Array.isArray(payload?.citations) && payload.citations.length) {
    citations.value = payload.citations
    degraded.value = !!payload.degraded
    return
  }
  // AgentChatPanel 在 done 事件里回传本轮提问文本，直接使用最准确
  const asked = typeof payload?.text === 'string' ? payload.text : ''
  const question = await resolveLastQuestion(asked)
  // 同一个问题（页面已主动拉过引用）不重复请求
  if (!question || question === lastQuestion.value) return
  loadCitations(question)
}

/**
 * 解析本轮用户问题：
 * 0) done 事件回传的提问文本最准，优先使用；
 * 1) 页面主动发送时记录在 pendingQuestion；
 * 2) 兜底用 sessionId 拉最近消息（GET /agent/sessions/{sid}/messages）。
 */
async function resolveLastQuestion(preferred) {
  if (preferred) return preferred
  if (pendingQuestion.value) {
    const question = pendingQuestion.value
    pendingQuestion.value = ''
    return question
  }
  if (!sessionId.value) return lastQuestion.value
  try {
    const res = await http.get(
      `/agent/sessions/${sessionId.value}/messages`,
      { page: 1, size: 20 },
      { silent: true },
    )
    const list = Array.isArray(res?.list) ? res.list : []
    for (let i = list.length - 1; i >= 0; i--) {
      const msg = list[i]
      if (msg?.role === 'USER' && msg?.content) return String(msg.content)
    }
  } catch (e) {
    // 消息接口不可用时退回本地记录，不打断对话
  }
  return lastQuestion.value
}

/** 调用 /policies/explain 拉取最近一次回答的制度引用 */
async function loadCitations(question) {
  const text = String(question || '').trim()
  if (!text) return
  lastQuestion.value = text
  citationsLoading.value = true
  try {
    const res = await explainPolicy({ question: text }, { silent: true })
    citations.value = Array.isArray(res?.citations) ? res.citations : []
    degraded.value = !!res?.degraded
  } catch (e) {
    // 引用是辅助信息，失败不影响对话本身
  } finally {
    citationsLoading.value = false
  }
}

/** 点击规则卡：自动向左侧发送「{类别}的报销标准是什么？」 */
function askRule(rule) {
  const category = rule?.ruleDsl?.category || rule?.category || ''
  const label = CATEGORY_LABELS[category] || '费用'
  const question = `${label}的报销标准是什么？`

  pendingQuestion.value = question
  // 规则兜底回答同样带引用：先刷新引用卡，不必等 SSE 打完
  loadCitations(question)

  const sending = chatRef.value?.send?.(question)
  // send 可能返回 Promise，避免未捕获的 rejection
  if (sending && typeof sending.catch === 'function') sending.catch(() => {})
}

/* ---------------------------------------------------------------------
 * 制度自检
 * ------------------------------------------------------------------- */

/** 提交自检：先做表单校验，再调规则引擎，loading 期间禁止重复提交 */
async function submitCheck() {
  if (checking.value) return
  const errors = await checkFormRef.value?.validate()
  if (errors) return

  checking.value = true
  try {
    const res = await checkPolicy({
      tripType: 'DOMESTIC',
      cityLevel: checkForm.cityLevel,
      items: [
        {
          category: checkForm.category,
          amount: Number(checkForm.amount).toFixed(2),
          currency: 'CNY',
        },
      ],
    })
    checkResult.value = res
  } catch (e) {
    // 错误提示已由 request 层统一处理
  } finally {
    checking.value = false
  }
}

/* ---------------------------------------------------------------------
 * 展示辅助
 * ------------------------------------------------------------------- */

function unitOf(category) {
  return UNIT_LABELS[category] || '元/次'
}

function actionOf(action) {
  return ACTION_TAGS[action] || { label: action || '未配置', color: 'gray' }
}

function severityOf(severity) {
  return SEVERITY_TAGS[severity] || { label: severity || '超标', color: 'orange' }
}

function docTitleOf(docId) {
  return docTitleMap.value[docId] || `文档 #${docId}`
}
</script>

<style scoped lang="less">
.chat-block {
  padding-bottom: 12px;
}

.rule-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.rule-item {
  padding: 8px 10px;
  border: 1px solid var(--tea-split);
  border-radius: var(--tea-radius);
  cursor: pointer;
  transition: border-color 0.15s, background 0.15s;

  & + & {
    margin-top: 8px;
  }

  &:hover,
  &:focus-visible {
    border-color: var(--tea-primary);
    background: var(--tea-primary-light);
    outline: none;
  }
}

.rule-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.rule-limit {
  font-size: 13px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.rule-limit .unit {
  margin-left: 2px;
  font-weight: 400;
  color: var(--tea-text-3);
}

.rule-text {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.empty-line {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
}

.cite-question {
  font-weight: 400;
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cite-spin {
  display: block;
  width: 100%;
}

.cite-item {
  padding: 10px;
  border-left: 3px solid var(--tea-primary);
  background: #f7f8fa;
  border-radius: var(--tea-radius);

  & + & {
    margin-top: 8px;
  }
}

.cite-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}

.cite-no {
  font-weight: 600;
  color: var(--tea-primary);
}

.cite-meta {
  margin-top: 2px;
  font-size: 12px;
}

.cite-text {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--tea-text-2);
}

.cite-empty {
  padding: 24px 0;
  text-align: center;
}

.cite-degraded {
  margin-top: 10px;
}

.check-block {
  margin-top: 12px;
}

.check-form {
  flex-wrap: wrap;
  row-gap: 12px;

  :deep(.arco-form-item) {
    margin-bottom: 0;
  }
}

.field-select {
  width: 132px;
}

.field-amount {
  width: 160px;
}

.check-result {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed var(--tea-border);
}

.check-result-head {
  margin-bottom: 12px;
}

.check-kv {
  grid-template-columns: 72px 1fr;
  max-width: 520px;
}

.violation-list {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.check-citations {
  margin-top: 12px;
}

.check-citations-title {
  margin-bottom: 4px;
}

.check-cite {
  font-size: 12px;
  line-height: 1.7;
}

.footer-note {
  margin-top: 12px;
  text-align: center;
}
</style>