<template>
  <div class="tea-page">
    <!-- ==================== 页头 ==================== -->
    <div class="tea-page-title">
      <div>
        <h2>行程模板</h2>
        <span class="sub">常用出差行程一键复用，应用后直接生成差旅草稿</span>
      </div>
      <div class="tea-gap-8">
        <a-radio-group v-model="viewMode" type="button" size="small">
          <a-radio value="card">卡片视图</a-radio>
          <a-radio value="table">表格视图</a-radio>
        </a-radio-group>
        <a-button @click="openFromTrip">
          <template #icon><icon-save /></template>
          从差旅保存为模板
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建模板
        </a-button>
      </div>
    </div>

    <!-- ==================== 工具栏 ==================== -->
    <div class="tea-toolbar">
      <div class="tea-gap-8">
        <a-select v-model="scope" size="small" style="width: 132px" @change="loadTemplates">
          <a-option value="ALL">全部模板</a-option>
          <a-option value="MINE">我的模板</a-option>
          <a-option value="PUBLIC">公开模板</a-option>
        </a-select>
        <span class="tea-muted">共 {{ total }} 个模板，按使用次数倒序</span>
      </div>
      <a-button size="small" :loading="loading" @click="loadTemplates">
        <template #icon><icon-refresh /></template>
        刷新
      </a-button>
    </div>

    <!-- ==================== 列表加载失败提示 ==================== -->
    <a-alert v-if="loadError" type="error" show-icon class="list-error">
      <template #title>模板列表加载失败</template>
      {{ loadError }}
      <a-button type="text" size="mini" @click="loadTemplates">重试</a-button>
    </a-alert>

    <a-spin :loading="loading" style="width: 100%">
      <!-- ==================== 卡片视图 ==================== -->
      <div v-if="viewMode === 'card'">
        <div v-if="templates.length" class="tpl-grid">
          <div v-for="tpl in templates" :key="tpl.templateId" class="tea-block tpl-card">
            <div class="tpl-card-head">
              <span class="tpl-name" :title="tpl.name">{{ tpl.name }}</span>
              <StatusTag kind="templateVisibility" :value="tpl.visibility" />
            </div>

            <div class="tpl-route">
              <span class="tpl-route-text">{{ templateRoute(tpl) }}</span>
              <a-tag size="small" color="arcoblue">使用 {{ tpl.usageCount || 0 }} 次</a-tag>
            </div>

            <div class="tpl-chips">
              <a-tag v-for="slot in slotChips(tpl)" :key="slot.key" size="small" color="gray">
                {{ slot.label }}：{{ slot.value }}
              </a-tag>
              <span v-if="!slotChips(tpl).length" class="tea-muted">未配置预填槽位</span>
            </div>

            <dl class="tea-kv tpl-meta">
              <dt>行程段</dt>
              <dd>{{ segmentSummary(tpl) }}</dd>
              <dt>拥有者</dt>
              <dd>{{ tpl.ownerName || '-' }}</dd>
              <dt>更新时间</dt>
              <dd>{{ datetime(tpl.updatedAt) }} · {{ timeAgo(tpl.updatedAt) }}</dd>
            </dl>

            <div class="tpl-actions">
              <a-button
                type="primary"
                size="small"
                :loading="applyingId === tpl.templateId"
                :disabled="!!applyingId"
                @click="handleApply(tpl)"
              >
                应用
              </a-button>
              <a-button size="small" :disabled="!canManage(tpl)" @click="openEdit(tpl)">编辑</a-button>
              <a-button size="small" @click="openCopy(tpl)">复制</a-button>
              <a-popconfirm
                content="删除后不可恢复，确定删除该模板？"
                type="warning"
                :on-before-ok="() => confirmDelete(tpl)"
              >
                <a-button
                  size="small"
                  status="danger"
                  :loading="deletingId === tpl.templateId"
                  :disabled="!canManage(tpl) || !!deletingId"
                >
                  删除
                </a-button>
              </a-popconfirm>
            </div>
          </div>
        </div>
        <a-empty v-else-if="!loading && !loadError" description="暂无行程模板">
          <a-button type="primary" size="small" @click="openCreate">新建第一个模板</a-button>
        </a-empty>
      </div>

      <!-- ==================== 表格视图 ==================== -->
      <div v-else class="tea-block tpl-table-block">
        <a-table
          :columns="columns"
          :data="templates"
          row-key="templateId"
          size="small"
          :pagination="false"
          :bordered="{ cell: true }"
        >
          <template #visibility="{ record }">
            <StatusTag kind="templateVisibility" :value="record.visibility" />
          </template>
          <template #segmentCount="{ record }">{{ (record.segments || []).length }} 段</template>
          <template #usageCount="{ record }">{{ record.usageCount || 0 }}</template>
          <template #updatedAt="{ record }">
            <div>{{ datetime(record.updatedAt) }}</div>
            <div class="tea-muted">{{ timeAgo(record.updatedAt) }}</div>
          </template>
          <template #actions="{ record }">
            <div class="tea-gap-8">
              <a-button
                type="text"
                size="small"
                :loading="applyingId === record.templateId"
                :disabled="!!applyingId"
                @click="handleApply(record)"
              >
                应用
              </a-button>
              <a-button type="text" size="small" :disabled="!canManage(record)" @click="openEdit(record)">
                编辑
              </a-button>
              <a-popconfirm
                content="删除后不可恢复，确定删除该模板？"
                type="warning"
                :on-before-ok="() => confirmDelete(record)"
              >
                <a-button
                  type="text"
                  size="small"
                  status="danger"
                  :loading="deletingId === record.templateId"
                  :disabled="!canManage(record) || !!deletingId"
                >
                  删除
                </a-button>
              </a-popconfirm>
            </div>
          </template>
        </a-table>
      </div>
    </a-spin>

    <!-- ==================== 新建 / 编辑 / 复制弹窗 ==================== -->
    <a-modal
      v-model:visible="formVisible"
      :title="formTitle"
      :width="700"
      :mask-closable="false"
      :ok-loading="saving"
      ok-text="保存"
      cancel-text="取消"
      unmount-on-close
      :on-before-ok="handleFormOk"
    >
      <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
        <a-form-item label="模板名称" field="name">
          <a-input
            v-model="form.name"
            placeholder="如：上海客户现场（3 天）"
            :max-length="30"
            show-word-limit
            allow-clear
          />
        </a-form-item>

        <a-form-item label="可见性" field="visibility">
          <a-radio-group v-model="form.visibility">
            <a-radio value="PRIVATE">私有</a-radio>
            <a-radio value="DEPT">部门可见</a-radio>
            <a-radio value="PUBLIC">公开</a-radio>
          </a-radio-group>
        </a-form-item>

        <a-form-item label="行程段">
          <div v-for="(seg, index) in form.segments" :key="index" class="seg-row">
            <a-select v-model="seg.type" size="small" style="width: 92px">
              <a-option v-for="opt in SEGMENT_TYPE_OPTIONS" :key="opt.value" :value="opt.value">
                {{ opt.label }}
              </a-option>
            </a-select>
            <a-input v-model="seg.from" size="small" placeholder="起始 / 城市" style="width: 132px" allow-clear />
            <a-date-picker
              v-model="seg.date"
              size="small"
              value-format="YYYY-MM-DD"
              placeholder="日期"
              style="width: 140px"
            />
            <a-input-number
              v-model="seg.amount"
              size="small"
              :min="0"
              :precision="2"
              placeholder="预估金额"
              style="width: 148px"
            />
            <a-button
              type="text"
              size="small"
              status="danger"
              :disabled="form.segments.length <= 1"
              @click="removeSegment(index)"
            >
              <template #icon><icon-delete /></template>
            </a-button>
          </div>
          <a-button type="dashed" size="small" long @click="addSegment">
            <template #icon><icon-plus /></template>
            添加行程段
          </a-button>
          <div class="tea-muted form-hint">行程段用于卡片摘要展示；「起始」填出发城市（酒店填入住城市）。</div>
        </a-form-item>

        <a-form-item label="预填槽位">
          <a-checkbox-group v-model="form.slotKeys">
            <a-checkbox value="trip.purpose">出差事由</a-checkbox>
            <a-checkbox value="trip.destination">目的城市</a-checkbox>
          </a-checkbox-group>
          <div v-if="form.slotKeys.includes('trip.purpose')" class="slot-row">
            <span class="slot-label">出差事由</span>
            <a-input
              v-model="form.slots['trip.purpose']"
              size="small"
              placeholder="如：客户现场实施"
              :max-length="50"
              allow-clear
            />
          </div>
          <div v-if="form.slotKeys.includes('trip.destination')" class="slot-row">
            <span class="slot-label">目的城市</span>
            <a-input
              v-model="form.slots['trip.destination']"
              size="small"
              placeholder="如：上海"
              :max-length="20"
              allow-clear
            />
          </div>
          <div class="tea-muted form-hint">勾选后，应用模板时会自动带入对应字段（可留空）。</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- ==================== 从差旅保存为模板 ==================== -->
    <a-modal
      v-model:visible="fromTripVisible"
      title="从差旅保存为模板"
      :width="460"
      :mask-closable="false"
      :ok-loading="fromTripSaving"
      ok-text="保存为模板"
      cancel-text="取消"
      unmount-on-close
      :on-before-ok="handleFromTripOk"
    >
      <a-form layout="vertical">
        <a-form-item label="差旅 ID" required>
          <a-input v-model="fromTripId" placeholder="如：5001" allow-clear />
        </a-form-item>
      </a-form>
      <div class="tea-risk is-info">
        将读取该差旅的目的地、城市等级与行程段，保存为「私有」模板；只能保存本人可查看的差旅。
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import { datetime, dayCount, timeAgo } from '@/utils/format'
import { useAuthStore } from '@/stores/auth'
import {
  applyTripTemplate,
  createTripTemplate,
  deleteTripTemplate,
  listTripTemplates,
  saveTripAsTemplate,
  updateTripTemplate,
} from '@/api/modules/template'

