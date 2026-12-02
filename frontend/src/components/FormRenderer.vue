<template>
  <div class="form-renderer">
    <section v-for="step in steps" :key="step.step" class="form-step">
      <div class="step-head">
        <span class="step-index">{{ step.step }}</span>
        <span class="step-title">{{ step.title }}</span>
      </div>

      <a-row :gutter="[20, 4]">
        <a-col v-for="field in step.fields" :key="field.key" :span="field.type === 'SEGMENTS' ? 24 : 12">
          <a-form-item
            :label="field.label"
            :required="field.required"
            :help="field.help || ''"
            class="field-item"
          >
            <template #label>
              <span class="field-label">
                {{ field.label }}
                <span v-if="field.required" class="required-mark">*</span>
                <!-- 槽位来源标记：FORM 表单 / CHAT 对话 / TEMPLATE 模板 / SYSTEM 系统 -->
                <StatusTag
                  v-if="slotOfValue(field.key)"
                  :kind="'slotSource'"
                  :value="slotOfValue(field.key).source"
                  class="source-tag"
                />
                <!-- 低置信度提示：对话抽取 confidence < 0.75 需要人工确认 -->
                <a-tooltip
                  v-if="isLowConfidence(field.key)"
                  content="该字段来自 AI 抽取且置信度较低，请确认后再提交"
                >
                  <span class="low-conf">
                    <icon-exclamation-circle />
                    待确认
                  </span>
                </a-tooltip>
              </span>
            </template>

            <!-- 文本 -->
            <a-input
              v-if="field.type === 'TEXT'"
              :model-value="asString(field.key)"
              :placeholder="field.placeholder || `请输入${field.label}`"
              allow-clear
              :disabled="disabled"
              @update:model-value="onInput(field.key, $event)"
            />

            <!-- 城市：可输入可选，mock 阶段用内置城市词典 -->
            <a-auto-complete
              v-else-if="field.type === 'CITY'"
              :model-value="asString(field.key)"
              :data="cityOptions"
              :placeholder="field.placeholder || '选择或输入城市'"
              allow-clear
              :disabled="disabled"
              @update:model-value="onInput(field.key, $event)"
            />

            <!-- 日期 -->
            <a-date-picker
              v-else-if="field.type === 'DATE'"
              :model-value="asString(field.key)"
              value-format="YYYY-MM-DD"
              style="width: 100%"
              :disabled="disabled"
              @update:model-value="onInput(field.key, $event)"
            />

            <!-- 金额 / 数字 -->
            <a-input-number
              v-else-if="field.type === 'AMOUNT' || field.type === 'NUMBER'"
              :model-value="asNumber(field.key)"
              :placeholder="field.placeholder || '0.00'"
              :precision="field.type === 'AMOUNT' ? 2 : 0"
              :min="0"
              :disabled="disabled"
              style="width: 100%"
              @update:model-value="onNumber(field.key, $event, field.type)"
            />

            <!-- 下拉 -->
            <a-select
              v-else-if="field.options && field.options.length"
              :model-value="asString(field.key) || field.defaultValue"
              :options="field.options.map((o) => ({ label: o, value: o }))"
              :disabled="disabled"
              style="width: 100%"
              @update:model-value="onInput(field.key, $event)"
            />

            <!-- 行程段编辑器 -->
            <div v-else-if="field.type === 'SEGMENTS'" class="segments">
              <a-table
                :data="asSegments(field.key)"
                :pagination="false"
                size="small"
                row-key="__rowKey"
                bordered
              >
                <template #columns>
                  <a-table-column title="类型" :width="110">
                    <template #cell="{ record }">
                      <a-select
                        v-model="record.type"
                        size="mini"
                        :options="segmentTypes"
                        :disabled="disabled"
                        @change="emitSegments(field.key)"
                      />
                    </template>
                  </a-table-column>
                  <a-table-column title="出发地">
                    <template #cell="{ record }">
                      <a-input
                        v-model="record.from"
                        size="mini"
                        placeholder="北京"
                        :disabled="disabled"
                        @change="emitSegments(field.key)"
                      />
                    </template>
                  </a-table-column>
                  <a-table-column title="到达地">
                    <template #cell="{ record }">
                      <a-input
                        v-model="record.to"
                        size="mini"
                        placeholder="上海"
                        :disabled="disabled"
                        @change="emitSegments(field.key)"
                      />
                    </template>
                  </a-table-column>
                  <a-table-column title="日期" :width="150">
                    <template #cell="{ record }">
                      <a-date-picker
                        v-model="record.date"
                        size="mini"
                        value-format="YYYY-MM-DD"
                        style="width: 100%"
                        :disabled="disabled"
                        @change="emitSegments(field.key)"
                      />
                    </template>
                  </a-table-column>
                  <a-table-column title="预估金额" :width="130">
                    <template #cell="{ record }">
                      <a-input-number
                        v-model="record.amount"
                        size="mini"
                        :precision="2"
                        :min="0"
                        style="width: 100%"
                        :disabled="disabled"
                        @change="emitSegments(field.key)"
                      />
                    </template>
                  </a-table-column>
                  <a-table-column title="操作" :width="70">
                    <template #cell="{ record, rowIndex }">
                      <a-button
                        type="text"
                        status="danger"
                        size="mini"
                        :disabled="disabled"
                        @click="removeSegment(field.key, rowIndex)"
                      >
                        删除
                      </a-button>
                    </template>
                  </a-table-column>
                </template>
              </a-table>
              <a-button
                class="add-segment"
                type="dashed"
                long
                size="small"
                :disabled="disabled"
                @click="addSegment(field.key)"
              >
                <template #icon><icon-plus /></template>
                添加行程段
              </a-button>
            </div>
          </a-form-item>
        </a-col>
      </a-row>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import StatusTag from '@/components/StatusTag.vue'

