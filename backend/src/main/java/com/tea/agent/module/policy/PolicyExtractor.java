package com.tea.agent.module.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 制度条款抽取：LLM 优先（结构化 JSON），失败或未配置 key 时退化为正则规则。
 * 输出：[{seq, text, category, confidence, needsReview, sourceRef, ruleDsl}]
 */
@Slf4j
@Component
public class PolicyExtractor {

    private static final Pattern AMOUNT = Pattern.compile("(\\d{2,5})\\s*元");
    private static final Pattern SENTENCE = Pattern.compile("[^。；;\\n]+[。；;]?");

    /** 无 LLM 时的兜底：按句子扫"城市等级 + 金额 + 类别" */
    public List<Map<String, Object>> extractByRule(String text) {
        List<Map<String, Object>> out = new ArrayList<>();
        int seq = 0;
        String[] paragraphs = text.split("\\n\\s*\\n|\\r\\n\\r\\n");
        int page = 1;
        for (String para : paragraphs) {
            Matcher sm = SENTENCE.matcher(para);
            while (sm.find()) {
                String sentence = sm.group().trim();
                if (sentence.length() < 6) {
                    continue;
                }
                seq++;
                Matcher am = AMOUNT.matcher(sentence);
                Integer value = am.find() ? Integer.valueOf(am.group(1)) : null;
                String category = categoryOf(sentence);
                String cityLevel = cityLevelOf(sentence);

                LinkedHashMap<String, Object> clause = new LinkedHashMap<>();
                clause.put("seq", seq);
                clause.put("text", sentence);
                clause.put("category", category);
                clause.put("confidence", value != null && category != null ? 0.82 : 0.55);
                clause.put("needsReview", value == null || category == null);
                clause.put("sourceRef", Map.of("page", page, "paragraph", seq));
                if (value != null && category != null) {
                    clause.put("ruleDsl", dsl(category, cityLevel, value, sentence));
                } else {
                    clause.put("ruleDsl", null);
                }
                out.add(clause);
            }
            page++;
        }
        return out;
    }

    private Map<String, Object> dsl(String category, String cityLevel, Integer value, String text) {
        LinkedHashMap<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("code", category + "_LIMIT");
        dsl.put("category", category);
        dsl.put("when", Map.of("cityLevel", cityLevel == null ? List.of("*") : List.of(cityLevel),
                "tripType", List.of("DOMESTIC")));
        dsl.put("limit", Map.of("field", "amount", "op", "<=", "value", value, "currency", "CNY"));
        dsl.put("action", text.contains("不予报销") || text.contains("超标") ? "DENY_EXCESS" : "DENY_EXCESS");
        dsl.put("message", text.length() > 80 ? text.substring(0, 80) + "…" : text);
        return dsl;
    }

    private String categoryOf(String s) {
        if (s.contains("住宿") || s.contains("酒店") || s.contains("房费")) {
            return "HOTEL";
        }
        if (s.contains("机票") || s.contains("航班") || s.contains("经济舱")) {
            return "AIRFARE";
        }
        if (s.contains("餐") || s.contains("伙食") || s.contains("餐补")) {
            return "MEAL";
        }
        if (s.contains("市内交通") || s.contains("打车") || s.contains("用车")) {
            return "TRANSPORT";
        }
        return null;
    }

    private String cityLevelOf(String s) {
        if (s.contains("一线") || s.contains("北京") || s.contains("上海") || s.contains("广州") || s.contains("深圳")) {
            return "TIER_1";
        }
        if (s.contains("二线") || s.contains("省会")) {
            return "TIER_2";
        }
        if (s.contains("其他城市") || s.contains("其他地区")) {
            return "OTHER";
        }
        return null;
    }

    /** 供 AI 抽取结果做结构校验与补全（容忍 ```json 包裹与前后解释文字） */
    public List<Map<String, Object>> normalizeAiResult(String raw) {
        if (raw == null) {
            return List.of();
        }
        String cleaned = raw.trim();
        int a = cleaned.indexOf('[');
        int b = cleaned.lastIndexOf(']');
        if (a >= 0 && b > a) {
            cleaned = cleaned.substring(a, b + 1);
        }
        List<Map<String, Object>> parsed;
        try {
            parsed = Json.read(cleaned, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("[policy] AI JSON 解析失败: {}", e.getMessage());
            return List.of();
        }
        if (parsed == null || parsed.isEmpty()) {
            return List.of();
        }
        int seq = 0;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> m : parsed) {
            seq++;
            LinkedHashMap<String, Object> c = new LinkedHashMap<>(m);
            c.putIfAbsent("seq", seq);
            c.putIfAbsent("confidence", new BigDecimal("0.80"));
            c.putIfAbsent("needsReview", false);
            c.putIfAbsent("sourceRef", Map.of("page", 1, "paragraph", seq));
            if (!(c.get("ruleDsl") instanceof Map) && c.get("ruleDsl") != null) {
                log.warn("[policy] AI 返回的 ruleDsl 非对象，置空 seq={}", seq);
                c.put("ruleDsl", null);
            }
            out.add(c);
        }
        return out;
    }
}