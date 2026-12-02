/**
 * 组件级渲染测试（jsdom）
 * 覆盖：状态标签字典、快捷表单渲染器、双模同源入口（表单 <-> 槽位 同步）
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ArcoVue from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import FormRenderer from '@/components/FormRenderer.vue'

const globalPlugins = [ArcoVue]

describe('StatusTag 状态标签', () => {
  it('按字典渲染中文文案', () => {
    const wrapper = mount(StatusTag, {
      props: { kind: 'trip', value: 'APPROVING' },
      global: { plugins: globalPlugins },
    })
    expect(wrapper.text()).toContain('审批中')
  })

  it('未知值原样兜底，不白屏', () => {
    const wrapper = mount(StatusTag, {
      props: { kind: 'trip', value: 'SOMETHING_NEW' },
      global: { plugins: globalPlugins },
    })
    expect(wrapper.text()).toContain('SOMETHING_NEW')
  })

  it('空值渲染占位符', () => {
    const wrapper = mount(StatusTag, {
      props: { kind: 'report', value: '' },
      global: { plugins: globalPlugins },
    })
    expect(wrapper.text()).toContain('-')
  })
})

describe('FormRenderer 快捷表单', () => {
  const steps = [
    {
      step: 1,
      title: '行程信息',
      fields: [
        { key: 'trip.purpose', label: '出差事由', type: 'TEXT', required: true },
        { key: 'trip.destination', label: '目的城市', type: 'CITY', required: true },
      ],
    },
    {
      step: 2,
      title: '时间安排',
      fields: [{ key: 'trip.startDate', label: '出发日期', type: 'DATE', required: true }],
    },
  ]

  it('按 schema 渲染字段与必填标记', () => {
    const wrapper = mount(FormRenderer, {
      props: { steps, slots: {}, lowConfidenceKeys: [] },
      global: { plugins: globalPlugins },
    })
    expect(wrapper.text()).toContain('出差事由')
    expect(wrapper.text()).toContain('目的城市')
    expect(wrapper.text()).toContain('出发日期')
    expect(wrapper.findAll('.required-mark').length).toBe(3)
  })

  it('展示槽位来源标签与低置信度提示', () => {
    const slots = {
      'trip.destination': { value: '上海', source: 'CHAT', confidence: 0.62, updatedAt: '' },
    }
    const wrapper = mount(FormRenderer, {
      props: { steps, slots, lowConfidenceKeys: ['trip.destination'] },
      global: { plugins: globalPlugins },
    })
    expect(wrapper.text()).toContain('对话抽取')
    expect(wrapper.text()).toContain('待确认')
  })

  it('输入文本后抛出 change 事件（供父级写入同一份草稿）', async () => {
    const wrapper = mount(FormRenderer, {
      props: { steps, slots: {}, lowConfidenceKeys: [] },
      global: { plugins: globalPlugins },
    })
    const input = wrapper.find('input')
    await input.setValue('客户现场实施')
    const events = wrapper.emitted('change')
    expect(events).toBeTruthy()
    expect(events[0][0]).toEqual({ key: 'trip.purpose', value: '客户现场实施' })
  })
})