package com.tea.agent.module.approval;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.entity.ApprovalRule;
import com.tea.agent.mapper.ApprovalRuleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 自动审批规则：只做确定性判定（金额/合规结果/城市/预算/发票查重），LLM 不参与。
 * 命中即执行并记录 ruleId + version + 判定依据快照，可回放。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalRuleService {

    private final ApprovalRuleMapper ruleMapper;

    public List<Map<String, Object>> list(String keyword, Boolean enabled) {
        var q = Wrappers.<ApprovalRule>lambdaQuery().orderByAsc(ApprovalRule::getPriority);
        if (keyword != null && !keyword.isBlank()) {
            q.like(ApprovalRule::getName, keyword);
        }
        if (enabled != null) {
            q.eq(ApprovalRule::getEnabled, enabled);
        }
        return ruleMapper.selectList(q).stream().map(this::view).toList();
    }

    public Map<String, Object> create(Map<String, Object> body) {
        ApprovalRule r = new ApprovalRule();
        r.setTenantId(1L);
        r.setName(String.valueOf(body.getOrDefault("name", "未命名规则")));
        r.setPriority(intOf(body.get("priority"), 100));
        r.setScopeJson(Json.write(body.get("scope") == null ? Map.of() : body.get("scope")));
        r.setConditionJson(Json.write(body.get("condition") == null ? Map.of() : body.get("condition")));
        r.setAction(String.valueOf(body.getOrDefault("action", "AUTO_APPROVE")));
        r.setTargetNode(body.get("targetNode") == null ? null : String.valueOf(body.get("targetNode")));
        r.setVersion(1);
        r.setEnabled(body.get("enabled") == null || Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        r.setHitCount(0);
        checkConflict(r, null);
        ruleMapper.insert(r);
        return view(r);
    }

    public Map<String, Object> update(Long id, Map<String, Object> body) {
        ApprovalRule r = ruleMapper.selectById(id);
        if (r == null) {
            throw BizException.param("规则不存在");
        }
        if (body.get("name") != null) {
            r.setName(String.valueOf(body.get("name")));
        }
        if (body.get("priority") != null) {
            r.setPriority(intOf(body.get("priority"), r.getPriority()));
        }
        if (body.get("condition") != null) {
            r.setConditionJson(Json.write(body.get("condition")));
        }
        if (body.get("scope") != null) {
            r.setScopeJson(Json.write(body.get("scope")));
        }
        if (body.get("action") != null) {
            r.setAction(String.valueOf(body.get("action")));
        }
        if (body.get("enabled") != null) {
            r.setEnabled(Boolean.parseBoolean(String.valueOf(body.get("enabled"))));
        }
        r.setVersion(r.getVersion() == null ? 1 : r.getVersion() + 1);
        checkConflict(r, id);
        ruleMapper.updateById(r);
        return view(r);
    }

    public void delete(Long id) {
        ApprovalRule r = ruleMapper.selectById(id);
        if (r == null) {
            return;
        }
        r.setEnabled(false);
        ruleMapper.updateById(r);
    }

    private void checkConflict(ApprovalRule candidate, Long selfId) {
        List<ApprovalRule> all = ruleMapper.selectList(Wrappers.<ApprovalRule>lambdaQuery()
                .eq(ApprovalRule::getEnabled, true));
        for (ApprovalRule r : all) {
            if (selfId != null && selfId.equals(r.getId())) {
                continue;
            }
            if (r.getPriority().equals(candidate.getPriority())
                    && r.getConditionJson().equals(candidate.getConditionJson())
                    && !r.getAction().equals(candidate.getAction())) {
                throw BizException.of(ErrorCode.AUTO_RULE_CONFLICT,
                        "规则冲突：与规则「" + r.getName() + "」同优先级同条件但动作不同");
            }
        }
    }

    public Map<String, Object> dryRun(Long id, int sampleSize) {
        ApprovalRule r = ruleMapper.selectById(id);
        if (r == null) {
            throw BizException.param("规则不存在");
        }
        // demo：用构造样本回放，不查历史单据
        List<Map<String, Object>> samples = new ArrayList<>();
        int matched = 0;
        int total = Math.max(sampleSize, 1);
        for (int i = 0; i < total; i++) {
            Map<String, Object> ctx = Map.of(
                    "amount", new BigDecimal(800 + i * 300),
                    "policyResult", "PASS",
                    "cityLevel", i % 2 == 0 ? "TIER_2" : "TIER_1",
                    "tripType", "DOMESTIC",
                    "deptId", 10L,
                    "level", "P6",
                    "duplicateInvoice", false,
                    "budgetRemaining", new BigDecimal("20000"));
            if (matches(r, ctx)) {
                matched++;
                if (samples.size() < 5) {
                    samples.add(D.map("tripNo", "TR-DRY-" + i, "amount", ctx.get("amount"),
                            "matchedOn", r.getConditionJson()));
                }
            }
        }
        return D.map("sampleSize", total, "matched", matched,
                "wouldApprove", "AUTO_APPROVE".equals(r.getAction()) ? matched : 0,
                "samples", samples, "falsePositiveHints", List.of());
    }

    public Map<String, Object> hits(Long id) {
        ApprovalRule r = ruleMapper.selectById(id);
        if (r == null) {
            throw BizException.param("规则不存在");
        }
        return D.map("ruleId", id, "hitCount", r.getHitCount() == null ? 0 : r.getHitCount(), "items", List.of());
    }

    /** 返回命中的第一条规则，未命中返回 null */
    public ApprovalRule evaluate(Map<String, Object> ctx) {
        List<ApprovalRule> rules = ruleMapper.selectList(Wrappers.<ApprovalRule>lambdaQuery()
                .eq(ApprovalRule::getEnabled, true).orderByAsc(ApprovalRule::getPriority));
        LocalDateTime now = LocalDateTime.now();
        for (ApprovalRule r : rules) {
            if (r.getEffectiveFrom() != null && now.isBefore(r.getEffectiveFrom())) {
                continue;
            }
            if (r.getEffectiveTo() != null && now.isAfter(r.getEffectiveTo())) {
                continue;
            }
            if (!scopeMatch(r, ctx)) {
                continue;
            }
            if (matches(r, ctx)) {
                r.setHitCount(r.getHitCount() == null ? 1 : r.getHitCount() + 1);
                ruleMapper.updateById(r);
                return r;
            }
        }
        return null;
    }

    private boolean scopeMatch(ApprovalRule r, Map<String, Object> ctx) {
        Map<String, Object> scope = Json.read(r.getScopeJson(), new TypeReference<>() {
        });
        if (scope == null || scope.isEmpty()) {
            return true;
        }
        Object depts = scope.get("deptIds");
        if (depts instanceof List<?> l && !l.isEmpty()) {
            Object dept = ctx.get("deptId");
            if (dept != null && !l.contains(dept) && !l.contains(Long.valueOf(String.valueOf(dept)))) {
                return false;
            }
        }
        Object levels = scope.get("levels");
        if (levels instanceof List<?> l && !l.isEmpty() && !l.contains(ctx.get("level"))) {
            return false;
        }
        Object types = scope.get("tripTypes");
        if (types instanceof List<?> l && !l.isEmpty() && !l.contains(ctx.get("tripType"))) {
            return false;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean matches(ApprovalRule r, Map<String, Object> ctx) {
        Map<String, Object> cond = Json.read(r.getConditionJson(), new TypeReference<>() {
        });
        if (cond == null || cond.isEmpty()) {
            return false;
        }
        Object all = cond.get("all");
        boolean allOk = true;
        if (all instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && !single(m, ctx)) {
                    allOk = false;
                    break;
                }
            }
        }
        Object any = cond.get("any");
        boolean anyOk = false;
        if (any instanceof List<?> list && !list.isEmpty()) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && single(m, ctx)) {
                    anyOk = true;
                    break;
                }
            }
        } else {
            anyOk = true;
        }
        return allOk && anyOk;
    }

    private boolean single(Map<?, ?> m, Map<String, Object> ctx) {
        String field = String.valueOf(m.get("field"));
        String op = String.valueOf(m.get("op"));
        Object expect = m.get("value");
        Object actual = ctx.get(field);
        if (actual == null) {
            return false;
        }
        return switch (op) {
            case "<=" -> Money.of(String.valueOf(actual)).compareTo(Money.of(String.valueOf(expect))) <= 0;
            case ">=" -> Money.of(String.valueOf(actual)).compareTo(Money.of(String.valueOf(expect))) >= 0;
            case "<" -> Money.of(String.valueOf(actual)).compareTo(Money.of(String.valueOf(expect))) < 0;
            case ">" -> Money.of(String.valueOf(actual)).compareTo(Money.of(String.valueOf(expect))) > 0;
            case "=", "==" -> String.valueOf(actual).equals(String.valueOf(expect));
            case "!=" -> !String.valueOf(actual).equals(String.valueOf(expect));
            case "in" -> expect instanceof List<?> l
                    && l.stream().anyMatch(x -> String.valueOf(x).equals(String.valueOf(actual)));
            case "notIn" -> expect instanceof List<?> l
                    && l.stream().noneMatch(x -> String.valueOf(x).equals(String.valueOf(actual)));
            default -> false;
        };
    }

    private Map<String, Object> view(ApprovalRule r) {
        return D.map("ruleId", r.getId(), "name", r.getName(), "priority", r.getPriority(),
                "action", r.getAction(), "targetNode", r.getTargetNode(), "enabled", r.getEnabled(),
                "version", r.getVersion(), "hitCount", r.getHitCount(),
                "scope", Json.read(r.getScopeJson(), new TypeReference<>() {
                }),
                "condition", Json.read(r.getConditionJson(), new TypeReference<>() {
                }));
    }

    private int intOf(Object o, int def) {
        try {
            return o == null ? def : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }
}