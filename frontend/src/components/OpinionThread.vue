<template>
  <div class="opinion-thread">
    <!-- ---------- 头部：标题 + 未读/总数 + 可见性说明 ---------- -->
    <div class="thread-head">
      <div class="thread-title">
        <span class="title-text">审批意见</span>
        <span class="thread-count">{{ total }} 条 · {{ unread }} 条未读</span>
        <a-tooltip position="top">
          <template #content>
            <div class="visibility-tip">
              <div class="tip-title">意见可见性规则</div>
              <div>· 公开：全部成员可见</div>
              <div>· 仅审批人：审批人 / 财务 / 管理员可见</div>
              <div>· 仅财务：财务 / 管理员可见</div>
              <div>· 私密：仅作者本人（与管理员）可见</div>
              <div>· 回复只能继承或收窄可见性，最多 2 层，更深回复自动折叠</div>
              <div v-if="currentRoleLabel" class="tip-role">当前身份：{{ currentRoleLabel }}</div>
            </div>
          </template>
          <icon-question-circle class="thread-tip" />
        </a-tooltip>
      </div>
      <a-button type="text" size="mini" :loading="loading" @click="reload">
        <template #icon><icon-refresh /></template>
        刷新
      </a-button>
    </div>

    <!-- ---------- 意见列表 ---------- -->
    <a-spin :loading="loading" class="thread-body">
      <a-empty v-if="!loading && groups.length === 0" class="thread-empty" description="暂无审批意见，欢迎补充处理依据" />
      <div v-else class="thread-list">
        <div v-for="group in groups" :key="group.root.opinionId" class="thread-group">
          <!-- 主意见 -->
          <div class="opinion-item">
            <a-avatar :size="32" class="opinion-avatar">{{ initials(group.root.authorName) }}</a-avatar>
            <div class="opinion-main">
              <div class="opinion-meta">
                <span class="author">{{ group.root.authorName }}</span>
                <StatusTag kind="role" :value="group.root.authorRole" />
                <StatusTag kind="visibility" :value="group.root.visibility" />
                <a-tag v-if="isUnread(group.root)" color="red" size="small">未读</a-tag>
                <span class="time">{{ timeAgo(group.root.createdAt) }}</span>
              </div>
              <div class="opinion-content">
                <span v-if="group.root.parentDeleted" class="tea-muted">原评论已删除：</span>
                {{ group.root.content || '（无正文）' }}
              </div>
              <div class="opinion-ops">
                <a-button
                  v-if="canReply(group.root)"
                  type="text"
                  size="mini"
                  class="op-btn"
                  @click="toggleReply(group.root)"
                >
                  {{ isReplying(group.root) ? '取消回复' : '回复' }}
                </a-button>
              </div>

              <!-- 主意见回复框 -->
              <div v-if="isReplying(group.root)" class="reply-editor">
                <div class="editor-tips tea-muted">
                  回复 {{ group.root.authorName }}（可见性不能宽于「{{ visibilityLabel(group.root.visibility) }}」）
                </div>
                <a-textarea
                  ref="replyTextareaRef"
                  v-model="replyContent"
                  :max-length="500"
                  show-word-limit
                  :auto-size="{ minRows: 2, maxRows: 5 }"
                  placeholder="回复该条意见…"
                />
                <div class="editor-bar">
                  <a-radio-group v-model="replyVisibility" size="small">
                    <a-radio v-for="opt in replyVisibilityOptions(group.root)" :key="opt.value" :value="opt.value">
                      {{ opt.label }}
                    </a-radio>
                  </a-radio-group>
                  <div class="editor-actions">
                    <a-dropdown trigger="click" @select="(value) => insertMention('reply', value)">
                      <a-button size="mini" type="text">@ 提及</a-button>
                      <template #content>
                        <a-doption v-for="emp in employees" :key="emp.employeeId" :value="emp.employeeId">
                          {{ emp.name }}（{{ emp.deptName }}）
                        </a-doption>
                      </template>
                    </a-dropdown>
                    <a-button type="outline" size="mini" :loading="replySubmitting" @click="submitReply(group.root)">
                      回复
                    </a-button>
                  </div>
                </div>
              </div>

              <!-- 二级回复 -->
              <div v-if="group.replies.length > 0" class="reply-list">
                <div v-for="reply in group.replies" :key="reply.opinionId" class="reply-item">
                  <a-avatar :size="26" class="opinion-avatar">{{ initials(reply.authorName) }}</a-avatar>
                  <div class="reply-main">
                    <div class="opinion-meta">
                      <span class="author">{{ reply.authorName }}</span>
                      <a-tag size="small" color="gray">回复 {{ authorOf(reply.parentId) }}</a-tag>
                      <StatusTag kind="visibility" :value="reply.visibility" />
                      <span class="time">{{ timeAgo(reply.createdAt) }}</span>
                    </div>
                    <div class="opinion-content">
                      <span v-if="reply.parentDeleted" class="tea-muted">原评论已删除：</span>
                      {{ reply.content || '（无正文）' }}
                    </div>
                    <div class="opinion-ops">
                      <a-button
                        v-if="canReply(reply)"
                        type="text"
                        size="mini"
                        class="op-btn"
                        @click="toggleReply(reply)"
                      >
                        {{ isReplying(reply) ? '取消回复' : '回复' }}
                      </a-button>
                    </div>

                    <!-- 二级意见的回复框（回复后 depth=2，后端会标记 folded） -->
                    <div v-if="isReplying(reply)" class="reply-editor">
                      <div class="editor-tips tea-muted">
                        回复 {{ reply.authorName }}（最多 2 层，更深的回复会自动折叠）
                      </div>
                      <a-textarea
                        ref="replyTextareaRef"
                        v-model="replyContent"
                        :max-length="500"
                        show-word-limit
                        :auto-size="{ minRows: 2, maxRows: 5 }"
                        placeholder="回复该条意见…"
                      />
                      <div class="editor-bar">
                        <a-radio-group v-model="replyVisibility" size="small">
                          <a-radio v-for="opt in replyVisibilityOptions(reply)" :key="opt.value" :value="opt.value">
                            {{ opt.label }}
                          </a-radio>
                        </a-radio-group>
                        <div class="editor-actions">
                          <a-dropdown trigger="click" @select="(value) => insertMention('reply', value)">
                            <a-button size="mini" type="text">@ 提及</a-button>
                            <template #content>
                              <a-doption v-for="emp in employees" :key="emp.employeeId" :value="emp.employeeId">
                                {{ emp.name }}（{{ emp.deptName }}）
                              </a-doption>
                            </template>
                          </a-dropdown>
                          <a-button type="outline" size="mini" :loading="replySubmitting" @click="submitReply(reply)">
                            回复
                          </a-button>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              </div>

              <!-- depth>=2 的回复默认折叠 -->
              <div v-if="group.folded.length > 0" class="folded-block">
                <a-button
                  type="text"
                  size="mini"
                  class="fold-toggle"
                  @click="toggleFolded(group.root.opinionId)"
                >
                  {{ isFolded(group.root.opinionId) ? '收起回复' : `展开 ${group.folded.length} 条回复` }}
                </a-button>
                <template v-if="isFolded(group.root.opinionId)">
                  <div v-for="folded in group.folded" :key="folded.opinionId" class="reply-item is-folded">
                    <a-avatar :size="26" class="opinion-avatar">{{ initials(folded.authorName) }}</a-avatar>
                    <div class="reply-main">
                      <div class="opinion-meta">
                        <span class="author">{{ folded.authorName }}</span>
                        <a-tag size="small" color="gray">回复 {{ authorOf(folded.foldedParentId || folded.parentId) }}</a-tag>
                        <StatusTag kind="visibility" :value="folded.visibility" />
                        <span class="time">{{ timeAgo(folded.createdAt) }}</span>
                      </div>
                      <div class="opinion-content">{{ folded.content || '（无正文）' }}</div>
                    </div>
                  </div>
                </template>
              </div>
            </div>
          </div>
        </div>
      </div>
    </a-spin>

    <!-- ---------- 新建意见 ---------- -->
    <div class="thread-editor">
      <div class="editor-head">
        <span class="editor-title">发表意见</span>
        <span class="tea-muted">支持 @ 提及同事，模板快捷语可一键填入</span>
      </div>
      <a-textarea
        ref="newTextareaRef"
        v-model="newContent"
        :max-length="500"
        show-word-limit
        :auto-size="{ minRows: 3, maxRows: 7 }"
        placeholder="填写审批意见 / 处理依据，例如：客户现场支持，费用与差标核对无误，同意。"
      />
      <div class="template-line">
        <span class="tea-muted">快捷模板：</span>
        <a-tag
          v-for="template in templates"
          :key="template.templateId"
          class="template-tag"
          color="arcoblue"
          @click="applyTemplate(template)"
        >
          {{ template.title }}
        </a-tag>
        <span v-if="templates.length === 0" class="tea-muted">暂无可用模板</span>
      </div>
      <div class="editor-bar">
        <a-radio-group v-model="newVisibility" size="small">
          <a-radio v-for="opt in VISIBILITY_OPTIONS" :key="opt.value" :value="opt.value">
            {{ opt.label }}
          </a-radio>
        </a-radio-group>
        <div class="editor-actions">
          <a-dropdown trigger="click" @select="(value) => insertMention('new', value)">
            <a-button size="small" type="text">@ 提及</a-button>
            <template #content>
              <a-doption v-for="emp in employees" :key="emp.employeeId" :value="emp.employeeId">
                {{ emp.name }}（{{ emp.deptName }}）
              </a-doption>
            </template>
          </a-dropdown>
          <a-button type="primary" size="small" :loading="submitting" @click="submitNew">提交意见</a-button>
        </div>
      </div>
      <div v-if="newMentions.length > 0" class="mention-line tea-muted">
        已提及：{{ mentionNames(newMentions).join('、') }}
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { timeAgo, initials } from '@/utils/format'
import { tagOf } from '@/utils/status'
import { useAuthStore } from '@/stores/auth'
import {
  createOpinion,
  listOpinions,
  getUnreadCount,
  listOpinionTemplates,
} from '@/api/modules/opinion'
import { listEmployees } from '@/api/modules/approval'

