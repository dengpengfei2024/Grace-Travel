import { computed, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import * as draftApi from '@/api/modules/draft'

/**
 * 草稿编辑逻辑（双模同源的核心状态机）
 * 表单侧与对话侧操作的都是同一份 draft.slots，因此天然同源：
 *   - 表单改字段 -> setSlot() -> PATCH /drafts/{id}/slots（source=FORM，confidence=1.0，AI 不再覆盖）
 *   - 对话抽取   -> extract() -> POST /drafts/{id}/extract（source=CHAT，带 confidence）
 * 两个入口最终都收敛到同一个 draftId + version（CAS 乐观锁）
 */
export function useDraft(options = {}) {
  const scene = ref(options.scene || 'TRIP_APPLY')
  const mode = ref(options.mode || 'FORM')

  const draft = ref(null)
  const schema = ref(null)
  const loading = ref(false)
  const saving = ref(false)
  const extracting = ref(false)
  const committing = ref(false)
  const errorMsg = ref('')

  /* ---------------- 派生状态 ---------------- */
  const draftId = computed(() => draft.value?.draftId || options.draftId || null)
  const version = computed(() => draft.value?.version ?? 0)
  const slots = computed(() => draft.value?.slots || {})
  const filledKeys = computed(() => draft.value?.filledKeys || [])
  const missingKeys = computed(() => draft.value?.missingKeys || [])
  const lowConfidenceKeys = computed(() => draft.value?.lowConfidenceKeys || [])
  const canSubmit = computed(() => !!draft.value && draft.value.status === 'ACTIVE' && missingKeys.value.length === 0)

  /** key -> field 定义，供渲染用 */
  const fieldMap = computed(() => {
    const map = {}
    ;(schema.value?.steps || []).forEach((step) => {
      ;(step.fields || []).forEach((f) => {
        map[f.key] = { ...f, stepTitle: step.title }
      })
    })
    return map
  })

  /** 表单展示值：带来源/置信度 */
  function slotOf(key) {
    return slots.value[key] || null
  }

  /** 纯值 */
  function valueOf(key, fallback = null) {
    const s = slotOf(key)
    return s && s.value !== undefined ? s.value : fallback
  }

  /** 某字段是否低置信度（需要用户确认） */
  function isLowConfidence(key) {
    return lowConfidenceKeys.value.includes(key)
  }

  /* ---------------- 加载 / 创建 ---------------- */
  async function loadSchema() {
    schema.value = await draftApi.getFormSchema(scene.value)
    return schema.value
  }

  async function load() {
    if (!draftId.value) return null
    loading.value = true
    try {
      draft.value = await draftApi.getDraft(draftId.value)
      errorMsg.value = ''
      return draft.value
    } catch (e) {
      errorMsg.value = e.message || '草稿加载失败'
      throw e
    } finally {
      loading.value = false
    }
  }

  /** 创建草稿：可带模板 / 关联行程 */
  async function create(extra = {}) {
    loading.value = true
    try {
      const res = await draftApi.createDraft({
        scene: scene.value,
        mode: mode.value,
        ...extra,
      })
      // 创建接口返回的是 prefilled，需要再 GET 一次拿到完整槽位视图
      draft.value = await draftApi.getDraft(res.draftId)
      return draft.value
    } finally {
      loading.value = false
    }
  }

  /** 初始化：有 draftId 就加载，否则新建 */
  async function init() {
    await loadSchema()
    if (options.draftId) return load()
    return create()
  }

  /* ---------------- 槽位写入（表单侧） ---------------- */
  const pending = new Map()
  let flushTimer = null

  /** 乐观更新 + 450ms 合并提交，避免每敲一个字符就发一次请求 */
  function setSlot(key, value) {
    if (!draft.value) return
    draft.value.slots[key] = {
      value,
      source: 'FORM',
      confidence: 1.0,
      updatedAt: new Date().toISOString(),
    }
    // 本地同步派生字段，保证 UI 立即响应
    const filled = Object.keys(draft.value.slots).filter((k) => {
      const v = draft.value.slots[k]?.value
      return v !== null && v !== undefined && v !== ''
    })
    const required = schema.value?.requiredKeys || []
    draft.value.filledKeys = filled
    draft.value.missingKeys = required.filter((k) => !filled.includes(k))
    draft.value.lowConfidenceKeys = filled.filter(
      (k) => Number(draft.value.slots[k]?.confidence ?? 1) < 0.75,
    )

    pending.set(key, value)
    clearTimeout(flushTimer)
    flushTimer = setTimeout(flush, 450)
  }

  async function flush() {
    if (!draft.value || pending.size === 0) return
    const pairs = Array.from(pending.entries()).map(([key, value]) => ({ key, value }))
    pending.clear()
    const targetVersion = draft.value.version
    saving.value = true
    try {
      await draftApi.patchSlots(draft.value.draftId, {
        expectedVersion: targetVersion,
        slots: pairs,
      })
      // PATCH 不回槽位明细，必须重新 GET
      await load()
    } catch (e) {
      // 版本冲突（30023）等：重新拉取，让用户基于最新版本继续
      await load().catch(() => {})
    } finally {
      saving.value = false
    }
  }

  async function removeSlot(key) {
    if (!draft.value) return
    saving.value = true
    try {
      await draftApi.patchSlots(draft.value.draftId, {
        expectedVersion: draft.value.version,
        slots: [],
        removeKeys: [key],
      })
      await load()
    } finally {
      saving.value = false
    }
  }

  /* ---------------- 对话抽取（对话侧） ---------------- */
  async function extract(text, mergeStrategy = 'FILL_ONLY') {
    if (!draft.value) throw new Error('草稿未就绪')
    extracting.value = true
    try {
      const res = await draftApi.extractSlots(draft.value.draftId, { text, mergeStrategy })
      await load()
      return res
    } finally {
      extracting.value = false
    }
  }

  /* ---------------- 提交 ---------------- */
  async function commit({ target = 'TRIP', confirmLowConfidence = false } = {}) {
    if (!draft.value) throw new Error('草稿未就绪')
    committing.value = true
    try {
      // 先把未落库的表单修改刷掉，避免提交的是旧版本
      clearTimeout(flushTimer)
      await flush()
      const res = await draftApi.commitDraft(draft.value.draftId, {
        expectedVersion: draft.value.version,
        target,
        confirmLowConfidence,
      })
      Message.success('提交成功')
      await load().catch(() => {})
      return res
    } finally {
      committing.value = false
    }
  }

  async function discard() {
    if (!draft.value) return
    await draftApi.discardDraft(draft.value.draftId)
    Message.success('草稿已丢弃')
  }

  return {
    // 状态
    draft,
    schema,
    loading,
    saving,
    extracting,
    committing,
    errorMsg,
    // 派生
    draftId,
    version,
    slots,
    filledKeys,
    missingKeys,
    lowConfidenceKeys,
    canSubmit,
    fieldMap,
    // 方法
    slotOf,
    valueOf,
    isLowConfidence,
    loadSchema,
    load,
    create,
    init,
    setSlot,
    removeSlot,
    flush,
    extract,
    commit,
    discard,
  }
}

export default useDraft