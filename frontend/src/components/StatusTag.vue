<template>
  <!-- 统一状态标签：业务枚举 -> 文案 + 语义色，全站唯一出处 -->
  <a-tag :color="arcoColor" :size="size" class="tea-status-tag" :bordered="bordered">
    <span v-if="dot" class="status-dot" :class="`is-${tag.color}`"></span>
    {{ tag.label }}
  </a-tag>
</template>

<script setup>
import { computed } from 'vue'
import { tagOf } from '@/utils/status'

const props = defineProps({
  /** 枚举类型，对应 utils/status.js 中 STATUS 的 key，如 'trip' / 'report' */
  kind: { type: String, required: true },
  /** 后端枚举值，如 'APPROVING' */
  value: { type: [String, Number, Boolean], default: '' },
  size: { type: String, default: 'small' },
  dot: { type: Boolean, default: false },
  bordered: { type: Boolean, default: false },
})

const tag = computed(() => tagOf(props.kind, props.value))

/** 语义色 -> Arco 标签色板 */
const COLOR_MAP = {
  success: 'green',
  warning: 'orange',
  danger: 'red',
  normal: 'gray',
  info: 'arcoblue',
}

const arcoColor = computed(() => COLOR_MAP[tag.value.color] || 'gray')
</script>

<style scoped lang="less">
.tea-status-tag {
  font-weight: 400;
  border-radius: 3px;
}

.status-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  margin-right: 5px;
  vertical-align: 1px;
  background: currentColor;
  opacity: 0.75;
}
</style>