/* =====================================================================
 * 审批意见回复链组件（可复用）
 * - 自身负责拉取 / 提交 / 局部刷新，不依赖父组件数据
 * - 意见层级：depth 0 主意见 → depth 1 一级回复 → depth>=2 折叠
 * - 可见性由后端过滤，同时约束"回复不能宽于父意见"
 * ===================================================================== */

const props = defineProps({
  /** 业务类型：TRIP / EXPENSE（与后端 bizType 一致） */
  bizType: { type: String, default: 'TRIP' },
  /** 业务单据 ID（差旅 ID / 报销单 ID） */
  bizId: { type: [Number, String], required: true },
  /** 当前用户角色（可选，不传则取登录态） */
  currentUserRole: { type: String, default: '' },
})

const auth = useAuthStore()

/* 可见性选项：与 utils/status.js 的 visibility 枚举对应 */
const VISIBILITY_OPTIONS = [
  { value: 'PUBLIC', label: '公开' },
  { value: 'APPROVER_ONLY', label: '仅审批人' },
  { value: 'FINANCE_ONLY', label: '仅财务' },
]
const VISIBILITY_ORDER = ['PUBLIC', 'APPROVER_ONLY', 'FINANCE_ONLY', 'PRIVATE']

const loading = ref(false)
const submitting = ref(false)
const replySubmitting = ref(false)
/** 扁平的可见意见列表（后端返回数组，前端按 parentId 组树） */
const items = ref([])
const unread = ref(0)
const total = ref(0)
const employees = ref([])
const templates = ref([])

