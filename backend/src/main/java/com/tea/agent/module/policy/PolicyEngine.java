package com.tea.agent.module.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.entity.PolicyClause;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 规则引擎：制度判定全部由确定性逻辑完成，LLM 不参与。
 * DSL 结构（存在 policy_clause.rule_dsl）：
 * {
 *   "code": "HOTEL_LIMIT",
 *   "category": "HOTEL",
 *   "when": {"cityLevel": ["TIER_1"], "tripType": ["DOMESTIC"]},
 *   "limit": {"field": "hotelPricePerNight", "op": "<=", "value": 600, "currency": "CNY"},
 *   "action": "DENY_EXCESS"   // DENY_EXCESS | NEED_APPROVAL | FORBID
 * }
 */
@Component
public class PolicyEngine {

    public record CheckItem(String category, BigDecimal amount, String currency, String date) {
    }

    public Map<String, Object> check(List<PolicyClause> clauses, String tripType, String cityLevel,
                                     List<CheckItem> items, String currency) {
        String cur = currency == null ? "CNY" : currency;
        List<Map<String, Object>> violations = new ArrayList<>();
        List<Map<String, Object>> citations = new ArrayList<>();
        BigDecimal total = Money.ZERO;
        BigDecimal allowed = Money.ZERO;
        boolean forbidden = false;
        boolean needApproval = false;
        boolean over = false;

        for (CheckItem item : items) {
            BigDecimal amount = Money.of(item.amount());
            total = Money.add(total, amount);
            PolicyClause matched = match(clauses, item.category(), tripType, cityLevel);
            if (matched == null) {
                allowed = Money.add(allowed, amount);
                continue;
            }
            Map<String, Object> dsl = Json.read(matched.getRuleDsl(), new TypeReference<>() {
            });
            BigDecimal limit = Money.of(String.valueOf(limitValue(dsl)));
            String action = str(dsl.get("action"), "DENY_EXCESS");
            String severity = switch (action) {
                case "FORBID" -> "DENY";
                case "NEED_APPROVAL" -> "NEED_APPROVAL";
                default -> "WARN";
            };
            if ("FORBID".equals(action)) {
                forbidden = true;
            }
            if (Money.gt(amount, limit)) {
                over = true;
                if ("NEED_APPROVAL".equals(action)) {
                    needApproval = true;
                }
                violations.add(violation(item.category(), amount, limit, Money.sub(amount, limit),
                        str(dsl.get("code"), "UNKNOWN"), severity, str(dsl.get("message"), "")));
                allowed = Money.add(allowed, limit);
            } else {
                allowed = Money.add(allowed, amount);
            }
            citations.add(citation(matched));
        }

        String result = forbidden ? "FORBIDDEN"
                : needApproval ? "NEED_APPROVAL"
                : over ? "OVER_LIMIT" : "PASS";

        LinkedHashMap<String, Object> out = new LinkedHashMap<>();
        out.put("result", result);
        out.put("totalAmount", Money.str(total));
        out.put("allowedAmount", Money.str(allowed));
        out.put("currency", cur);
        out.put("violations", violations);
        out.put("citations", citations);
        out.put("ruleVersion", clauses.isEmpty() ? 0 : clauses.get(0).getVersionNo());
        return out;
    }

    public PolicyClause match(List<PolicyClause> clauses, String category, String tripType, String cityLevel) {
        for (PolicyClause c : clauses) {
            if (c.getRuleDsl() == null || c.getRuleDsl().isBlank()) {
                continue;
            }
            Map<String, Object> dsl = Json.read(c.getRuleDsl(), new TypeReference<>() {
            });
            String cat = str(dsl.get("category"), c.getCategory());
            if (cat != null && category != null && !cat.equalsIgnoreCase(category)) {
                continue;
            }
            Map<String, Object> when = dsl.get("when") instanceof Map ? cast(dsl.get("when")) : Map.of();
            if (!inList(when.get("cityLevel"), cityLevel) || !inList(when.get("tripType"), tripType)) {
                continue;
            }
            return c;
        }
        return null;
    }

    private Map<String, Object> violation(String category, BigDecimal actual, BigDecimal limit, BigDecimal excess,
                                          String ruleCode, String severity, String message) {
        LinkedHashMap<String, Object> v = new LinkedHashMap<>();
        v.put("category", category);
        v.put("actual", Money.str(actual));
        v.put("limit", Money.str(limit));
        v.put("excess", Money.str(excess));
        v.put("ruleCode", ruleCode);
        v.put("severity", severity);
        v.put("message", message);
        return v;
    }

    private Map<String, Object> citation(PolicyClause c) {
        Map<String, Object> ref = c.getSourceRef() == null ? Map.of()
                : Json.read(c.getSourceRef(), new TypeReference<>() {
        });
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("clauseId", c.getId());
        m.put("docId", c.getDocId());
        m.put("versionNo", c.getVersionNo());
        m.put("page", ref.getOrDefault("page", 1));
        m.put("paragraph", ref.getOrDefault("paragraph", 1));
        m.put("text", c.getText());
        return m;
    }

    private boolean inList(Object whenValue, String actual) {
        if (whenValue == null) {
            return true;
        }
        if (actual == null) {
            return true;
        }
        if (whenValue instanceof List<?> list) {
            return list.stream().anyMatch(o -> o == null || "*".equals(o) || actual.equalsIgnoreCase(String.valueOf(o)));
        }
        return "*".equals(whenValue) || actual.equalsIgnoreCase(String.valueOf(whenValue));
    }

    private Object limitValue(Map<String, Object> dsl) {
        Object limit = dsl.get("limit");
        if (limit instanceof Map<?, ?>) {
            Object v = cast(limit).get("value");
            return v == null ? 0 : v;
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Object o) {
        return (Map<String, Object>) o;
    }

    private String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }
}