/**
 * 快捷表单渲染器：根据后端 forms/{scene} 返回的分步 schema 动态渲染
 * 与对话侧共享同一份 slots：任何修改都以 change 事件抛给父级（DualModeEntry）
 */
const props = defineProps({
  steps: { type: Array, default: () => [] },
  slots: { type: Object, default: () => ({}) },
  lowConfidenceKeys: { type: Array, default: () => [] },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['change', 'remove'])

/** 常用城市（mock 阶段替代真实字典接口） */
const cityOptions = [
  '北京', '上海', '广州', '深圳', '杭州', '成都', '武汉', '南京',
  '西安', '苏州', '重庆', '天津', '长沙', '青岛', '合肥', '郑州',
]

const segmentTypes = [
  { label: '机票', value: 'FLIGHT' },
  { label: '酒店', value: 'HOTEL' },
  { label: '用车', value: 'CAR' },
]

function slotOfValue(key) {
  return props.slots[key] || null
}

function isLowConfidence(key) {
  return props.lowConfidenceKeys.includes(key)
}

function asString(key) {
  const v = props.slots[key]?.value
  return v === null || v === undefined ? '' : String(v)
}

function asNumber(key) {
  const v = props.slots[key]?.value
  if (v === null || v === undefined || v === '') return undefined
  const n = Number(v)
  return Number.isNaN(n) ? undefined : n
}

/** 行程段：保证是数组，并补一个稳定的行 key 供表格使用 */
function asSegments(key) {
  const v = props.slots[key]?.value
  const list = Array.isArray(v) ? v : []
  return list.map((item, idx) => ({ __rowKey: `seg-${idx}`, ...item }))
}

function onInput(key, value) {
  emit('change', { key, value: value ?? '' })
}

function onNumber(key, value, type) {
  if (value === null || value === undefined || value === '') {
    emit('change', { key, value: '' })
    return
  }
  emit('change', { key, value: type === 'AMOUNT' ? Number(value).toFixed(2) : Number(value) })
}

/** 行程段增删改：整体回写，保持"一个槽位一个值"的模型 */
function emitSegments(key) {
  const list = asSegments(key).map((row) => {
    const { __rowKey, ...rest } = row
    return rest
  })
  emit('change', { key, value: list })
}

function addSegment(key) {
  const list = asSegments(key).map(({ __rowKey, ...rest }) => rest)
  list.push({ type: 'FLIGHT', from: '', to: '', date: '', amount: null })
  emit('change', { key, value: list })
}

function removeSegment(key, index) {
  const list = asSegments(key)
    .map(({ __rowKey, ...rest }) => rest)
    .filter((_, i) => i !== index)
  emit('change', { key, value: list })
}
</script>

<style scoped lang="less">
.form-renderer {
  padding-top: 4px;
}

.form-step {
  margin-bottom: 18px;

  &:last-child {
    margin-bottom: 0;
  }
}

.step-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.step-index {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--tea-primary-light);
  color: var(--tea-primary);
  font-size: 12px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}

.step-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--tea-text-1);
}

.field-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}

.required-mark {
  color: var(--tea-danger);
  font-size: 12px;
}

.source-tag {
  transform: scale(0.9);
  transform-origin: left center;
}

.low-conf {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 11px;
  color: var(--tea-warning);
  cursor: help;
}

.field-item {
  margin-bottom: 14px;
}

.segments {
  width: 100%;
}

.add-segment {
  margin-top: 8px;
}
</style>