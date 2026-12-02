package com.tea.agent.module.approval;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.entity.ApprovalItem;
import com.tea.agent.entity.ApprovalOpinion;
import com.tea.agent.entity.ApprovalRule;
import com.tea.agent.entity.Employee;
import com.tea.agent.entity.ExpenseItem;
import com.tea.agent.entity.ExpenseReport;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.ApprovalItemMapper;
import com.tea.agent.mapper.ApprovalOpinionMapper;
import com.tea.agent.mapper.EmployeeMapper;
import com.tea.agent.mapper.ExpenseItemMapper;
import com.tea.agent.mapper.ExpenseReportMapper;
import com.tea.agent.mapper.TripRequestMapper;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 审批流：建节点 → 自动规则判定 → 逐节点推进 → 落业务状态 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalFlowService {

    private final ApprovalItemMapper itemMapper;
    private final ApprovalOpinionMapper opinionMapper;
    private final EmployeeMapper employeeMapper;
    private final TripRequestMapper tripMapper;
    private final ExpenseReportMapper reportMapper;
    private final ExpenseItemMapper expenseItemMapper;
    private final ApprovalRuleService ruleService;
    private final EventBus eventBus;

    @Transactional
    public ApprovalItem start(String bizType, Long bizId, String bizNo, Long employeeId,
                              BigDecimal amount, Map<String, Object> check, String cityLevel) {
        Employee applicant = employeeMapper.selectById(employeeId);
        Long approverId = findApprover(applicant);

        ApprovalItem item = new ApprovalItem();
        item.setTenantId(UserContext.tenantId());
        item.setBizType(bizType);
        item.setBizId(bizId);
        item.setBizNo(bizNo);
        item.setNode("MANAGER");
        item.setAssigneeId(approverId);
        item.setStatus("PENDING");
        item.setSlaDueAt(LocalDateTime.now().plusHours(8));
        item.setVersion(0);
        item.setSummaryJson(Json.write(check == null ? Map.of() : check));

        ApprovalRule rule = ruleService.evaluate(context(applicant, amount, check, cityLevel, bizType));
        if (rule != null) {
            item.setAutoDecided(true);
            item.setRuleId(rule.getId());
            item.setRuleVersion(rule.getVersion());
            item.setDecidedAt(LocalDateTime.now());
            if ("AUTO_REJECT".equals(rule.getAction())) {
                item.setStatus("AUTO_REJECTED");
            } else {
                item.setStatus("AUTO_APPROVED");
            }
        }
        itemMapper.insert(item);

        if (rule != null) {
            finalizeBiz(item, "AUTO_REJECT".equals(rule.getAction()) ? "REJECT" : "APPROVE");
            eventBus.publish(EventBus.EventTypes.APPROVAL_AUTO_DECIDED,
                    Map.of("approvalId", item.getId(), "ruleId", rule.getId(),
                            "ruleVersion", rule.getVersion(), "action", rule.getAction()));
        }
        return item;
    }

    private Map<String, Object> context(Employee applicant, BigDecimal amount, Map<String, Object> check,
                                        String cityLevel, String bizType) {
        LinkedHashMap<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("amount", amount == null ? Money.ZERO : Money.of(amount));
        ctx.put("policyResult", check == null ? "PASS" : String.valueOf(check.getOrDefault("result", "PASS")));
        ctx.put("cityLevel", cityLevel == null ? "OTHER" : cityLevel);
        ctx.put("tripType", "DOMESTIC");
        ctx.put("bizType", bizType);
        ctx.put("deptId", applicant == null ? null : applicant.getDeptId());
        ctx.put("level", applicant == null ? null : applicant.getLevel());
        ctx.put("duplicateInvoice", false);
        ctx.put("budgetRemaining", new BigDecimal("20000.00"));
        return ctx;
    }

    /** 经理通过后，金额 > 5000 或合规非 PASS 时追加财务节点 */
    public ApprovalItem nextNodeIfNeeded(ApprovalItem current, BigDecimal amount, Map<String, Object> check) {
        if (!"MANAGER".equals(current.getNode())) {
            return null;
        }
        boolean needFinance = Money.gt(amount, new BigDecimal("5000.00"))
                || (check != null && !"PASS".equals(String.valueOf(check.get("result"))));
        if (!needFinance) {
            return null;
        }
        ApprovalItem finance = new ApprovalItem();
        finance.setTenantId(current.getTenantId());
        finance.setBizType(current.getBizType());
        finance.setBizId(current.getBizId());
        finance.setBizNo(current.getBizNo());
        finance.setNode("FINANCE");
        finance.setAssigneeId(findFinance(current.getTenantId()));
        finance.setStatus("PENDING");
        finance.setSlaDueAt(LocalDateTime.now().plusHours(4));
        finance.setVersion(0);
        finance.setSummaryJson(current.getSummaryJson());
        itemMapper.insert(finance);
        return finance;
    }

    public void finalizeBiz(ApprovalItem item, String action) {
        if ("TRIP".equals(item.getBizType())) {
            TripRequest t = tripMapper.selectById(item.getBizId());
            if (t == null) {
                return;
            }
            if ("APPROVE".equals(action)) {
                t.setStatus("APPROVED");
                tripMapper.updateById(t);
                eventBus.publish(EventBus.EventTypes.TRIP_APPROVED,
                        Map.of("tripId", t.getId(), "tripNo", t.getTripNo()));
            } else {
                t.setStatus("DRAFT");
                tripMapper.updateById(t);
            }
        } else if ("EXPENSE".equals(item.getBizType())) {
            ExpenseReport r = reportMapper.selectById(item.getBizId());
            if (r == null) {
                return;
            }
            r.setStatus("APPROVE".equals(action) ? "APPROVED" : "RETURNED");
            r.setApprovedAt("APPROVE".equals(action) ? LocalDateTime.now() : null);
            reportMapper.updateById(r);
        }
    }

    public List<Map<String, Object>> itemsOf(String bizType, Long bizId) {
        return itemMapper.selectList(Wrappers.<ApprovalItem>lambdaQuery()
                        .eq(ApprovalItem::getBizType, bizType).eq(ApprovalItem::getBizId, bizId)
                        .orderByAsc(ApprovalItem::getCreatedAt))
                .stream().map(this::itemView).toList();
    }

    /** 取消业务时关闭未处理节点 */
    public void closeOf(String bizType, Long bizId) {
        List<ApprovalItem> pending = itemMapper.selectList(Wrappers.<ApprovalItem>lambdaQuery()
                .eq(ApprovalItem::getBizType, bizType).eq(ApprovalItem::getBizId, bizId)
                .eq(ApprovalItem::getStatus, "PENDING"));
        for (ApprovalItem i : pending) {
            i.setStatus("CANCELLED");
            i.setDecidedAt(LocalDateTime.now());
            itemMapper.updateById(i);
        }
    }

    /** 待办：指派给我 + 我在代理期内可代办的 */
    public List<ApprovalItem> pendingOf(Long userId) {
        List<ApprovalItem> mine = itemMapper.selectList(Wrappers.<ApprovalItem>lambdaQuery()
                .eq(ApprovalItem::getAssigneeId, userId).eq(ApprovalItem::getStatus, "PENDING")
                .orderByAsc(ApprovalItem::getSlaDueAt));
        List<ApprovalItem> delegated = itemMapper.selectList(Wrappers.<ApprovalItem>lambdaQuery()
                .eq(ApprovalItem::getStatus, "PENDING").ne(ApprovalItem::getAssigneeId, userId));
        List<ApprovalItem> out = new ArrayList<>(mine);
        for (ApprovalItem i : delegated) {
            if (i.getDelegationId() != null) {
                out.add(i);
            }
        }
        return out;
    }

    public Map<String, Object> summary(Long approvalId) {
        ApprovalItem item = itemMapper.selectById(approvalId);
        if (item == null) {
            throw BizException.param("审批单不存在");
        }
        Long employeeId;
        String bizNo = item.getBizNo();
        BigDecimal total = Money.ZERO;
        String currency = "CNY";
        Map<String, Object> compliance = Json.read(item.getSummaryJson(), new TypeReference<>() {
        });
        List<Map<String, Object>> breakdown = new ArrayList<>();
        Employee applicant;

        if ("TRIP".equals(item.getBizType())) {
            TripRequest t = tripMapper.selectById(item.getBizId());
            if (t == null) {
                throw BizException.param("差旅申请不存在");
            }
            employeeId = t.getEmployeeId();
            total = t.getTotalAmount() == null ? t.getBudgetAmount() : t.getTotalAmount();
            currency = t.getCurrency();
            breakdown.add(D.map("category", "TRIP_BUDGET", "amount", Money.str(total)));
        } else {
            ExpenseReport r = reportMapper.selectById(item.getBizId());
            if (r == null) {
                throw BizException.param("报销单不存在");
            }
            employeeId = r.getEmployeeId();
            total = r.getTotalAmount();
            currency = r.getCurrency();
            List<ExpenseItem> items = expenseItemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                    .eq(ExpenseItem::getReportId, r.getId()));
            items.forEach(i -> breakdown.add(D.map("category", i.getCategory(), "amount", Money.str(i.getAmount()))));
        }
        applicant = employeeMapper.selectById(employeeId);

        List<ApprovalOpinion> opinions = opinionMapper.selectList(Wrappers.<ApprovalOpinion>lambdaQuery()
                .eq(ApprovalOpinion::getBizType, item.getBizType()).eq(ApprovalOpinion::getBizId, item.getBizId())
                .isNull(ApprovalOpinion::getDeletedAt).orderByDesc(ApprovalOpinion::getCreatedAt));

        List<Map<String, Object>> risks = new ArrayList<>();
        if (compliance != null && "OVER_LIMIT".equals(compliance.get("result"))) {
            risks.add(D.map("level", "HIGH", "code", "OVER_LIMIT", "message", "存在超标项，驳回概率高"));
        }
        if (compliance != null && "NEED_APPROVAL".equals(compliance.get("result"))) {
            risks.add(D.map("level", "MEDIUM", "code", "NEED_APPROVAL", "message", "需特批"));
        }

        Map<String, Object> data = D.map(
                "approvalId", item.getId(), "bizType", item.getBizType(), "bizId", item.getBizId(), "bizNo", bizNo,
                "applicant", applicant == null ? null : D.map("employeeId", applicant.getId(), "name", applicant.getName(),
                        "deptId", applicant.getDeptId(), "level", applicant.getLevel()),
                "amount", D.map("total", Money.str(total), "currency", currency, "breakdown", breakdown),
                "compliance", compliance == null ? Map.of() : compliance,
                "riskHints", risks,
                "history", D.map("sameEmployeeLast90d", 0, "rejectedLast90d", 0, "avgAmount", "0.00"),
                "opinions", D.map("total", opinions.size(), "unread", 0,
                        "latest", opinions.isEmpty() ? null : D.map("authorName", opinions.get(0).getAuthorName(),
                                "content", opinions.get(0).getContent())),
                "actions", List.of(D.map("action", "APPROVE", "enabled", "PENDING".equals(item.getStatus())),
                        D.map("action", "REJECT", "enabled", "PENDING".equals(item.getStatus()))),
                "status", item.getStatus(), "node", item.getNode(),
                "slaDueAt", item.getSlaDueAt());
        return data;
    }

    public Map<String, Object> itemView(ApprovalItem i) {
        return D.map("approvalId", i.getId(), "bizType", i.getBizType(), "bizId", i.getBizId(), "bizNo", i.getBizNo(),
                "node", i.getNode(), "assigneeId", i.getAssigneeId(), "status", i.getStatus(),
                "autoDecided", i.getAutoDecided(), "ruleId", i.getRuleId(),
                "onBehalfOf", i.getOnBehalfOf(), "slaDueAt", i.getSlaDueAt(),
                "decidedAt", i.getDecidedAt(), "createdAt", i.getCreatedAt());
    }

    private Long findApprover(Employee applicant) {
        List<Employee> approvers = employeeMapper.selectList(Wrappers.<Employee>lambdaQuery()
                .eq(Employee::getRole, "APPROVER").eq(Employee::getStatus, 1));
        if (!approvers.isEmpty()) {
            return approvers.get(0).getId();
        }
        return applicant == null ? UserContext.userId() : applicant.getId();
    }

    private Long findFinance(Long tenantId) {
        List<Employee> fins = employeeMapper.selectList(Wrappers.<Employee>lambdaQuery()
                .eq(Employee::getRole, "FINANCE").eq(Employee::getStatus, 1));
        return fins.isEmpty() ? UserContext.userId() : fins.get(0).getId();
    }
}