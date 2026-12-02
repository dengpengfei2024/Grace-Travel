<template>
  <div class="tea-page">
    <!-- ---------- 标题 ---------- -->
    <div class="tea-page-title">
      <div>
        <h2>审批待办<span class="sub">待我处理的差旅 / 报销节点，按 SLA 到期时间升序</span></h2>
      </div>
      <div class="tea-gap-8">
        <span v-if="sla.updatedAt" class="tea-muted">看板更新于 {{ datetime(sla.updatedAt, 'HH:mm:ss') }}</span>
        <a-button size="small" :loading="loading || slaLoading" @click="refreshAll">
          <template #icon><icon-refresh /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- ---------- 统计卡 ---------- -->
    <div class="stat-cards">
      <div class="stat-card">
        <div class="stat-head"><span class="stat-label">待我审批</span><icon-clock-circle class="stat-icon" /></div>
        <div class="stat-value">{{ sla.pendingCount }}</div>
        <div class="stat-extra">挂起中 {{ sla.holdingCount }} 条 · 2 小时内到期 {{ sla.dueSoonCount }} 条</div>
      </div>
      <div class="stat-card">
        <div class="stat-head"><span class="stat-label">今日已处理</span><icon-check-circle class="stat-icon is-success" /></div>
        <div class="stat-value">{{ sla.decidedTodayCount }}</div>
        <div class="stat-extra">通过 {{ sla.decidedTodayApproved }} 条 · 驳回 {{ sla.decidedTodayRejected }} 条</div>
      </div>
      <div class="stat-card is-danger">
        <div class="stat-head"><span class="stat-label">超时未处理</span><icon-exclamation-circle class="stat-icon is-danger" /></div>
        <div class="stat-value">{{ sla.overdueCount }}</div>
        <div class="stat-extra">{{ sla.overdueCount > 0 ? '已超出 SLA，请优先处理' : '当前无超时节点' }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-head"><span class="stat-label">平均处理时长</span><icon-history class="stat-icon" /></div>
        <div class="stat-value">{{ avgHandleText }}</div>
        <div class="stat-extra">P95 {{ p95HandleText }} · 统计口径：今日已处理节点</div>
      </div>
    </div>

    <!-- ---------- 筛选 + 表格 ---------- -->
    <div class="tea-block">
      <div class="tea-toolbar">
        <div class="tea-gap-8">
          <a-select
            v-model="filters.bizType"
            placeholder="业务类型"
            size="small"
            style="width: 120px"
            allow-clear
            @change="reloadList(true)"
          >
            <a-option value="TRIP">差旅</a-option>
            <a-option value="EXPENSE">报销</a-option>
          </a-select>
          <a-select
            v-model="filters.node"
            placeholder="审批节点"
            size="small"
            style="width: 130px"
            allow-clear
            @change="reloadList(true)"
          >
            <a-option value="MANAGER">部门经理</a-option>
            <a-option value="FINANCE">财务</a-option>
            <a-option value="DIRECTOR">总监（加签）</a-option>
          </a-select>
          <a-select
            v-model="filters.status"
            placeholder="状态"
            size="small"
            style="width: 120px"
            allow-clear
            @change="reloadList(true)"
          >
            <a-option value="PENDING">待审批</a-option>
            <a-option value="HOLDING">挂起中</a-option>
            <a-option value="APPROVED">已通过</a-option>
            <a-option value="REJECTED">已驳回</a-option>
          </a-select>
          <a-input-search
            v-model="filters.keyword"
            placeholder="单号 / 申请人 / 事由"
            size="small"
            style="width: 220px"
            allow-clear
            @search="reloadList(true)"
            @press-enter="reloadList(true)"
          />
          <a-button size="small" @click="resetFilters">重置</a-button>
        </div>
        <div class="tea-gap-8">
          <span v-if="selectedKeys.length > 0" class="tea-muted">已选 {{ selectedKeys.length }} 条</span>
          <a-button
            type="primary"
            size="small"
            :disabled="selectedKeys.length === 0"
            @click="openBatchModal"
          >
            批量审批
          </a-button>
        </div>
      </div>

      <a-table
        row-key="approvalId"
        :data="rows"
        :columns="columns"
        :loading="loading"
        :pagination="paginationConfig"
        :row-selection="{ type: 'checkbox', showCheckedAll: true }"
        v-model:selected-keys="selectedKeys"
        :row-class="rowClass"
        :scroll="{ x: 1560 }"
        size="small"
        @row-click="onRowClick"
        @page-change="onPageChange"
        @page-size-change="onPageSizeChange"
      >
        <template #bizNo="{ record }">
          <span class="biz-no tea-mono">{{ record.bizNo }}</span>
        </template>

        <template #bizType="{ record }">
          <a-tag :color="record.bizType === 'TRIP' ? 'arcoblue' : 'orange'" size="small">
            {{ record.bizType === 'TRIP' ? '差旅' : '报销' }}
          </a-tag>
        </template>

        <template #title="{ record }">
          <div class="cell-title" :title="record.title">{{ record.title }}</div>
          <div v-if="record.riskTags && record.riskTags.length" class="cell-risks">
            <a-tag v-for="tag in record.riskTags" :key="tag" color="red" size="small">{{ tag }}</a-tag>
          </div>
        </template>

        <template #applicant="{ record }">
          <div>{{ record.applicantName }}</div>
          <div class="tea-muted">{{ record.applicantDept }}</div>
        </template>

        <template #amount="{ record }">
          <span class="cell-amount">{{ money(record.amount) }}</span>
        </template>

        <template #node="{ record }">
          <StatusTag kind="approvalNode" :value="record.node" />
        </template>

        <template #status="{ record }">
          <StatusTag kind="approvalItem" :value="record.status" />
        </template>

        <template #waiting="{ record }">
          <span :class="['cell-waiting', { 'is-overdue': record.overdue }]">
            {{ record.waitingHours == null ? '-' : `${record.waitingHours} 小时` }}
          </span>
          <a-tag v-if="record.overdue" color="red" size="small" class="overdue-tag">超时</a-tag>
          <div v-if="record.overdue" class="tea-muted overdue-hours">超 {{ record.overdueHours }} 小时</div>
        </template>

        <template #submittedAt="{ record }">
          <span class="cell-time">{{ datetime(record.submittedAt || record.createdAt) }}</span>
        </template>

        <template #actions="{ record }">
          <!-- 操作区统一阻止冒泡，避免触发行的"打开摘要" -->
          <div class="act-btns" @click.stop>
            <a-button type="text" size="mini" @click="openSummary(record)">摘要</a-button>
            <a-popconfirm
              content="确认通过该审批节点？"
              position="left"
              @ok="quickApprove(record)"
            >
              <a-button
                type="text"
                size="mini"
                :disabled="!isActionable(record) || Boolean(actionLoading)"
              >
                通过
              </a-button>
            </a-popconfirm>
            <a-button
              type="text"
              size="mini"
              status="danger"
              :disabled="!isActionable(record) || Boolean(actionLoading)"
              @click="openActionModal(record, 'REJECT')"
            >
              驳回
            </a-button>
            <a-dropdown trigger="click" @select="(value) => onRowMore(record, value)">
              <a-button type="text" size="mini" :disabled="!isActionable(record) || Boolean(actionLoading)">
                更多<icon-down />
              </a-button>
              <template #content>
                <a-doption value="RETURN">退回补正</a-doption>
                <a-doption value="TRANSFER">转交</a-doption>
                <a-doption value="ADD_SIGN">加签</a-doption>
                <a-doption value="HOLD" :disabled="record.status !== 'PENDING'">挂起</a-doption>
                <a-doption value="RESUME" :disabled="record.status !== 'HOLDING'">恢复</a-doption>
                <a-doption value="COMMENT">仅留言</a-doption>
                <a-doption value="URGE">催办</a-doption>
              </template>
            </a-dropdown>
          </div>
        </template>

        <template #empty>
          <a-empty description="暂无待办审批，辛苦了" />
        </template>
      </a-table>
    </div>

    <!-- ---------- 批量审批弹窗 ---------- -->
    <a-modal
      v-model:visible="batchVisible"
      title="批量审批"
      :footer="false"
      :mask-closable="false"
      width="580px"
      unmount-on-close
    >
      <!-- 结果态 -->
      <div v-if="batchResult" class="batch-result">
        <div class="result-head">
          <icon-check-circle-fill v-if="batchResult.failed === 0" class="result-icon is-success" />
          <icon-exclamation-circle-fill v-else class="result-icon is-warning" />
          <span>
            共 {{ batchResult.total }} 条：成功 {{ batchResult.success }} 条，失败
            {{ batchResult.failed }} 条
          </span>
        </div>
        <div v-if="batchResult.failed > 0" class="result-fail-list">
          <div class="tea-muted">失败明细：</div>
          <div v-for="item in failedResults" :key="item.id" class="fail-item">
            <span class="tea-mono">{{ bizNoOf(item.id) }}</span>
            <span class="fail-msg">{{ item.message }}</span>
          </div>
        </div>
        <p class="tea-muted batch-tip">列表与统计已刷新，可关闭弹窗继续处理。</p>
        <div class="modal-footer">
          <a-button type="primary" @click="closeBatch">完成</a-button>
        </div>
      </div>

      <!-- 表单态 + 二次确认态 -->
      <template v-else>
        <a-form ref="batchFormRef" :model="batchForm" layout="vertical">
          <a-form-item label="批量动作" field="action">
            <a-radio-group v-model="batchForm.action">
              <a-radio value="APPROVE">通过</a-radio>
              <a-radio value="REJECT">驳回</a-radio>
            </a-radio-group>
          </a-form-item>
          <a-form-item
            label="审批意见"
            field="opinion"
            :rules="batchOpinionRules"
            :extra="batchForm.action === 'REJECT' ? '驳回必须填写意见，且不少于 5 个字' : '通过时意见可选'"
          >
            <a-textarea
              v-model="batchForm.opinion"
              :max-length="500"
              show-word-limit
              :auto-size="{ minRows: 3, maxRows: 6 }"
              placeholder="填写批量审批意见…"
            />
          </a-form-item>
        </a-form>

        <div class="batch-selected tea-muted">
          已选 {{ selectedKeys.length }} 条：{{ selectedBizNos }}
        </div>

        <div v-if="batchStep === 2" class="tea-risk batch-confirm">
          <div>
            <div class="tea-risk-title">二次确认</div>
            即将对 {{ selectedKeys.length }} 条待办执行「{{ batchActionLabel }}」，批量操作不可撤销，是否继续？
          </div>
        </div>

        <div class="modal-footer">
          <a-button v-if="batchStep === 2" @click="batchStep = 1">上一步</a-button>
          <a-button v-if="batchStep === 1" type="primary" @click="goBatchConfirm">下一步</a-button>
          <a-button v-else type="primary" :loading="batchSubmitting" @click="submitBatch">
            确认提交
          </a-button>
          <a-button @click="closeBatch">取消</a-button>
        </div>
      </template>
    </a-modal>

    <!-- ---------- 行级动作弹窗（驳回 / 退回补正 / 转交 / 加签 / 挂起 / 留言） ---------- -->
    <a-modal
      v-model:visible="actionModalVisible"
      :title="actionTitle"
      :mask-closable="false"
      :ok-loading="actionSubmitting"
      :on-before-ok="submitActionModal"
      unmount-on-close
      width="520px"
      @cancel="closeActionModal"
    >
      <a-form ref="actionFormRef" :model="actionForm" layout="vertical">
        <a-form-item
          v-if="requireAssignee"
          label="审批人"
          field="assigneeId"
          :rules="[{ required: true, message: '请选择审批人' }]"
        >
          <a-select
            v-model="actionForm.assigneeId"
            placeholder="选择转交 / 加签对象"
            allow-clear
            :options="employeeOptions"
          />
        </a-form-item>
        <a-form-item label="审批意见" field="opinion" :rules="actionOpinionRules">
          <a-textarea
            v-model="actionForm.opinion"
            :max-length="500"
            show-word-limit
            :auto-size="{ minRows: 3, maxRows: 6 }"
            placeholder="请填写审批意见（驳回 / 退回 / 转交 / 加签 / 挂起 至少 5 个字）"
          />
        </a-form-item>
      </a-form>
      <div class="tea-muted">
        当前单据：{{ actionTarget ? actionTarget.bizNo : '-' }} ·
        {{ actionTarget ? actionTarget.title : '' }}
      </div>
    </a-modal>

    <!-- ---------- 审批摘要抽屉 ---------- -->
    <a-drawer
      v-model:visible="drawerVisible"
      :width="720"
      :mask-closable="false"
      unmount-on-close
      @close="onDrawerClose"
    >
      <template #title>
        <div class="drawer-title">
          <span>审批摘要</span>
          <span v-if="summary" class="tea-muted tea-mono">{{ summary.bizNo }}</span>
        </div>
      </template>

      <div v-if="summaryLoading" class="drawer-loading">
        <a-spin dot />
      </div>

      <template v-else-if="summary">
        <div class="drawer-content">
          <!-- 顶部概要 -->
          <div class="tea-block summary-head">
            <div class="tea-flex-between">
              <div class="head-main">
                <div class="head-no tea-mono">{{ summary.bizNo }}</div>
                <div class="head-title">{{ summary.title }}</div>
              </div>
              <div class="tea-gap-8">
                <a-tag :color="summary.bizType === 'TRIP' ? 'arcoblue' : 'orange'" size="small">
                  {{ summary.bizType === 'TRIP' ? '差旅' : '报销' }}
                </a-tag>
                <StatusTag kind="approvalItem" :value="summary.status" />
              </div>
            </div>
            <div class="tea-kv head-kv">
              <dt>申请人</dt>
              <dd>
                {{ summary.applicant ? summary.applicant.name : '-' }}（{{
                  summary.applicant ? summary.applicant.deptName || summary.applicant.deptId : '-'
                }}）
              </dd>
              <dt>申请金额</dt>
              <dd class="amount">¥ {{ money(summary.amount ? summary.amount.total : '') }}</dd>
              <dt>提交时间</dt>
              <dd>{{ datetime(currentApproval ? currentApproval.submittedAt : '') }}</dd>
              <dt>当前节点</dt>
              <dd>
                <StatusTag kind="approvalNode" :value="summary.node" />
                <span v-if="currentApproval && currentApproval.overdue" class="overdue-text">
                  已超时 {{ currentApproval.overdueHours }} 小时
                </span>
              </dd>
            </div>
          </div>

          <!-- 制度校验 -->
          <div class="tea-block">
            <div class="tea-block-title">制度校验</div>
            <div class="tea-flex-between compliance-head">
              <StatusTag kind="compliance" :value="summary.compliance ? summary.compliance.result : 'PASS'" />
              <span class="tea-muted">
                制度版本 v{{ summary.compliance ? summary.compliance.ruleVersion || 1 : 1 }}
              </span>
            </div>
            <div v-if="violations.length > 0" class="violation-list">
              <div v-for="(item, index) in violations" :key="index" class="tea-risk" :class="riskClassOf(item.severity)">
                <div>
                  <div class="tea-risk-title">
                    {{ item.label || item.category }}：实际 {{ money(item.actual) }} 元 / 标准
                    {{ money(item.standard) }} 元
                  </div>
                  <div>
                    差额 <b>{{ money(item.diff) }} 元</b>
                    <span v-if="item.message"> · {{ item.message }}</span>
                  </div>
                </div>
              </div>
            </div>
            <div v-else class="tea-risk is-success">
              <div class="tea-risk-title">全部费用项符合差旅制度（{{ summary.compliance ? summary.compliance.result : 'PASS' }}）</div>
            </div>
          </div>

          <!-- 部门预算 -->
          <div class="tea-block">
            <div class="tea-block-title">部门预算</div>
            <div class="tea-flex-between budget-head">
              <span>{{ budget.deptName || '-' }} · {{ budget.period || '-' }}</span>
              <span>
                已用 ¥{{ money(budget.used) }} / 额度 ¥{{ money(budget.quota) }}
              </span>
            </div>
            <a-progress :percent="budgetPercent" :color="budgetColor" :show-text="false" :stroke-width="8" />
            <div class="budget-foot tea-muted">
              剩余 ¥{{ money(budget.remaining) }} · 使用率
              {{ ((budget.usageRatio || 0) * 100).toFixed(1) }}%
              <span v-if="budgetPercent >= 0.9" class="warn-text">（已超 90%，重点关注）</span>
            </div>
          </div>

          <!-- 历史同类单据 -->
          <div class="tea-block">
            <div class="tea-block-title">历史同类单据</div>
            <div class="tea-flex-between tea-muted history-head">
              <span>近 90 天同员工 {{ history.sameEmployeeLast90d }} 单，驳回 {{ history.rejectedLast90d }} 单</span>
              <span>平均金额 ¥{{ money(history.avgAmount) }}</span>
            </div>
            <a-table
              v-if="historyRows.length > 0"
              :data="historyRows"
              :columns="historyColumns"
              :pagination="false"
              size="mini"
              :bordered="false"
            />
            <a-empty v-else description="暂无历史同类单据" />
          </div>

          <!-- 风险提示 -->
          <div class="tea-block">
            <div class="tea-block-title">风险提示</div>
            <div v-if="risks.length > 0" class="risk-list">
              <div v-for="(risk, index) in risks" :key="index" class="tea-risk" :class="riskClassOf(risk.level)">
                <div>
                  <div class="tea-risk-title">
                    <StatusTag kind="riskLevel" :value="risk.level" />
                    <span class="risk-code">{{ risk.code }}</span>
                  </div>
                  {{ risk.message }}
                </div>
              </div>
            </div>
            <a-empty v-else description="暂无风险提示" />
          </div>

          <!-- 建议意见 -->
          <div class="tea-block">
            <div class="tea-block-title">建议意见</div>
            <div v-if="suggestions.length > 0" class="suggestion-list">
              <div v-for="suggestion in suggestions" :key="suggestion.templateId" class="suggestion-item">
                <div class="suggestion-head">
                  <a-tag color="arcoblue" size="small">{{ suggestion.title }}</a-tag>
                  <StatusTag kind="approvalAction" :value="suggestion.action" />
                  <span class="tea-muted">匹配度 {{ Math.round((suggestion.score || 0) * 100) }}% · {{ suggestion.reason }}</span>
                </div>
                <div class="suggestion-content">{{ suggestion.content }}</div>
                <a-button type="text" size="mini" @click="fillOpinion(suggestion.content)">填入意见框</a-button>
              </div>
            </div>
            <a-empty v-else description="暂无推荐意见" />
          </div>

          <!-- 审批意见回复链（组件自包含，提交后局部刷新） -->
          <div class="tea-block">
            <OpinionThread
              ref="threadRef"
              :biz-type="summary.bizType"
              :biz-id="summary.bizId"
              :current-user-role="auth.role"
            />
          </div>
        </div>
      </template>

      <!-- 底部固定操作条 -->
      <template #footer>
        <div class="drawer-footer">
          <a-form ref="drawerFormRef" :model="drawerForm" layout="vertical">
            <a-form-item field="opinion" :rules="drawerOpinionRules" :show-colon="false">
              <a-textarea
                v-model="drawerForm.opinion"
                :max-length="500"
                show-word-limit
                :auto-size="{ minRows: 2, maxRows: 4 }"
                :disabled="!isActionable(currentApproval) || summaryLoading"
                placeholder="填写审批意见：驳回 / 退回 / 转交 / 加签 / 挂起 至少 5 个字"
              />
            </a-form-item>
          </a-form>
          <div class="footer-actions">
            <a-select
              v-model="drawerForm.assigneeId"
              placeholder="转交 / 加签审批人"
              size="small"
              style="width: 190px"
              allow-clear
              :options="employeeOptions"
            />
            <div class="footer-btns">
              <a-button
                type="primary"
                size="small"
                :loading="actionLoading === 'APPROVE'"
                :disabled="!isActionable(currentApproval) || Boolean(actionLoading) || summaryLoading"
                @click="drawerAct('APPROVE')"
              >
                通过
              </a-button>
              <a-button
                type="primary"
                status="danger"
                size="small"
                :loading="actionLoading === 'REJECT'"
                :disabled="!isActionable(currentApproval) || Boolean(actionLoading) || summaryLoading"
                @click="drawerAct('REJECT')"
              >
                驳回
              </a-button>
              <a-dropdown trigger="click" @select="(value) => drawerAct(value)">
                <a-button size="small" :disabled="!isActionable(currentApproval) || Boolean(actionLoading) || summaryLoading">
                  更多<icon-down />
                </a-button>
                <template #content>
                  <a-doption value="RETURN">退回补正</a-doption>
                  <a-doption value="TRANSFER">转交</a-doption>
                  <a-doption value="ADD_SIGN">加签</a-doption>
                  <a-doption value="HOLD">挂起</a-doption>
                  <a-doption value="RESUME">恢复</a-doption>
                  <a-doption value="COMMENT">仅留言</a-doption>
                </template>
              </a-dropdown>
              <a-button size="small" @click="drawerVisible = false">关闭</a-button>
            </div>
          </div>
        </div>
      </template>
    </a-drawer>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import StatusTag from '@/components/StatusTag.vue'
import OpinionThread from '@/components/OpinionThread.vue'
import { useAuthStore } from '@/stores/auth'
import { money, datetime } from '@/utils/format'
import { tagOf } from '@/utils/status'
import {
  listApprovals,
  getSummary,
  actApproval,
  batchApprove,
  getSla,
  urgeApproval,
  listEmployees,
} from '@/api/modules/approval'

/* =====================================================================
 * 审批待办工作台
 * - 统计卡数据来自 /employee/approvals/sla
 * - 列表支持 业务类型/节点/状态/关键字 过滤与分页
 * - 行级与抽屉内操作共用 submitAction → 成功后刷新列表 + 看板
 * - 写操作全部有 loading / disabled 防重复提交
 * ===================================================================== */

const auth = useAuthStore()

/* 动作语义标签与校验要求 */
const ACTION_LABELS = {
  APPROVE: '通过',
  REJECT: '驳回',
  RETURN: '退回补正',
  TRANSFER: '转交',
  ADD_SIGN: '加签',
  HOLD: '挂起',
  RESUME: '恢复',
  COMMENT: '仅留言',
}
/** 需要填写意见（≥5 字）的动作 */
const OPINION_REQUIRED_ACTIONS = ['REJECT', 'RETURN', 'TRANSFER', 'ADD_SIGN', 'HOLD']
/** 需要选择审批人的动作 */
const ASSIGNEE_REQUIRED_ACTIONS = ['TRANSFER', 'ADD_SIGN']
const PENDING_STATUSES = ['PENDING', 'HOLDING']

/* ---------- 列表与看板状态 ---------- */
const loading = ref(false)
const slaLoading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const selectedKeys = ref([])
const filters = reactive({ bizType: '', node: '', status: '', keyword: '' })
const sla = ref({
  pendingCount: 0,
  holdingCount: 0,
  dueSoonCount: 0,
  overdueCount: 0,
  decidedTodayCount: 0,
  decidedTodayApproved: 0,
  decidedTodayRejected: 0,
  avgHandleMinutes: 0,
  p95HandleMinutes: 0,
  updatedAt: '',
})
const employees = ref([])

/* ---------- 抽屉（审批摘要）状态 ---------- */
const drawerVisible = ref(false)
const summaryLoading = ref(false)
const summary = ref(null)
const currentApproval = ref(null)
const threadRef = ref(null)
const drawerFormRef = ref(null)
const drawerForm = reactive({ opinion: '', assigneeId: undefined })
/** 抽屉里最近一次点击的动作，决定意见是否必填（驱动 a-form 动态校验） */
const drawerPendingAction = ref('')
const actionLoading = ref('')

/* ---------- 批量审批状态 ---------- */
const batchVisible = ref(false)
const batchStep = ref(1)
const batchFormRef = ref(null)
const batchForm = reactive({ action: 'APPROVE', opinion: '' })
const batchSubmitting = ref(false)
const batchResult = ref(null)
/** 批量提交前的单号快照：提交后行已不在当前页，失败明细仍要显示单号 */
const submittedBizNos = ref({})

/* ---------- 行级动作弹窗状态 ---------- */
const actionModalVisible = ref(false)
const actionFormRef = ref(null)
const actionForm = reactive({ action: '', opinion: '', assigneeId: undefined })
const actionTarget = ref(null)
const actionSubmitting = ref(false)

/* ---------------------------------------------------------------------
 * 表格列与格式化
 * ------------------------------------------------------------------- */
const columns = [
  { title: '单号', dataIndex: 'bizNo', slotName: 'bizNo', width: 150, fixed: 'left' },
  { title: '类型', dataIndex: 'bizType', slotName: 'bizType', width: 76 },
  { title: '标题 / 事由', dataIndex: 'title', slotName: 'title', width: 250 },
  { title: '申请人', dataIndex: 'applicantName', slotName: 'applicant', width: 130 },
  { title: '金额（元）', dataIndex: 'amount', slotName: 'amount', width: 120, align: 'right' },
  { title: '节点', dataIndex: 'node', slotName: 'node', width: 104 },
  { title: '状态', dataIndex: 'status', slotName: 'status', width: 106 },
  { title: '等待时长', dataIndex: 'waitingHours', slotName: 'waiting', width: 130 },
  { title: '提交时间', dataIndex: 'submittedAt', slotName: 'submittedAt', width: 150 },
  { title: '操作', slotName: 'actions', width: 224, fixed: 'right' },
]

const historyColumns = [
  { title: '时间', dataIndex: 'date', width: 110 },
  { title: '单号', dataIndex: 'bizNo', width: 150 },
  { title: '金额（元）', dataIndex: 'amountText', width: 110, align: 'right' },
  { title: '结论', dataIndex: 'conclusion', width: 80 },
]

const paginationConfig = computed(() => ({
  current: page.value,
  pageSize: size.value,
  total: total.value,
  showTotal: true,
  showPageSize: true,
  showJumper: true,
  pageSizeOptions: [10, 20, 50],
}))

/** 超时行整行浅红底色（row-class 由 a-table 作用在 tr 上） */
function rowClass(record) {
  return record.overdue ? 'row-overdue' : ''
}

function isActionable(record) {
  return Boolean(record && PENDING_STATUSES.includes(record.status))
}

/** 分钟 -> 可读时长 */
function formatMinutes(minutes) {
  const value = Number(minutes || 0)
  if (value <= 0) return '-'
  if (value < 60) return `${value} 分钟`
  return `${(value / 60).toFixed(1)} 小时`
}

const avgHandleText = computed(() => formatMinutes(sla.value.avgHandleMinutes))
const p95HandleText = computed(() => formatMinutes(sla.value.p95HandleMinutes))

/* ---------------------------------------------------------------------
 * 摘要派生数据
 * ------------------------------------------------------------------- */
const violations = computed(() => (summary.value && summary.value.compliance && summary.value.compliance.violations) || [])
const budget = computed(() => (summary.value && summary.value.budget) || {})
const budgetPercent = computed(() => Math.min(Math.max(Number(budget.value.usageRatio || 0), 0), 1))
const budgetColor = computed(() => {
  if (budgetPercent.value >= 0.9) return '#f53f3f'
  if (budgetPercent.value >= 0.8) return '#ff7d00'
  return '#165DFF'
})
const risks = computed(() => {
  if (!summary.value) return []
  return summary.value.risks || summary.value.riskHints || []
})
const suggestions = computed(() => (summary.value && summary.value.suggestions) || [])
const history = computed(
  () =>
    (summary.value && summary.value.history) || {
      sameEmployeeLast90d: 0,
      rejectedLast90d: 0,
      avgAmount: '0.00',
      items: [],
    },
)
const historyRows = computed(() =>
  (history.value.items || []).map((item) => ({
    date: item.date,
    bizNo: item.bizNo,
    amountText: money(item.amount),
    conclusion: item.conclusion,
  })),
)

/** 风险等级 / 违规严重度 -> .tea-risk 颜色语义 */
function riskClassOf(level) {
  if (level === 'HIGH' || level === 'DENY') return 'is-danger'
  if (level === 'INFO') return 'is-info'
  return ''
}

/* ---------------------------------------------------------------------
 * 数据加载
 * ------------------------------------------------------------------- */
async function loadList(resetPage = false) {
  if (resetPage) page.value = 1
  loading.value = true
  try {
    const result = await listApprovals({
      page: page.value,
      size: size.value,
      bizType: filters.bizType || undefined,
      node: filters.node || undefined,
      status: filters.status || undefined,
      keyword: filters.keyword ? String(filters.keyword).trim() : undefined,
    })
    rows.value = (result && result.list) || []
    total.value = (result && result.total) || 0
  } catch (e) {
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function loadSla() {
  slaLoading.value = true
  try {
    const result = await getSla()
    if (result) sla.value = { ...sla.value, ...result }
  } catch (e) {
    // 看板失败不影响列表主流程
  } finally {
    slaLoading.value = false
  }
}

async function loadEmployees() {
  try {
    const result = await listEmployees({ page: 1, size: 50 })
    employees.value = (result && result.list) || []
  } catch (e) {
    employees.value = []
  }
}

const employeeOptions = computed(() =>
  employees.value.map((item) => ({
    label: `${item.name}（${item.deptName}）`,
    value: item.employeeId,
  })),
)

/** 列表 + 看板一起刷新 */
async function refreshAll() {
  await Promise.all([loadList(), loadSla()])
}

function reloadList(resetPage = false) {
  selectedKeys.value = []
  loadList(resetPage)
}

function resetFilters() {
  filters.bizType = ''
  filters.node = ''
  filters.status = ''
  filters.keyword = ''
  selectedKeys.value = []
  loadList(true)
}

function onPageChange(current) {
  page.value = current
  loadList()
}

function onPageSizeChange(pageSize) {
  size.value = pageSize
  page.value = 1
  loadList()
}

function onRowClick(record, event) {
  // 勾选列与操作列的点击不触发"打开摘要"
  const target = event && event.target
  if (target && target.closest && target.closest('.arco-checkbox')) return
  openSummary(record)
}

/* ---------------------------------------------------------------------
 * 摘要抽屉
 * ------------------------------------------------------------------- */
async function openSummary(record) {
  if (!record) return
  currentApproval.value = record
  drawerVisible.value = true
  summary.value = null
  summaryLoading.value = true
  drawerForm.opinion = ''
  drawerForm.assigneeId = undefined
  drawerPendingAction.value = ''
  try {
    summary.value = await getSummary(record.approvalId)
  } catch (e) {
    // 业务错误已统一提示
    drawerVisible.value = false
  } finally {
    summaryLoading.value = false
  }
}

function onDrawerClose() {
  currentApproval.value = null
  summary.value = null
  drawerForm.opinion = ''
  drawerForm.assigneeId = undefined
  drawerPendingAction.value = ''
  actionLoading.value = ''
}

function fillOpinion(content) {
  drawerForm.opinion = content || ''
  Message.info('已填入底部意见框')
}

/* 动态校验规则：只有"驳回/退回/转交/加签/挂起"才强制意见 ≥5 字 */
function rulesForAction(action) {
  if (!OPINION_REQUIRED_ACTIONS.includes(action)) return []
  return [
    { required: true, message: `请填写${ACTION_LABELS[action]}意见` },
    { minLength: 5, message: '意见不能少于 5 个字' },
  ]
}

const drawerOpinionRules = computed(() => rulesForAction(drawerPendingAction.value))
const batchOpinionRules = computed(() => rulesForAction(batchForm.action))
const actionOpinionRules = computed(() => rulesForAction(actionForm.action))
const requireAssignee = computed(() => ASSIGNEE_REQUIRED_ACTIONS.includes(actionForm.action))
const actionTitle = computed(() => `${ACTION_LABELS[actionForm.action] || '审批'}审批`)

/* ---------------------------------------------------------------------
 * 审批动作（行级 / 抽屉共用）
 * ------------------------------------------------------------------- */
/**
 * 提交单个审批动作
 * @param {object} record 审批行
 * @param {string} action 动作枚举
 * @param {string} opinionText 意见正文
 * @param {number|undefined} assigneeId 转交/加签对象
 * @param {boolean} fromDrawer 是否来自摘要抽屉（成功后关闭抽屉）
 */
async function submitAction(record, action, opinionText, assigneeId, fromDrawer) {
  if (!record || actionLoading.value) return false
  // 「仅留言」不改状态，但仍要求有正文，避免产生空意见
  if (action === 'COMMENT' && !(opinionText && opinionText.trim())) {
    Message.warning('请填写留言内容')
    return false
  }
  actionLoading.value = action
  try {
    const content = opinionText && opinionText.trim() ? opinionText.trim() : action === 'APPROVE' ? '同意' : ''
    const result = await actApproval(record.approvalId, {
      action,
      opinion: {
        content,
        // 驳回/退回类意见默认仅审批人可见，避免员工端看到内部判断依据
        visibility: action === 'APPROVE' || action === 'COMMENT' ? 'PUBLIC' : 'APPROVER_ONLY',
      },
      assigneeId: ASSIGNEE_REQUIRED_ACTIONS.includes(action) ? assigneeId : undefined,
    })
    const nextNode = result && result.nextNode
    Message.success(
      `${ACTION_LABELS[action] || '操作'}成功${nextNode ? `，已流转至「${tagOf('approvalNode', nextNode).label}」` : ''}`,
    )
    if (fromDrawer) {
      drawerVisible.value = false
    }
    drawerForm.opinion = ''
    drawerForm.assigneeId = undefined
    // 动作成功：刷新列表与统计；意见链由抽屉关闭后重建
    await refreshAll()
    await ensurePageValid()
    return true
  } catch (e) {
    // 业务错误已由 request.js 统一 toast；状态被抢占时刷新列表
    await refreshAll()
    return false
  } finally {
    actionLoading.value = ''
  }
}

/** 当前页处理完变成空页时自动回退一页 */
async function ensurePageValid() {
  if (rows.value.length === 0 && total.value > 0 && page.value > 1) {
    page.value -= 1
    await loadList()
  }
}

/** 行内快捷通过 */
async function quickApprove(record) {
  await submitAction(record, 'APPROVE', '同意', undefined, false)
}

/** 行内"更多"菜单 */
async function onRowMore(record, action) {
  if (action === 'URGE') {
    await urge(record)
    return
  }
  openActionModal(record, action)
}

async function urge(record) {
  if (actionLoading.value) return
  actionLoading.value = 'URGE'
  try {
    await urgeApproval(record.approvalId)
    Message.success('已发送催办通知')
    await loadSla()
  } catch (e) {
    // 4 小时内重复催办会返回 30022，已统一提示
  } finally {
    actionLoading.value = ''
  }
}

/* ---------------------------------------------------------------------
 * 行级动作弹窗
 * ------------------------------------------------------------------- */
function openActionModal(record, action) {
  actionTarget.value = record
  actionForm.action = action
  actionForm.opinion = ''
  actionForm.assigneeId = undefined
  actionModalVisible.value = true
}

function closeActionModal() {
  actionModalVisible.value = false
  actionTarget.value = null
  actionForm.action = ''
  actionForm.opinion = ''
  actionForm.assigneeId = undefined
}

/** a-modal 的 on-before-ok：校验通过并提交成功才关闭弹窗 */
async function submitActionModal() {
  if (!actionTarget.value) return false
  const errors = await actionFormRef.value.validate()
  if (errors && Object.keys(errors).length > 0) return false
  actionSubmitting.value = true
  try {
    const ok = await submitAction(
      actionTarget.value,
      actionForm.action,
      actionForm.opinion,
      actionForm.assigneeId,
      false,
    )
    if (ok) closeActionModal()
    return ok
  } finally {
    actionSubmitting.value = false
  }
}

/* ---------------------------------------------------------------------
 * 抽屉底部动作
 * ------------------------------------------------------------------- */
async function drawerAct(action) {
  if (!currentApproval.value || actionLoading.value) return
  // 状态与动作匹配校验（避免无意义请求）
  if (action === 'RESUME' && currentApproval.value.status !== 'HOLDING') {
    Message.warning('只有挂起中的节点才需要恢复')
    return
  }
  if (action === 'HOLD' && currentApproval.value.status !== 'PENDING') {
    Message.warning('只有待审批节点可以挂起')
    return
  }
  // 转交 / 加签必须先选人
  if (ASSIGNEE_REQUIRED_ACTIONS.includes(action) && !drawerForm.assigneeId) {
    Message.warning('请先在底部选择转交 / 加签的审批人')
    return
  }
  drawerPendingAction.value = action
  await nextTick()
  const errors = await drawerFormRef.value.validate()
  if (errors && Object.keys(errors).length > 0) return
  const ok = await submitAction(
    currentApproval.value,
    action,
    drawerForm.opinion,
    drawerForm.assigneeId,
    true,
  )
  // 提交成功后抽屉已关闭，列表与看板在 submitAction 内刷新，这里不再重复请求
  return ok
}

/* ---------------------------------------------------------------------
 * 批量审批
 * ------------------------------------------------------------------- */
const batchActionLabel = computed(() => ACTION_LABELS[batchForm.action] || '审批')
const selectedBizNos = computed(() => {
  const names = selectedKeys.value
    .map((key) => {
      const record = rows.value.find((item) => item.approvalId === key)
      return record ? record.bizNo : ''
    })
    .filter(Boolean)
  if (names.length === 0) return `${selectedKeys.value.length} 条单据`
  return names.length > 4 ? `${names.slice(0, 4).join('、')} 等` : names.join('、')
})
const failedResults = computed(() => {
  if (!batchResult.value || !batchResult.value.results) return []
  return batchResult.value.results.filter((item) => !item.ok)
})

function bizNoOf(approvalId) {
  if (submittedBizNos.value[approvalId]) return submittedBizNos.value[approvalId]
  const record = rows.value.find((item) => item.approvalId === approvalId)
  return record ? record.bizNo : `#${approvalId}`
}

function openBatchModal() {
  if (selectedKeys.value.length === 0) return
  batchStep.value = 1
  batchResult.value = null
  submittedBizNos.value = {}
  batchForm.action = 'APPROVE'
  batchForm.opinion = ''
  batchVisible.value = true
}

/** 第一步 -> 二次确认：先跑表单校验 */
async function goBatchConfirm() {
  const errors = await batchFormRef.value.validate()
  if (errors && Object.keys(errors).length > 0) return
  batchStep.value = 2
}

async function submitBatch() {
  if (batchSubmitting.value) return
  batchSubmitting.value = true
  // 记录单号快照，供失败明细展示（提交后成功行会从待办列表消失）
  const bizNos = {}
  selectedKeys.value.forEach((key) => {
    const record = rows.value.find((item) => item.approvalId === key)
    if (record) bizNos[key] = record.bizNo
  })
  submittedBizNos.value = bizNos
  try {
    const result = await batchApprove({
      ids: [...selectedKeys.value],
      action: batchForm.action,
      opinion: batchForm.opinion ? batchForm.opinion.trim() : '',
    })
    batchResult.value = result
    // 刷新列表与统计，并清空选择
    selectedKeys.value = []
    await refreshAll()
    await ensurePageValid()
    Message.success(
      `批量${batchActionLabel.value}完成：成功 ${result.success} 条，失败 ${result.failed} 条`,
    )
  } catch (e) {
    // 整体失败（如参数错误）已统一提示，停留在当前步骤供重试
  } finally {
    batchSubmitting.value = false
  }
}

function closeBatch() {
  batchVisible.value = false
  batchStep.value = 1
  batchResult.value = null
  submittedBizNos.value = {}
  batchForm.opinion = ''
  batchForm.action = 'APPROVE'
}

onMounted(() => {
  loadEmployees()
  refreshAll()
})
</script>

<style scoped lang="less">
/* ---------- 统计卡 ---------- */
.stat-cards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}

.stat-card {
  background: #fff;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 14px 16px;
  border-top: 2px solid var(--tea-primary);
}

.stat-card.is-danger {
  border-top-color: var(--tea-danger);
}

.stat-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.stat-label {
  font-size: 13px;
  color: var(--tea-text-3);
}

.stat-icon {
  font-size: 16px;
  color: var(--tea-primary);
}

.stat-icon.is-success {
  color: var(--tea-success);
}

.stat-icon.is-danger {
  color: var(--tea-danger);
}

.stat-value {
  margin: 6px 0 4px;
  font-size: 26px;
  font-weight: 600;
  line-height: 1.2;
  color: var(--tea-text-1);
}

.stat-card.is-danger .stat-value {
  color: var(--tea-danger);
}

.stat-extra {
  font-size: 12px;
  color: var(--tea-text-3);
}

/* ---------- 表格 ---------- */
.biz-no {
  color: var(--tea-primary);
  cursor: pointer;
}

.cell-title {
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-height: 1.5;
}

.cell-risks {
  margin-top: 2px;
  display: flex;
  gap: 2px;
  flex-wrap: wrap;
}

.cell-amount {
  font-weight: 600;
}

.cell-waiting {
  color: var(--tea-text-2);
}

.cell-waiting.is-overdue {
  color: var(--tea-danger);
  font-weight: 600;
}

.overdue-tag {
  margin-left: 4px;
}

.overdue-hours {
  font-size: 12px;
  line-height: 1.4;
}

.cell-time {
  font-size: 12px;
  color: var(--tea-text-2);
}

.act-btns {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-wrap: wrap;
}

.act-btns :deep(.arco-btn) {
  padding: 0 4px;
  font-size: 12px;
}

/* 超时行整行浅红底色 */
:deep(.arco-table-tr.row-overdue) > .arco-table-td {
  background: #fff1f0;
}

:deep(.arco-table-tr.row-overdue:hover) > .arco-table-td {
  background: #ffe8e6;
}

/* ---------- 弹窗 ---------- */
.modal-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
}

.batch-selected {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
}

.batch-confirm {
  margin-top: 12px;
}

.batch-result .result-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
}

