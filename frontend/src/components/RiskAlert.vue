<template>
  <!-- 风险提示聚合：按 HIGH → MEDIUM → INFO 排序，色块区分等级 -->
  <div class="risk-alert" :class="{ 'is-dense': dense }">
    <div v-if="title" class="risk-alert-title">
      {{ title }}
      <span v-if="risks.length" class="tea-muted">（{{ risks.length }} 条）</span>
    </div>

    <div v-if="!sortedRisks.length" class="risk-alert-empty">
      <div v-if="showEmpty" class="tea-risk is-success">暂无风险提示</div>
    </div>

    <div
      v-for="(risk, index) in sortedRisks"
      :key="`${risk.code || 'RISK'}-${index}`"
      class="tea-risk"
      :class="levelClass(risk.level)"
    >
      <div class="risk-body">
        <div class="risk-head">
          <StatusTag kind="riskLevel" :value="risk.level" />
          <span class="risk-title">{{ riskTitle(risk) }}</span>
        </div>
        <div v-if="risk.message" class="risk-message">{{ risk.message }}</div>
        <div v-if="risk.suggestion" class="risk-suggestion tea-muted">建议：{{ risk.suggestion }}</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import StatusTag from '@/components/StatusTag.vue'

const props = defineProps({
  /** 风险列表：[{ level:'HIGH'|'MEDIUM'|'INFO', code, message, suggestion }] */
  risks: { type: Array, default: () => [] },
  /** 标题（传空字符串则只渲染色块） */
  title: { type: String, default: '风险提示' },
  /** 紧凑模式：减小内边距，适合嵌在卡片里 */
  dense: { type: Boolean, default: false },
  /** 无风险时是否展示绿色「暂无风险提示」 */
  showEmpty: { type: Boolean, default: true },
})

/** 等级排序权重：高风险排最前 */
const LEVEL_WEIGHT = { HIGH: 0, MEDIUM: 1, INFO: 2 }

/** 风险编码 -> 中文短标题（未知编码直接展示原始 code） */
const RISK_TITLES = {
  OVER_LIMIT: '存在超标项',
  HOTEL_OVER_LIMIT: '超标住宿',
  FLIGHT_OVER_LIMIT: '超标机票',
  TRAIN_OVER_LIMIT: '超标火车票',
  CAR_OVER_LIMIT: '超标用车',
  BUDGET_TIGHT: '预算紧张',
  BUDGET_EXCEEDED: '超出部门预算',
  NOT_CONFIRMED: '行程未确认',
  SUPPLIER_TIMEOUT: '供应商超时降级',
  NEED_APPROVAL: '需要特批',
  CITY_LEVEL_MISMATCH: '城市等级不符',
  POLICY_FORBIDDEN: '制度禁止',
}

const sortedRisks = computed(() =>
  [...(props.risks || [])].sort(
    (a, b) => (LEVEL_WEIGHT[a?.level] ?? 9) - (LEVEL_WEIGHT[b?.level] ?? 9),
  ),
)

const levelClass = (level) => {
  if (level === 'HIGH') return 'is-danger'
  if (level === 'INFO') return 'is-info'
  return ''
}

const riskTitle = (risk) => RISK_TITLES[risk?.code] || risk?.code || '风险提示'
</script>

<style scoped lang="less">
.risk-alert {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.risk-alert-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.risk-body {
  flex: 1;
  min-width: 0;
}

.risk-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 2px;
}

.risk-title {
  font-weight: 600;
}

.risk-message {
  line-height: 1.6;
  word-break: break-word;
}

.risk-suggestion {
  margin-top: 2px;
  line-height: 1.6;
}

.risk-alert.is-dense .tea-risk {
  padding: 6px 10px;
  font-size: 12px;
}

.risk-alert.is-dense .risk-head {
  margin-bottom: 0;
}

.risk-alert-empty + .tea-risk {
  margin-top: 8px;
}
</style>