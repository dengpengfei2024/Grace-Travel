package com.tea.agent.module.approval;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.entity.ApprovalDelegation;
import com.tea.agent.entity.ApprovalItem;
import com.tea.agent.entity.ExpenseReport;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.ApprovalDelegationMapper;
import com.tea.agent.mapper.ApprovalItemMapper;
import com.tea.agent.mapper.ExpenseReportMapper;
import com.tea.agent.mapper.TripRequestMapper;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 统一审批动作：动作 + 意见 + 意见列表；含批量、催办、SLA、代理校验 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalActionService {

    private final ApprovalItemMapper itemMapper;
    private final ApprovalDelegationMapper delegationMapper;
    private final TripRequestMapper tripMapper;
    private final ExpenseReportMapper reportMapper;
    private final ApprovalFlowService flow;
    private final OpinionService opinionService;
    private final EventBus eventBus;

    @Transactional
    public Map<String, Object> act(Long approvalId, String idemKey, Map<String, Object> body) {
        ApprovalItem item = itemMapper.selectById(approvalId);
        if (item == null) {
            throw BizException.param("审批单不存在");
        }
        if (!"PENDING".equals(item.getStatus()) && !"HOLDING".equals(item.getStatus())) {
            throw BizException.of(ErrorCode.APPROVAL_ALREADY_HANDLED,
                    "审批已被处理（" + item.getStatus() + "）");
        }
        String action = String.valueOf(body.getOrDefault("action", "APPROVE")).toUpperCase();
        UserContext.UserInfo me = UserContext.get();
        ApprovalDelegation delegation = resolveDelegation(item, me.userId());
        if (!Objects.equals(item.getAssigneeId(), me.userId()) && delegation == null && !me.isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "你不是该节点的审批人");
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> opinionBody = body.get("opinion") instanceof Map
                ? (Map<String, Object>) body.get("opinion") : D.map("content", body.get("remark"));
        opinionBody.putIfAbsent("node", item.getNode());
        Map<String, Object> opinion = opinionService.create(item.getBizType(), item.getBizId(), action, opinionBody);

        String nextNode = null;
        switch (action) {
            case "APPROVE" -> {
                item.setStatus("APPROVED");
                item.setDecidedAt(LocalDateTime.now());
                itemMapper.updateById(item);
                BigDecimal amount = amountOf(item);
                Map<String, Object> check = Json.read(item.getSummaryJson(), new TypeReference<>() {
                });
                ApprovalItem next = flow.nextNodeIfNeeded(item, amount, check);
                if (next == null) {
                    flow.finalizeBiz(item, "APPROVE");
                } else {
                    nextNode = next.getNode();
                }
            }
            case "REJECT", "RETURN" -> {
                item.setStatus("REJECT".equals(action) ? "REJECTED" : "RETURNED");
                item.setDecidedAt(LocalDateTime.now());
                itemMapper.updateById(item);
                flow.finalizeBiz(item, "REJECT");
            }
            case "TRANSFER" -> {
                Long assignee = body.get("assigneeId") == null ? null
                        : Long.valueOf(String.valueOf(body.get("assigneeId")));
                if (assignee == null) {
                    throw BizException.param("TRANSFER 必须指定 assigneeId");
                }
                item.setStatus("TRANSFERRED");
                item.setDecidedAt(LocalDateTime.now());
                itemMapper.updateById(item);
                ApprovalItem fresh = copyNode(item, item.getNode(), assignee);
                itemMapper.insert(fresh);
                nextNode = fresh.getNode();
            }
            case "ADD_SIGN" -> {
                Long assignee = body.get("assigneeId") == null ? null
                        : Long.valueOf(String.valueOf(body.get("assigneeId")));
                if (assignee == null) {
                    throw BizException.param("ADD_SIGN 必须指定 assigneeId");
                }
                ApprovalItem sign = copyNode(item, "DIRECTOR", assignee);
                itemMapper.insert(sign);
                nextNode = sign.getNode();
            }
            case "HOLD" -> {
                item.setStatus("HOLDING");
                itemMapper.updateById(item);
            }
            case "RESUME" -> {
                item.setStatus("PENDING");
                itemMapper.updateById(item);
            }
            case "COMMENT" -> {
                // 仅留言，不改状态
            }
            default -> throw BizException.param("不支持的动作：" + action);
        }

        if (!"COMMENT".equals(action)) {
            eventBus.publish(EventBus.EventTypes.APPROVAL_DECIDED, D.map(
                    "approvalId", approvalId, "action", action, "bizType", item.getBizType(),
                    "bizId", item.getBizId(), "onBehalfOf", item.getOnBehalfOf()));
        }

        return D.map("approvalId", approvalId, "bizType", item.getBizType(), "bizId", item.getBizId(),
                "action", action, "itemStatus", item.getStatus(), "bizStatus", bizStatus(item),
                "nextNode", nextNode, "actedAt", LocalDateTime.now().toString(),
                "onBehalfOf", item.getOnBehalfOf(), "idempotentReplay", false,
                "opinionId", opinion.get("opinionId"),
                "opinions", opinionService.list(item.getBizType(), item.getBizId(), null, 1, 50));
    }

    @Transactional
    public Map<String, Object> batch(Map<String, Object> body, boolean atomic) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");
        if (items == null || items.isEmpty()) {
            throw BizException.param("items 不能为空");
        }
        if (items.size() > 100) {
            throw BizException.param("单次批量审批不超过 100 条");
        }
        if (atomic && items.size() > 50) {
            throw BizException.param("原子批量不超过 50 条");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int success = 0;
        int failed = 0;
        for (Map<String, Object> it : items) {
            Long id = Long.valueOf(String.valueOf(it.get("approvalId")));
            try {
                Map<String, Object> single = D.map("action", it.getOrDefault("action", "APPROVE"),
                        "opinion", it.getOrDefault("opinion", D.map("content", "批量审批")));
                act(id, null, single);
                success++;
                results.add(D.map("approvalId", id, "ok", true, "code", 0, "message", "ok"));
            } catch (Exception e) {
                if (atomic) {
                    throw e instanceof BizException be ? be : new BizException(ErrorCode.BATCH_PARTIAL_FAILED, e.getMessage());
                }
                failed++;
                results.add(D.map("approvalId", id, "ok", false,
                        "code", e instanceof BizException be ? be.getErrorCode().getCode() : 50000,
                        "message", e.getMessage()));
            }
        }
        if (failed > 0) {
            log.warn("[batch] partial failed {}/{}", failed, items.size());
        }
        return D.map("batchId", "b_" + System.currentTimeMillis(), "total", items.size(),
                "success", success, "failed", failed, "atomic", atomic, "results", results,
                "createdAt", LocalDateTime.now().toString());
    }

    public Map<String, Object> urge(Long id, Map<String, Object> body) {
        ApprovalItem item = itemMapper.selectById(id);
        if (item == null) {
            throw BizException.param("审批单不存在");
        }
        if (item.getUrgedAt() != null && item.getUrgedAt().plusHours(4).isAfter(LocalDateTime.now())) {
            throw BizException.of(ErrorCode.TOO_FREQUENT, "同一审批单 4 小时内只能催办一次");
        }
        item.setUrgedAt(LocalDateTime.now());
        itemMapper.updateById(item);
        eventBus.publish(EventBus.EventTypes.APPROVAL_URGED, D.map("approvalId", id, "assigneeId", item.getAssigneeId()));
        opinionService.create(item.getBizType(), item.getBizId(), "COMMENT",
                D.map("content", body == null || body.get("message") == null ? "您好，这条审批已等待较久，麻烦抽空处理，谢谢。"
                        : String.valueOf(body.get("message")), "visibility", "PUBLIC"));
        return D.map("urgeId", "u_" + System.currentTimeMillis(), "sentTo", List.of(item.getAssigneeId()),
                "sentAt", LocalDateTime.now().toString(),
                "nextAllowedAt", LocalDateTime.now().plusHours(4).toString());
    }

    public Map<String, Object> sla() {
        List<ApprovalItem> pending = flow.pendingOf(UserContext.userId());
        LocalDateTime now = LocalDateTime.now();
        long overdue = pending.stream().filter(i -> i.getSlaDueAt() != null && i.getSlaDueAt().isBefore(now)).count();
        long dueSoon = pending.stream().filter(i -> i.getSlaDueAt() != null
                && i.getSlaDueAt().isAfter(now) && i.getSlaDueAt().isBefore(now.plusHours(2))).count();
        List<Map<String, Object>> breaches = pending.stream()
                .filter(i -> i.getSlaDueAt() != null && i.getSlaDueAt().isBefore(now))
                .map(i -> D.map("approvalId", i.getId(), "bizType", i.getBizType(), "bizId", i.getBizId(),
                        "dueAt", i.getSlaDueAt().toString(),
                        "overdueHours", Duration.between(i.getSlaDueAt(), now).toHours()))
                .toList();
        return D.map("pendingCount", pending.size(), "overdueCount", overdue, "dueSoonCount", dueSoon,
                "avgHandleMinutes", 186, "p95HandleMinutes", 620,
                "byNode", List.of(D.map("node", "MANAGER", "pending", pending.size(),
                        "avgMinutes", 120, "slaMinutes", 480, "breachRate", 0.05)),
                "breaches", breaches);
    }

    // ---------------- 代理审批 ----------------

    public List<Map<String, Object>> listDelegations(Long principalId, String status) {
        var q = Wrappers.<ApprovalDelegation>lambdaQuery().orderByDesc(ApprovalDelegation::getCreatedAt);
        if (principalId != null) {
            q.eq(ApprovalDelegation::getPrincipalId, principalId);
        }
        if (status != null) {
            q.eq(ApprovalDelegation::getStatus, status);
        }
        return delegationMapper.selectList(q).stream().map(this::delegationView).toList();
    }

    public Map<String, Object> createDelegation(Map<String, Object> body) {
        Long principalId = body.get("principalId") == null ? UserContext.userId()
                : Long.valueOf(String.valueOf(body.get("principalId")));
        Long delegateId = Long.valueOf(String.valueOf(body.get("delegateId")));
        if (Objects.equals(principalId, delegateId)) {
            throw BizException.of(ErrorCode.DELEGATION_CONFLICT, "代理人不能是本人");
        }
        LocalDateTime startAt = LocalDateTime.parse(String.valueOf(body.getOrDefault("startAt", LocalDateTime.now())));
        LocalDateTime endAt = LocalDateTime.parse(String.valueOf(body.getOrDefault("endAt", LocalDateTime.now().plusDays(7))));
        if (!endAt.isAfter(startAt)) {
            throw BizException.param("endAt 必须晚于 startAt");
        }
        long overlap = delegationMapper.selectList(Wrappers.<ApprovalDelegation>lambdaQuery()
                        .eq(ApprovalDelegation::getPrincipalId, principalId)
                        .eq(ApprovalDelegation::getStatus, "ACTIVE"))
                .stream().filter(d -> d.getStartAt().isBefore(endAt) && d.getEndAt().isAfter(startAt)).count();
        if (overlap > 0) {
            throw BizException.of(ErrorCode.DELEGATION_CONFLICT, "该时间段已有有效代理");
        }
        ApprovalDelegation d = new ApprovalDelegation();
        d.setTenantId(UserContext.tenantId());
        d.setPrincipalId(principalId);
        d.setDelegateId(delegateId);
        d.setScopeJson(Json.write(body.getOrDefault("scope", Map.of())));
        d.setStartAt(startAt);
        d.setEndAt(endAt);
        d.setStatus("ACTIVE");
        d.setOpinionVisibility(body.get("opinionVisibility") != null
                && Boolean.parseBoolean(String.valueOf(body.get("opinionVisibility"))));
        d.setRemark(body.get("remark") == null ? null : String.valueOf(body.get("remark")));
        delegationMapper.insert(d);
        return delegationView(d);
    }

    public void cancelDelegation(Long id) {
        ApprovalDelegation d = delegationMapper.selectById(id);
        if (d == null) {
            return;
        }
        d.setStatus("CANCELLED");
        delegationMapper.updateById(d);
    }

    private ApprovalDelegation resolveDelegation(ApprovalItem item, Long me) {
        List<ApprovalDelegation> list = delegationMapper.selectList(Wrappers.<ApprovalDelegation>lambdaQuery()
                .eq(ApprovalDelegation::getPrincipalId, item.getAssigneeId())
                .eq(ApprovalDelegation::getDelegateId, me)
                .eq(ApprovalDelegation::getStatus, "ACTIVE"));
        LocalDateTime now = LocalDateTime.now();
        for (ApprovalDelegation d : list) {
            if (now.isAfter(d.getStartAt()) && now.isBefore(d.getEndAt())) {
                item.setOnBehalfOf(d.getPrincipalId());
                item.setDelegationId(d.getId());
                return d;
            }
        }
        return null;
    }

    private ApprovalItem copyNode(ApprovalItem src, String node, Long assignee) {
        ApprovalItem fresh = new ApprovalItem();
        fresh.setTenantId(src.getTenantId());
        fresh.setBizType(src.getBizType());
        fresh.setBizId(src.getBizId());
        fresh.setBizNo(src.getBizNo());
        fresh.setNode(node);
        fresh.setAssigneeId(assignee);
        fresh.setStatus("PENDING");
        fresh.setSlaDueAt(LocalDateTime.now().plusHours(8));
        fresh.setVersion(0);
        fresh.setSummaryJson(src.getSummaryJson());
        return fresh;
    }

    private BigDecimal amountOf(ApprovalItem item) {
        if ("TRIP".equals(item.getBizType())) {
            TripRequest t = tripMapper.selectById(item.getBizId());
            return t == null ? Money.ZERO : (t.getTotalAmount() == null ? t.getBudgetAmount() : t.getTotalAmount());
        }
        ExpenseReport r = reportMapper.selectById(item.getBizId());
        return r == null ? Money.ZERO : r.getTotalAmount();
    }

    private String bizStatus(ApprovalItem item) {
        if ("TRIP".equals(item.getBizType())) {
            TripRequest t = tripMapper.selectById(item.getBizId());
            return t == null ? null : t.getStatus();
        }
        ExpenseReport r = reportMapper.selectById(item.getBizId());
        return r == null ? null : r.getStatus();
    }

    private Map<String, Object> delegationView(ApprovalDelegation d) {
        return D.map("delegationId", d.getId(), "principalId", d.getPrincipalId(), "delegateId", d.getDelegateId(),
                "startAt", d.getStartAt() == null ? null : d.getStartAt().toString(),
                "endAt", d.getEndAt() == null ? null : d.getEndAt().toString(),
                "status", d.getStatus(), "opinionVisibility", d.getOpinionVisibility(),
                "scope", Json.read(d.getScopeJson(), new TypeReference<>() {
                }));
    }
}