/**
 * 行程模板管理页
 * - 卡片 / 表格双视图
 * - 新建 / 编辑 / 复制（本地复制为新建）/ 删除 / 应用（生成草稿）
 * - 从已有差旅反向保存为模板
 */
const router = useRouter()
const auth = useAuthStore()

const viewMode = ref('card')
const scope = ref('ALL')
const templates = ref([])
const total = ref(0)
const loading = ref(false)
const loadError = ref('')

/* 操作中的行 ID（用于按钮 loading 与防重复提交） */
const applyingId = ref(null)
const deletingId = ref(null)

/* ---------------- 弹窗表单 ---------------- */
const SEGMENT_TYPE_OPTIONS = [
  { value: 'FLIGHT', label: '机票' },
  { value: 'HOTEL', label: '酒店' },
  { value: 'CAR', label: '用车' },
  { value: 'TRAIN', label: '火车' },
]
const SEGMENT_TYPE_LABELS = SEGMENT_TYPE_OPTIONS.reduce((acc, item) => {
  acc[item.value] = item.label
  return acc
}, {})

/** 预填槽位展示文案 */
const SLOT_LABELS = {
  'trip.purpose': '事由',
  'trip.destination': '目的城市',
}

const formVisible = ref(false)
const formTitle = ref('新建模板')
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const createEmptyForm = () => ({
  name: '',
  visibility: 'PRIVATE',
  segments: [{ type: 'FLIGHT', from: '', date: '', amount: null }],
  slotKeys: [],
  slots: { 'trip.purpose': '', 'trip.destination': '' },
})
const form = reactive(createEmptyForm())

