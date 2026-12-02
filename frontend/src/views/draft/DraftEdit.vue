<template>
  <div class="tea-page">
    <!-- ==================== 顶部：返回 / 草稿标识 / 状态 / 离开提示 ==================== -->
    <div class="tea-toolbar">
      <div class="tea-gap-8">
        <a-button type="text" size="small" @click="goBack">
          <template #icon><icon-left /></template>
          返回
        </a-button>
        <h2 class="draft-title">草稿 #{{ draftId || '-' }}</h2>
        <status-tag kind="draft" :value="draft?.status || 'ACTIVE'" />
        <span class="tea-muted">v{{ draft?.version ?? '-' }}</span>
      </div>
      <span class="tea-muted leave-hint">
        <icon-info-circle />
        草稿自动保存，可随时离开；稍后可从工作台继续编辑{{ expireText }}
      </span>
    </div>

    <!-- ==================== 草稿不可用（非法 / 过期 / 已提交） ==================== -->
    <a-result
      v-if="fatal"
      class="fatal-result"
      status="warning"
      title="草稿不可用"
      :subtitle="fatalMessage"
    >
      <template #extra>
        <a-button @click="reload">重新加载</a-button>
        <a-button type="primary" @click="goWorkbench">返回工作台重新创建</a-button>
      </template>
    </a-result>

    <!-- ==================== 主体：左双模入口 17 / 右辅助卡 7 ==================== -->
    <a-row v-else :gutter="12">
      <a-col :span="17">
        <!-- DualModeEntry 自带卡片边框，外层只做高度占位，避免出现双层卡片 -->
        <div class="entry-wrap">
          <!-- 双模同源入口：表单 / 对话两个 Tab 共用同一份草稿（加载/创建/提交均由组件内部完成） -->
          <DualModeEntry
            :key="entryKey"
            :draft-id="draftId"
            scene="TRIP_APPLY"
            @ready="onReady"
            @committed="onCommitted"
            @change="onChange"
            @error="onError"
          />
        </div>
      </a-col>

      <a-col :span="7">
        <!-- 草稿元数据未返回前先展示骨架，避免右侧卡片闪烁 -->
        <a-skeleton v-if="loading" :animation="true" class="tea-block skeleton-block" />
        <template v-else>
          <div class="tea-block">
            <div class="tea-block-title">草稿元信息</div>
            <dl class="tea-kv">
              <dt>版本</dt>
              <dd>v{{ draft?.version ?? '-' }}</dd>
              <dt>更新时间</dt>
              <dd>{{ updatedAtText }}</dd>
              <dt>过期时间</dt>
              <dd>{{ draft?.expiresAt ? datetime(draft.expiresAt) : '-' }}</dd>
              <dt>场景</dt>
              <dd>
                <status-tag kind="draftScene" :value="draft?.scene || 'TRIP_APPLY'" />
              </dd>
            </dl>
          </div>

          <div class="tea-block">
            <div class="tea-block-title">操作提示</div>
            <ol class="tips">
              <li>
                <b>低置信度需确认：</b>对话抽取的槽位置信度低于 0.75 会标黄，请逐项确认后再提交。
              </li>
              <li>
                <b>必填项清单：</b>出差事由、出发城市、目的城市、开始日期、结束日期，缺任意一项提交会失败。
              </li>
              <li>
                <b>提交后：</b>自动跳转行程详情，需在行程卡完成确认（含超标说明）后才进入审批。
              </li>
            </ol>
          </div>
        </template>
      </a-col>
    </a-row>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import DualModeEntry from '@/components/DualModeEntry.vue'
import StatusTag from '@/components/StatusTag.vue'
import { datetime } from '@/utils/format'

/**
 * 草稿编辑页（/drafts/:id）
 * 职责：页面级壳子 —— 顶部标识 / 右侧元信息与提示 / 提交后跳转 / 非法草稿兜底。
 * 表单 + 对话双 Tab、槽位合并、校验与提交全部由 DualModeEntry 内部完成，这里不重复创建草稿。
 */
const route = useRoute()
const router = useRouter()

/** 路由参数：草稿 ID 必须是纯数字，否则直接判为非法草稿（不发起请求） */
const rawId = computed(() => String(route.params.id ?? ''))
const draftId = computed(() => rawId.value)
const validId = computed(() => /^\d+$/.test(rawId.value))

const draft = ref(null)
const loading = ref(true)
const fatal = ref(false)
const fatalMessage = ref('')
/** 重新加载时变化 key，强制重建 DualModeEntry（只重新 GET 草稿，不会重复创建） */
const entryKey = ref(0)