.result-icon {
  font-size: 18px;
}

.result-icon.is-success {
  color: var(--tea-success);
}

.result-icon.is-warning {
  color: var(--tea-warning);
}

.result-fail-list {
  margin-top: 12px;
  max-height: 220px;
  overflow-y: auto;
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 8px 10px;
  background: #fafbfc;
}

.fail-item {
  display: flex;
  gap: 10px;
  padding: 4px 0;
  font-size: 12px;
  border-bottom: 1px dashed var(--tea-border);
}

.fail-item:last-child {
  border-bottom: none;
}

.fail-msg {
  color: var(--tea-danger);
}

.batch-tip {
  margin: 12px 0 0;
}

/* ---------- 抽屉 ---------- */
.drawer-title {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 15px;
  font-weight: 600;
}

.drawer-loading {
  display: flex;
  justify-content: center;
  padding: 80px 0;
}

.drawer-content {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-bottom: 12px;
}

.head-no {
  font-size: 12px;
  color: var(--tea-text-3);
}

.head-title {
  margin-top: 2px;
  font-size: 15px;
  font-weight: 600;
  line-height: 1.5;
}

.head-kv {
  margin-top: 12px;
  grid-template-columns: 76px 1fr;
}

.head-kv .amount {
  font-size: 16px;
  font-weight: 600;
  color: var(--tea-danger);
}

.overdue-text {
  margin-left: 8px;
  font-size: 12px;
  color: var(--tea-danger);
}

.compliance-head {
  margin-bottom: 10px;
}

.violation-list,
.risk-list,
.suggestion-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.history-head {
  margin-bottom: 8px;
}

.risk-code {
  margin-left: 6px;
  font-size: 12px;
  opacity: 0.75;
}

.budget-head {
  margin-bottom: 10px;
}

.budget-foot {
  margin-top: 6px;
  font-size: 12px;
}

.warn-text {
  color: var(--tea-danger);
}

.suggestion-item {
  border: 1px solid var(--tea-border);
  border-radius: var(--tea-radius);
  padding: 8px 10px;
  background: #fafbfc;
}

.suggestion-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--tea-text-3);
}

.suggestion-content {
  margin: 6px 0 4px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--tea-text-2);
}

/* 底部固定操作条 */
.drawer-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 4px 0;
}

.drawer-footer :deep(.arco-form-item) {
  margin-bottom: 0;
}

.footer-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.footer-btns {
  display: flex;
  align-items: center;
  gap: 8px;
}

@media (max-width: 1280px) {
  .stat-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>