const rules = {
  name: [
    { required: true, message: '请输入模板名称' },
    {
      validator: (value, callback) => {
        const text = String(value || '').trim()
        if (!text) return callback('请输入模板名称')
        if (text.length > 30) return callback('模板名称不能超过 30 个字符')
        return callback()
      },
    },
  ],
  visibility: [{ required: true, message: '请选择可见性' }],
}

/* ---------------- 从差旅保存 ---------------- */
const fromTripVisible = ref(false)
const fromTripSaving = ref(false)
const fromTripId = ref('')

/* ---------------- 表格列 ---------------- */
const columns = [
  { title: '名称', dataIndex: 'name', ellipsis: true, tooltip: true, width: 220 },
  { title: '可见性', slotName: 'visibility', width: 110 },
  { title: '行程段数', slotName: 'segmentCount', width: 100 },
  { title: '使用次数', slotName: 'usageCount', width: 100 },
  { title: '拥有者', dataIndex: 'ownerName', width: 110 },
  { title: '更新时间', slotName: 'updatedAt', width: 170 },
  { title: '操作', slotName: 'actions', width: 230 },
]

/** 是否可编辑 / 删除：与后端一致，仅拥有者或租户管理员 */
function canManage(template) {
  if (!template) return false
  return template.ownerId === auth.userId || auth.role === 'TENANT_ADMIN'
}