/* 新建意见表单 */
const newContent = ref('')
const newVisibility = ref('PUBLIC')
const newMentions = ref([])
const newTextareaRef = ref(null)

/* 回复表单：replyTarget 为正在回复的意见对象 */
const replyTarget = ref(null)
const replyContent = ref('')
const replyVisibility = ref('PUBLIC')
const replyMentions = ref([])
const replyTextareaRef = ref(null)

/** 展开状态：rootId -> true 表示展开该主意见下被折叠的深度回复 */
const expanded = ref({})

const role = computed(() => props.currentUserRole || auth.role || '')
const currentRoleLabel = computed(() => (role.value ? tagOf('role', role.value).label : ''))

/** 是否本人发的意见（作者对自己恒已读） */
function isMine(opinion) {
  return auth.userId != null && opinion.authorId === auth.userId
}

function isUnread(opinion) {
  return !opinion.readByMe && !isMine(opinion)
}

/** 主意见 = 没有父意见或父意见已删除 */
function isRoot(opinion) {
  return !opinion.parentId || opinion.parentDeleted
}

/** 组树：主意见 + 一级回复 + depth>=2 折叠回复 */
const groups = computed(() => {
  const buckets = new Map()
  items.value.filter(isRoot).forEach((root) => {
    buckets.set(root.opinionId, { root, replies: [], folded: [] })
  })
  items.value.filter((o) => !isRoot(o)).forEach((child) => {
    const rootId = child.rootId || child.parentId
    const bucket = buckets.get(rootId) || buckets.get(child.parentId)
    if (!bucket) return
    if ((child.depth || 0) >= 2) bucket.folded.push(child)
    else bucket.replies.push(child)
  })
  return [...buckets.values()]
})