/** 初始路由参数非法：直接进入兜底态，避免向不存在的草稿发请求 */
if (!validId.value) {
  loading.value = false
  fatal.value = true
  fatalMessage.value = '草稿编号不合法，请从工作台重新进入草稿。'
}

/** 草稿加载失败时的提示文案（错误码见契约第 4 章） */
const FATAL_HINTS = {
  20001: '草稿不存在或参数不合法，请返回工作台重新创建。',
  10003: '当前账号无权访问该草稿，请返回工作台。',
  30023: '草稿版本已变化，请点击「重新加载」拉取最新内容。',
  30024: '草稿已过期（有效期 24 小时），请返回工作台重新创建。',
  30006: '草稿已提交或已失效，请返回工作台查看最新状态。',
}

/** 过期时间文案：拼进顶部「离开」提示 */
const expireText = computed(() => {
  const expiresAt = draft.value?.expiresAt
  return expiresAt ? `（保留至 ${datetime(expiresAt)}）` : ''
})

/** 更新时间：优先取草稿字段，其次取所有槽位里最新的 updatedAt */
const updatedAtText = computed(() => {
  const d = draft.value
  if (!d) return '-'
  if (d.updatedAt) return datetime(d.updatedAt)
  const slots = d.slots && typeof d.slots === 'object' ? d.slots : {}
  const times = Object.values(slots)
    .map((s) => s?.updatedAt)
    .filter(Boolean)
    .sort()
  return times.length ? datetime(times[times.length - 1]) : '-'
})

/** DualModeEntry 草稿就绪：结束骨架屏，记录草稿快照 */
function onReady(data) {
  loading.value = false
  fatal.value = false
  draft.value = data && typeof data === 'object' ? { ...data } : null
}

/** 槽位变化：事件可能只回版本/缺失项等增量字段，做浅合并保留元信息 */
function onChange(next) {
  if (!next || typeof next !== 'object') return
  draft.value = { ...(draft.value || {}), ...next }
  loading.value = false
}

/** 组件内部错误：仅「首次加载失败」整页降级，提交/抽取失败由组件自己提示 */
function onError(err) {
  loading.value = false
  if (draft.value) return
  fatal.value = true
  fatalMessage.value =
    FATAL_HINTS[err?.code] || err?.message || '草稿不存在或已失效，请返回工作台重新创建。'
}

/** 提交成功：提示 + 按业务类型跳转（EXPENSE 去报销单详情，其它去行程详情） */
function onCommitted(result) {
  if (!result || typeof result !== 'object') return
  // 幂等回放（30006 场景）没有 tripNo/status，用 bizNo 兜底提示
  const bizNo = result.tripNo || result.reportNo || `#${result.bizId ?? result.tripId ?? ''}`
  Message.success(`已提交：${bizNo}`)

  if (result.bizType === 'EXPENSE') {
    router.push(`/expenses/reports/${result.bizId ?? result.reportId}`)
    return
  }
  router.push(`/trips/${result.tripId ?? result.bizId}`)
}

/** 重新加载：清空本地状态并重建组件（同一个 draftId，只重新拉取不会新建） */
function reload() {
  draft.value = null
  fatal.value = false
  fatalMessage.value = ''
  loading.value = true
  entryKey.value += 1
}

/** 返回上一页；直接打开链接时没有历史记录，回工作台兜底 */
function goBack() {
  if (window.history.length > 1) router.back()
  else router.push('/workbench')
}

function goWorkbench() {
  router.push('/workbench')
}

/** 同一页面切换到另一个草稿（极少见）：重置状态并重建组件 */
watch(rawId, () => {
  draft.value = null
  fatal.value = false
  fatalMessage.value = ''
  loading.value = true
  entryKey.value += 1
  if (!validId.value) {
    loading.value = false
    fatal.value = true
    fatalMessage.value = '草稿编号不合法，请从工作台重新进入草稿。'
  }
})
</script>

<style scoped lang="less">
.draft-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 0.2px;
}

.leave-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.entry-wrap {
  min-height: 520px;
}

.skeleton-block {
  min-height: 220px;
}

.tips {
  margin: 0;
  padding-left: 18px;
  color: var(--tea-text-2);
  font-size: 13px;
  line-height: 1.9;
}

.tips b {
  color: var(--tea-text-1);
  font-weight: 500;
}

.fatal-result {
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 24px;
}
</style>