/* ---------------- 列表 ---------------- */
async function loadTemplates() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const res = await listTripTemplates({ scope: scope.value, page: 1, size: 100 })
    templates.value = res?.list || []
    total.value = Number(res?.total ?? templates.value.length)
  } catch (err) {
    loadError.value = err?.message || '请检查网络后重试'
    templates.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

/* ---------------- 展示辅助 ---------------- */
/** 行程段摘要：机票 / 酒店 / 用车 */
function segmentSummary(template) {
  const segments = template?.segments || []
  if (!segments.length) return '暂无行程段'
  return segments.map((seg) => SEGMENT_TYPE_LABELS[seg.type] || seg.type).join(' / ')
}

/** 行程路线摘要：北京 → 上海 · 3 天 */
function templateRoute(template) {
  const payload = template?.payload || {}
  const segments = template?.segments || []
  const from = payload['trip.origin'] || segments[0]?.from || '出发地'
  const to = payload['trip.destination'] || segments[0]?.to || '待定'
  const start = payload['trip.startDate']
  const end = payload['trip.endDate']
  const days = start && end ? dayCount(start, end) : 0
  return days > 0 ? `${from} → ${to} · ${days} 天` : `${from} → ${to}`
}

/** 预填槽位 chips */
function slotChips(template) {
  const slots = template?.slots || {}
  return Object.keys(slots)
    .filter((key) => SLOT_LABELS[key] && slots[key])
    .map((key) => ({ key, label: SLOT_LABELS[key], value: slots[key] }))
}

/* ---------------- 新建 / 编辑 / 复制 ---------------- */
function fillForm(template) {
  const segments = (template.segments || []).map((seg) => ({
    type: seg.type || 'FLIGHT',
    from: seg.from || '',
    date: seg.date || '',
    amount: seg.amount === '' || seg.amount === null || seg.amount === undefined ? null : Number(seg.amount),
  }))
  const slots = template.slots || {}
  Object.assign(form, {
    name: template.name || '',
    visibility: template.visibility || 'PRIVATE',
    segments: segments.length ? segments : [{ type: 'FLIGHT', from: '', date: '', amount: null }],
    slotKeys: Object.keys(SLOT_LABELS).filter((key) => slots[key]),
    slots: {
      'trip.purpose': slots['trip.purpose'] || '',
      'trip.destination': slots['trip.destination'] || '',
    },
  })
}

function openCreate() {
  editingId.value = null
  formTitle.value = '新建模板'
  Object.assign(form, createEmptyForm())
  formRef.value?.clearValidate?.()
  formVisible.value = true
}

function openEdit(template) {
  if (!canManage(template)) return
  editingId.value = template.templateId
  formTitle.value = '编辑模板'
  fillForm(template)
  formRef.value?.clearValidate?.()
  formVisible.value = true
}

/** 复制：以只读内容回填后走「新建」，生成一个属于当前用户的副本 */
function openCopy(template) {
  editingId.value = null
  formTitle.value = '复制模板'
  fillForm(template)
  const suffix = '（副本）'
  form.name = `${String(template.name || '').slice(0, 30 - suffix.length)}${suffix}`
  formRef.value?.clearValidate?.()
  formVisible.value = true
}

function addSegment() {
  form.segments.push({ type: 'FLIGHT', from: '', date: '', amount: null })
}

function removeSegment(index) {
  if (form.segments.length <= 1) return
  form.segments.splice(index, 1)
}

/** 表单提交（onBeforeOk：校验不过 / 请求失败时保持弹窗打开） */
async function handleFormOk() {
  if (saving.value) return false
  const errors = await formRef.value?.validate()
  if (errors) return false

  const filledRows = form.segments.filter(
    (row) => String(row.from || '').trim() || row.date || (row.amount !== null && row.amount !== undefined),
  )
  for (const row of filledRows) {
    if (!String(row.from || '').trim() || !row.date) {
      Message.warning('已填写的行程段需补全「起始」和「日期」')
      return false
    }
  }

  const slots = {}
  form.slotKeys.forEach((key) => {
    const value = String(form.slots[key] || '').trim()
    if (value) slots[key] = value
  })
  const payload = {
    name: form.name.trim(),
    visibility: form.visibility,
    slots,
    segments: filledRows.map((row) => ({
      type: row.type,
      from: String(row.from || '').trim(),
      date: row.date,
      amount: row.amount === null || row.amount === undefined ? 0 : Number(row.amount),
    })),
  }

  saving.value = true
  try {
    if (editingId.value) {
      await updateTripTemplate(editingId.value, payload)
      Message.success('模板已更新')
    } else {
      await createTripTemplate(payload)
      Message.success('模板已创建')
    }
    await loadTemplates()
    return true
  } catch (err) {
    // 全局错误提示已在 request.js 统一处理，这里保持弹窗打开便于修改
    return false
  } finally {
    saving.value = false
  }
}

/* ---------------- 删除 ---------------- */
async function confirmDelete(template) {
  if (deletingId.value) return false
  deletingId.value = template.templateId
  try {
    await deleteTripTemplate(template.templateId)
    Message.success('模板已删除')
    await loadTemplates()
    return true
  } catch (err) {
    return false
  } finally {
    deletingId.value = null
  }
}

/* ---------------- 应用（生成草稿） ---------------- */
function handleApply(template) {
  if (applyingId.value) return
  Modal.confirm({
    title: '应用模板',
    content: `将基于「${template.name}」创建一份差旅草稿，并自动带入预填字段，是否继续？`,
    okText: '应用并编辑',
    cancelText: '取消',
    onBeforeOk: async () => {
      applyingId.value = template.templateId
      try {
        const res = await applyTripTemplate(template.templateId)
        // 契约 apply 返回 prefilled，草稿需另建；Mock 扩展返回 draftId，可直接跳转
        const draftId = res?.draftId ?? res?.draft?.draftId
        Message.success('模板已应用')
        await loadTemplates()
        if (draftId) {
          router.push(`/drafts/${draftId}`)
        } else {
          Message.warning('模板已应用，但未返回草稿 ID，请到草稿箱继续')
        }
        return true
      } catch (err) {
        return false
      } finally {
        applyingId.value = null
      }
    },
  })
}

/* ---------------- 从差旅保存 ---------------- */
function openFromTrip() {
  fromTripId.value = ''
  fromTripVisible.value = true
}

async function handleFromTripOk() {
  if (fromTripSaving.value) return false
  const tripId = String(fromTripId.value || '').trim()
  if (!/^\d+$/.test(tripId) || Number(tripId) <= 0) {
    Message.warning('请输入正确的差旅 ID（纯数字）')
    return false
  }
  fromTripSaving.value = true
  try {
    await saveTripAsTemplate(tripId)
    Message.success('已保存为行程模板')
    await loadTemplates()
    return true
  } catch (err) {
    return false
  } finally {
    fromTripSaving.value = false
  }
}

onMounted(loadTemplates)
</script>

<style scoped lang="less">
.tpl-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(330px, 1fr));
  gap: 12px;
}

/* 避免 .tea-block + .tea-block 的上下间距干扰网格布局 */
.tpl-grid .tea-block + .tea-block {
  margin-top: 0;
}

.tpl-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  transition: border-color 0.15s ease;
}

.tpl-card:hover {
  border-color: #a9c8ff;
}

.tpl-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.tpl-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--tea-text-1);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.tpl-route {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.tpl-route-text {
  font-size: 13px;
  color: var(--tea-text-2);
}

.tpl-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-height: 22px;
}

.tpl-meta {
  grid-template-columns: 64px 1fr;
  row-gap: 6px;
  font-size: 12px;
  color: var(--tea-text-2);
}

.tpl-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px dashed var(--tea-border);
}

.seg-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}

.slot-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.slot-label {
  width: 64px;
  flex: 0 0 64px;
  font-size: 13px;
  color: var(--tea-text-3);
}

.form-hint {
  margin-top: 8px;
  line-height: 1.6;
}

.list-error {
  margin-bottom: 12px;
}

.tpl-table-block {
  overflow-x: auto;
}
</style>