/** 作者名（回复里显示"回复 张三"） */
function authorOf(opinionId) {
  if (!opinionId) return ''
  const target = items.value.find((o) => o.opinionId === opinionId)
  return target ? target.authorName : '已删除意见'
}

function visibilityLabel(value) {
  return tagOf('visibility', value).label
}

/** 只有 depth < 2 的意见可以继续回复（后端 depth 上限 2，更深会折叠） */
function canReply(opinion) {
  const deletable = !opinion.deletedAt
  return deletable && (opinion.depth || 0) < 2
}

function isReplying(opinion) {
  return Boolean(replyTarget.value && replyTarget.value.opinionId === opinion.opinionId)
}

function isFolded(rootId) {
  return Boolean(expanded.value[rootId])
}

/** 回复可用可见性：只能继承或收窄父意见的可见性 */
function replyVisibilityOptions(parent) {
  const parentIndex = VISIBILITY_ORDER.indexOf(parent.visibility || 'PUBLIC')
  return VISIBILITY_OPTIONS.filter((opt) => VISIBILITY_ORDER.indexOf(opt.value) >= parentIndex)
}

function toggleFolded(rootId) {
  expanded.value = { ...expanded.value, [rootId]: !expanded.value[rootId] }
}

/** 打开 / 关闭回复框，可见性默认继承父意见 */
function toggleReply(opinion) {
  if (isReplying(opinion)) {
    replyTarget.value = null
    return
  }
  replyTarget.value = opinion
  replyContent.value = ''
  replyMentions.value = []
  replyVisibility.value = opinion.visibility || 'PUBLIC'
}

/** 取 a-textarea 内部真实 textarea DOM（ref 在 v-for 中可能是数组，统一兜底） */
function resolveTextarea(refValue) {
  const component = Array.isArray(refValue) ? refValue.find(Boolean) : refValue
  return component && component.$el ? component.$el.querySelector('textarea') : null
}

/** @提及：在光标位置插入 @姓名，并把 employeeId 记入 mentions */
function insertMention(kind, employeeId) {
  const employee = employees.value.find((e) => e.employeeId === employeeId)
  if (!employee) return
  const isNew = kind === 'new'
  const contentRef = isNew ? newContent : replyContent
  const mentionsRef = isNew ? newMentions : replyMentions
  const textarea = resolveTextarea(isNew ? newTextareaRef.value : replyTextareaRef.value)
  const token = `@${employee.name} `
  const start = textarea && typeof textarea.selectionStart === 'number' ? textarea.selectionStart : contentRef.value.length
  const end = textarea && typeof textarea.selectionEnd === 'number' ? textarea.selectionEnd : contentRef.value.length
  contentRef.value = contentRef.value.slice(0, start) + token + contentRef.value.slice(end)
  if (!mentionsRef.value.includes(employee.employeeId)) {
    mentionsRef.value = [...mentionsRef.value, employee.employeeId]
  }
  nextTick(() => {
    if (textarea) {
      textarea.focus()
      textarea.selectionStart = start + token.length
      textarea.selectionEnd = start + token.length
    }
  })
}

function mentionNames(ids) {
  return ids
    .map((id) => (employees.value.find((e) => e.employeeId === id) || {}).name)
    .filter(Boolean)
}

/** 模板快捷语：填入新建意见输入框，并同步默认可见性 */
function applyTemplate(template) {
  newContent.value = template.content || ''
  if (template.defaultVisibility && VISIBILITY_OPTIONS.some((o) => o.value === template.defaultVisibility)) {
    newVisibility.value = template.defaultVisibility
  }
  Message.info(`已填入模板：${template.title}`)
}

/** 拉取意见列表 + 未读数（并行，列表接口返回数组不是分页对象） */
async function reload() {
  if (props.bizId === undefined || props.bizId === null || props.bizId === '') return
  loading.value = true
  try {
    const params = { bizType: props.bizType, bizId: props.bizId, page: 1, size: 100 }
    const [list, unreadRes] = await Promise.all([
      listOpinions(params),
      getUnreadCount({ bizType: props.bizType, bizId: props.bizId }),
    ])
    items.value = Array.isArray(list) ? list : []
    total.value = items.value.length
    unread.value = unreadRes && typeof unreadRes.unread === 'number' ? unreadRes.unread : 0
    // 已删除的回复从折叠状态里剔除，避免残留
    replyTarget.value = items.value.find((o) => o.opinionId === (replyTarget.value || {}).opinionId) || null
  } catch (e) {
    // 业务错误已由 request.js 统一 toast，这里保持列表原状
  } finally {
    loading.value = false
  }
}

/** 加载员工（@提及）与意见模板（快捷语），失败不阻断组件主流程 */
async function loadAuxiliary() {
  try {
    const employeePage = await listEmployees({ page: 1, size: 50 })
    employees.value = (employeePage && employeePage.list) || []
  } catch (e) {
    employees.value = []
  }
  try {
    const templateList = await listOpinionTemplates({ scene: props.bizType === 'EXPENSE' ? 'EXPENSE' : 'TRIP' })
    templates.value = Array.isArray(templateList) ? templateList : []
  } catch (e) {
    templates.value = []
  }
}

async function submitNew() {
  if (!newContent.value.trim()) {
    Message.warning('请先填写意见内容')
    return
  }
  submitting.value = true
  try {
    await createOpinion({
      bizType: props.bizType,
      bizId: props.bizId,
      action: 'COMMENT',
      content: newContent.value.trim(),
      visibility: newVisibility.value,
      mentionUserIds: newMentions.value,
    })
    Message.success('意见已提交')
    newContent.value = ''
    newMentions.value = []
    newVisibility.value = 'PUBLIC'
    await reload()
  } catch (e) {
    // 已统一提示，保留用户输入便于修改后重试
  } finally {
    submitting.value = false
  }
}

async function submitReply(target) {
  if (!replyContent.value.trim()) {
    Message.warning('请先填写回复内容')
    return
  }
  replySubmitting.value = true
  try {
    await createOpinion({
      bizType: props.bizType,
      bizId: props.bizId,
      parentId: target.opinionId,
      action: 'COMMENT',
      content: replyContent.value.trim(),
      visibility: replyVisibility.value,
      mentionUserIds: replyMentions.value,
    })
    Message.success('回复成功')
    replyContent.value = ''
    replyMentions.value = []
    replyTarget.value = null
    await reload()
  } catch (e) {
    // 已统一提示
  } finally {
    replySubmitting.value = false
  }
}

// bizId 变化（如抽屉切换到另一张单）时重新拉取
watch(
  () => [props.bizType, props.bizId],
  () => {
    expanded.value = {}
    replyTarget.value = null
    newContent.value = ''
    reload()
  },
)

onMounted(() => {
  reload()
  loadAuxiliary()
})

/** 暴露给父组件：审批动作成功后刷新意见链 */
defineExpose({ reload })
</script>

<style scoped lang="less">
.opinion-thread {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.thread-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--tea-border);
}

.thread-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
}

.title-text::before {
  content: '';
  display: inline-block;
  width: 3px;
  height: 14px;
  margin-right: 8px;
  background: var(--tea-primary);
  border-radius: 2px;
  vertical-align: -2px;
}

.thread-count {
  font-size: 12px;
  font-weight: 400;
  color: var(--tea-text-3);
}

.thread-tip {
  color: var(--tea-text-3);
  font-size: 14px;
  cursor: help;
}

.visibility-tip {
  font-size: 12px;
  line-height: 1.8;
}

.visibility-tip .tip-title {
  font-weight: 600;
  margin-bottom: 2px;
}

.visibility-tip .tip-role {
  margin-top: 4px;
  color: #c9cdd4;
}

.thread-body {
  min-height: 80px;
}

.thread-empty {
  padding: 24px 0;
}

.thread-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.opinion-item {
  display: flex;
  gap: 10px;
}

.opinion-avatar {
  flex: 0 0 auto;
  background: var(--tea-primary-light);
  color: var(--tea-primary);
  font-size: 13px;
}

.opinion-main {
  flex: 1;
  min-width: 0;
}

.opinion-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.opinion-meta .author {
  font-size: 13px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.opinion-meta .time {
  font-size: 12px;
  color: var(--tea-text-3);
}

.opinion-content {
  font-size: 13px;
  line-height: 1.7;
  color: var(--tea-text-2);
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--tea-split);
  border-radius: var(--tea-radius);
  padding: 8px 10px;
}

.opinion-ops {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-top: 2px;
}

.op-btn {
  padding: 0 6px;
  font-size: 12px;
  color: var(--tea-text-3);
}

.reply-list {
  margin-top: 10px;
  padding-left: 12px;
  border-left: 2px solid var(--tea-split);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.reply-item {
  display: flex;
  gap: 8px;
}

.reply-item.is-folded {
  margin-top: 8px;
  padding-left: 12px;
  border-left: 2px solid var(--tea-split);
}

.reply-main {
  flex: 1;
  min-width: 0;
}

.folded-block {
  margin-top: 6px;
  background: #fafbfc;
  border: 1px dashed var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 4px 10px 8px;
}

.fold-toggle {
  font-size: 12px;
  color: var(--tea-primary);
  padding: 0;
}

.reply-editor {
  margin-top: 8px;
  padding: 10px;
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
}

.editor-tips {
  margin-bottom: 6px;
  font-size: 12px;
}

.editor-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 8px;
  flex-wrap: wrap;
}

.editor-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.thread-editor {
  border-top: 1px solid var(--tea-border);
  padding-top: 12px;
}

.editor-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 8px;
}

.editor-title {
  font-size: 13px;
  font-weight: 600;
}

.template-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12px;
}

.template-tag {
  cursor: pointer;
}

.mention-line {
  margin-top: 6px;
  font-size: 12px;
}
</style>