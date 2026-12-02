package com.tea.agent.module.draft;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.Draft;
import com.tea.agent.entity.TripTemplate;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.mapper.DraftMapper;
import com.tea.agent.mapper.TripTemplateMapper;
import com.tea.agent.module.ai.AiService;
import com.tea.agent.module.expense.ExpenseService;
import com.tea.agent.module.trip.TripService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 双模入口：快捷表单与自然语言写同一份 draft.slots。
 * - 表单走 PATCH slots（source=FORM，优先级最高，不被 AI 覆盖）
 * - 对话走 extract（source=CHAT，带 confidence，<0.75 必须确认）
 * - 两者都走 commit 落库，提交幂等
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DraftService {

    private static final int MAX_ACTIVE = 5;
    private static final Duration TTL = Duration.ofHours(24);
    private static final List<String> CITIES = List.of(
            "北京", "上海", "广州", "深圳", "杭州", "成都", "武汉", "南京", "西安", "苏州", "重庆", "天津");
    private static final Pattern DAYS = Pattern.compile("(\\d+)\\s*天");
    private static final Pattern BUDGET = Pattern.compile("预算\\s*(\\d{2,6})");
    private static final Pattern CN_DAYS = Pattern.compile("([一二三四五六七八九十])天");

    private final DraftMapper draftMapper;
    private final TripTemplateMapper templateMapper;
    private final TripService tripService;
    private final ExpenseService expenseService;
    private final AiService ai;
    private final CacheOps cache;
    private final AppProps props;
    private final com.tea.agent.module.search.airport.AirportDirectory airportDirectory;

    // ---------------- 表单定义 ----------------

    public Map<String, Object> form(String scene) {
        if ("EXPENSE_REPORT".equals(scene)) {
            return D.map("scene", scene, "schemaVersion", 1,
                    "steps", List.of(D.map("step", 1, "title", "选择差旅",
                            "fields", List.of(field("expense.tripId", "关联差旅", "NUMBER", true),
                                    field("expense.items", "费用明细", "SEGMENTS", false)))),
                    "requiredKeys", List.of("expense.tripId"),
                    "optionalKeys", List.of("expense.items"),
                    "templates", List.of());
        }
        return D.map("scene", "TRIP_APPLY", "schemaVersion", 3,
                "steps", List.of(
                        D.map("step", 1, "title", "行程信息", "fields", List.of(
                                field("trip.purpose", "出差事由", "TEXT", true),
                                field("trip.destination", "目的城市", "CITY", true),
                                field("trip.startDate", "开始日期", "DATE", true),
                                field("trip.endDate", "结束日期", "DATE", true))),
                        D.map("step", 2, "title", "预算与行程段", "fields", List.of(
                                field("trip.budgetAmount", "预算（元）", "AMOUNT", false),
                                field("trip.segments", "行程段", "SEGMENTS", false)))),
                "requiredKeys", List.of("trip.purpose", "trip.startDate", "trip.endDate", "trip.origin", "trip.destination"),
                "optionalKeys", List.of("trip.budgetAmount", "trip.currency", "trip.segments"),
                "templates", templateOptions());
    }

    private Map<String, Object> field(String key, String label, String type, boolean required) {
        return D.map("key", key, "label", label, "type", type, "required", required,
                "options", null, "defaultValue", null, "placeholder", "", "help", "",
                "visibleWhen", null, "sourceHints", List.of());
    }

    private List<Map<String, Object>> templateOptions() {
        return templateMapper.selectList(Wrappers.<TripTemplate>lambdaQuery()
                        .eq(TripTemplate::getOwnerId, UserContext.userId())
                        .orderByDesc(TripTemplate::getUsageCount).last("limit 5"))
                .stream().map(t -> D.map("templateId", t.getId(), "name", t.getName(),
                        "usageCount", t.getUsageCount())).toList();
    }

    // ---------------- 草稿 ----------------

    public Map<String, Object> create(String scene, String mode, Long templateId, Long tripId) {
        long active = draftMapper.selectCount(Wrappers.<Draft>lambdaQuery()
                .eq(Draft::getEmployeeId, UserContext.userId()).eq(Draft::getStatus, "ACTIVE"));
        if (active >= MAX_ACTIVE) {
            Draft oldest = draftMapper.selectOne(Wrappers.<Draft>lambdaQuery()
                    .eq(Draft::getEmployeeId, UserContext.userId()).eq(Draft::getStatus, "ACTIVE")
                    .orderByAsc(Draft::getUpdatedAt).last("limit 1"));
            if (oldest != null) {
                oldest.setStatus("DISCARDED");
                draftMapper.updateById(oldest);
            }
        }
        Draft d = new Draft();
        d.setTenantId(UserContext.tenantId());
        d.setEmployeeId(UserContext.userId());
        d.setScene(scene == null ? "TRIP_APPLY" : scene);
        d.setMode(mode == null ? "FORM" : mode);
        d.setStatus("ACTIVE");
        d.setVersion(0);
        d.setExpiresAt(LocalDateTime.now().plus(TTL));

        LinkedHashMap<String, Object> slots = new LinkedHashMap<>();
        putSlot(slots, "trip.currency", "CNY", "SYSTEM", 1.0);
        if (tripId != null) {
            putSlot(slots, "expense.tripId", tripId, "SYSTEM", 1.0);
        }
        if (templateId != null) {
            TripTemplate tpl = templateMapper.selectById(templateId);
            if (tpl != null) {
                Map<String, Object> payload = Json.read(tpl.getPayloadJson(), new TypeReference<>() {
                });
                if (payload != null) {
                    payload.forEach((k, v) -> putSlot(slots, k, v, "TEMPLATE", 1.0));
                }
                d.setScene("TRIP_APPLY");
            }
        }
        d.setSlotsJson(Json.write(slots));
        draftMapper.insert(d);
        return D.map("draftId", d.getId(), "version", d.getVersion(), "status", d.getStatus(),
                "expiresAt", d.getExpiresAt().toString(),
                "prefilled", slots, "missingKeys", missing(d.getScene(), slots));
    }

    public Map<String, Object> get(Long id) {
        Draft d = require(id);
        Map<String, Object> slots = readSlots(d);
        List<String> low = slots.entrySet().stream()
                .filter(e -> e.getValue() instanceof Map<?, ?> m
                        && m.get("confidence") != null
                        && Double.parseDouble(String.valueOf(m.get("confidence"))) < 0.75)
                .map(Map.Entry::getKey).toList();
        return D.map("draftId", d.getId(), "scene", d.getScene(), "mode", d.getMode(),
                "version", d.getVersion(), "status", d.getStatus(), "slots", slots,
                "filledKeys", new ArrayList<>(slots.keySet()),
                "missingKeys", missing(d.getScene(), slots),
                "lowConfidenceKeys", low, "conflicts", List.of(),
                "suggestions", List.of(),
                "expiresAt", d.getExpiresAt() == null ? null : d.getExpiresAt().toString());
    }

    public Map<String, Object> patchSlots(Long id, Integer expectedVersion, List<Map<String, Object>> slots,
                                          List<String> removeKeys) {
        Draft d = require(id);
        if (expectedVersion != null && d.getVersion() != null && !expectedVersion.equals(d.getVersion())) {
            throw BizException.of(ErrorCode.DRAFT_VERSION_CONFLICT, "版本冲突，当前版本 " + d.getVersion());
        }
        Map<String, Object> cur = readSlots(d);
        if (slots != null) {
            for (Map<String, Object> s : slots) {
                putSlot(cur, String.valueOf(s.get("key")), s.get("value"), "FORM", 1.0);
            }
        }
        if (removeKeys != null) {
            removeKeys.forEach(cur::remove);
        }
        d.setSlotsJson(Json.write(cur));
        d.setVersion(d.getVersion() == null ? 1 : d.getVersion() + 1);
        d.setExpiresAt(LocalDateTime.now().plus(TTL));
        draftMapper.updateById(d);
        return D.map("version", d.getVersion(), "filledKeys", new ArrayList<>(cur.keySet()),
                "missingKeys", missing(d.getScene(), cur), "conflicts", List.of(), "warnings", List.of());
    }

    // ---------------- 自然语言抽取 ----------------

    public Map<String, Object> extract(Long id, String text, String mergeStrategy) {
        Draft d = require(id);
        Map<String, Object> cur = readSlots(d);
        LinkedHashMap<String, Object> incoming = new LinkedHashMap<>();

        Map<String, Object> aiResult = extractByAi(text);
        if (aiResult != null && aiResult.get("slots") instanceof Map<?, ?> m) {
            m.forEach((k, v) -> {
                if (v instanceof Map<?, ?> sv) {
                    incoming.put(String.valueOf(k), D.map("value", sv.get("value"),
                            "source", "CHAT", "confidence", sv.get("confidence") == null ? 0.8 : sv.get("confidence")));
                }
            });
        }
        if (incoming.isEmpty()) {
            incoming.putAll(extractByRule(text));
        }

        boolean overwrite = "OVERWRITE_CONFIRMED".equalsIgnoreCase(mergeStrategy);
        for (Map.Entry<String, Object> e : incoming.entrySet()) {
            Object old = cur.get(e.getKey());
            String oldSource = old instanceof Map<?, ?> om ? String.valueOf(om.get("source")) : null;
            if ("FORM".equals(oldSource) && !overwrite) {
                continue;
            }
            cur.put(e.getKey(), e.getValue());
        }

        d.setSlotsJson(Json.write(cur));
        d.setVersion(d.getVersion() == null ? 1 : d.getVersion() + 1);
        d.setExpiresAt(LocalDateTime.now().plus(TTL));
        draftMapper.updateById(d);

        List<String> low = new ArrayList<>();
        List<String> needConfirm = new ArrayList<>();
        for (Map.Entry<String, Object> e : cur.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> m)) {
                continue;
            }
            Object conf = m.get("confidence");
            double c = conf == null ? 1.0 : Double.parseDouble(String.valueOf(conf));
            if (c < 0.75) {
                low.add(e.getKey());
            }
            if (c < 0.9 && "CHAT".equals(String.valueOf(m.get("source")))) {
                needConfirm.add(e.getKey());
            }
        }
        return D.map("version", d.getVersion(), "slots", cur,
                "filledKeys", new ArrayList<>(cur.keySet()),
                "missingKeys", missing(d.getScene(), cur),
                "lowConfidenceKeys", low, "needConfirmKeys", needConfirm,
                "conflicts", List.of(), "citations", List.of());
    }

    private Map<String, Object> extractByAi(String text) {
        String sys = "你是差旅信息抽取器。从用户话中抽取槽位，只输出 JSON："
                + "{\"slots\":{\"trip.destination\":{\"value\":\"上海\",\"confidence\":0.95}, ...}, \"missingKeys\":[]}。"
                + "可抽取 key：trip.purpose/trip.destination/trip.origin/trip.startDate/trip.endDate/trip.budgetAmount。"
                + "日期用 yyyy-MM-dd（今天是 " + LocalDate.now() + "）。不要解释。";
        String raw = ai.chatOrNull(sys, text);
        if (raw == null) {
            return null;
        }
        try {
            String json = Json.extractJsonObject(raw);
            return json == null ? null : Json.read(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("[draft] AI 抽取解析失败: {}", e.getMessage());
            return null;
        }
    }

    /** 无 LLM 时的兜底：城市/天数/预算/相对日期 */
    private Map<String, Object> extractByRule(String text) {
        LinkedHashMap<String, Object> slots = new LinkedHashMap<>();
        if (text == null) {
            return slots;
        }
        for (String city : airportDirectory.cities()) {
            if (text.contains(city)) {
                putSlot(slots, "trip.destination", city, "CHAT", 0.95);
                break;
            }
        }
        if (text.contains("从") && text.contains("去")) {
            String origin = text.substring(text.indexOf("从") + 1, text.indexOf("去")).trim();
            if (airportDirectory.city(origin).isPresent()) {
                putSlot(slots, "trip.origin", origin, "CHAT", 0.9);
            }
        }
        Matcher b = BUDGET.matcher(text);
        if (b.find()) {
            putSlot(slots, "trip.budgetAmount", Money.str(Money.of(b.group(1))), "CHAT", 0.95);
        }
        int days = 1;
        Matcher dm = DAYS.matcher(text);
        if (dm.find()) {
            days = Integer.parseInt(dm.group(1));
        } else {
            Matcher cn = CN_DAYS.matcher(text);
            if (cn.find()) {
                days = "十".equals(cn.group(1)) ? 10 : "一二三四五六七八九".indexOf(cn.group(1)) + 1;
            }
        }
        LocalDate start = LocalDate.now().plusDays(7);
        if (text.contains("下周")) {
            start = LocalDate.now().plusWeeks(1).with(java.time.DayOfWeek.MONDAY);
        } else if (text.contains("明天")) {
            start = LocalDate.now().plusDays(1);
        } else if (text.contains("后天")) {
            start = LocalDate.now().plusDays(2);
        }
        putSlot(slots, "trip.startDate", start.toString(), "CHAT", text.contains("下周") ? 0.82 : 0.6);
        putSlot(slots, "trip.endDate", start.plusDays(Math.max(days - 1, 0)).toString(), "CHAT", 0.7);
        putSlot(slots, "trip.purpose", "出差", "CHAT", 0.5);
        return slots;
    }

    // ---------------- 提交 ----------------

    public Map<String, Object> commit(Long id, Integer expectedVersion, String target, boolean confirmLowConfidence) {
        Draft d = require(id);
        if (expectedVersion != null && d.getVersion() != null && !expectedVersion.equals(d.getVersion())) {
            throw BizException.of(ErrorCode.DRAFT_VERSION_CONFLICT, "版本冲突，当前版本 " + d.getVersion());
        }
        if ("COMMITTED".equals(d.getStatus())) {
            return D.map("bizType", d.getBizType(), "bizId", d.getBizId(), "idempotentReplay", true);
        }
        if (d.getExpiresAt() != null && d.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw BizException.of(ErrorCode.DRAFT_EXPIRED);
        }
        Map<String, Object> slots = readSlots(d);
        List<String> missing = missing(d.getScene(), slots);
        if (!missing.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "缺少必填字段：" + String.join(",", missing));
        }
        List<String> low = slots.entrySet().stream()
                .filter(e -> e.getValue() instanceof Map<?, ?> m && m.get("confidence") != null
                        && Double.parseDouble(String.valueOf(m.get("confidence"))) < 0.75)
                .map(Map.Entry::getKey).toList();
        if (!low.isEmpty() && !confirmLowConfidence) {
            throw BizException.of(ErrorCode.LOW_CONFIDENCE_UNCONFIRMED,
                    "以下字段置信度较低，请确认：" + String.join(",", low));
        }

        Map<String, Object> biz;
        if ("EXPENSE".equalsIgnoreCase(target)) {
            Long tripId = Long.valueOf(String.valueOf(value(slots, "expense.tripId")));
            biz = expenseService.createReport(tripId, true, null);
            d.setBizType("EXPENSE");
        } else {
            biz = tripService.create(D.map(
                    "purpose", value(slots, "trip.purpose"),
                    "origin", value(slots, "trip.origin"),
                    "destination", value(slots, "trip.destination"),
                    "startDate", value(slots, "trip.startDate"),
                    "endDate", value(slots, "trip.endDate"),
                    "budgetAmount", value(slots, "trip.budgetAmount"),
                    "segments", slots.get("trip.segments") == null ? null : unwrap(slots.get("trip.segments"))));
            d.setBizType("TRIP");
        }
        d.setBizId(Long.valueOf(String.valueOf(biz.get("tripId") != null ? biz.get("tripId") : biz.get("reportId"))));
        d.setStatus("COMMITTED");
        d.setVersion(d.getVersion() == null ? 1 : d.getVersion() + 1);
        draftMapper.updateById(d);

        LinkedHashMap<String, Object> data = new LinkedHashMap<>(biz);
        data.put("bizType", d.getBizType());
        data.put("bizId", d.getBizId());
        data.put("status", biz.get("status"));
        data.put("nextAction", "CONFIRM_PLAN_CARD");
        return data;
    }

    public void discard(Long id) {
        Draft d = require(id);
        d.setStatus("DISCARDED");
        draftMapper.updateById(d);
    }

    // ---------------- 内部 ----------------

    private Draft require(Long id) {
        Draft d = draftMapper.selectById(id);
        if (d == null) {
            throw BizException.param("草稿不存在");
        }
        if (!d.getEmployeeId().equals(UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能操作自己的草稿");
        }
        return d;
    }

    private Map<String, Object> readSlots(Draft d) {
        Map<String, Object> m = Json.read(d.getSlotsJson(), new TypeReference<>() {
        });
        return m == null ? new LinkedHashMap<>() : new LinkedHashMap<>(m);
    }

    private void putSlot(Map<String, Object> slots, String key, Object value, String source, double confidence) {
        slots.put(key, D.map("value", value, "source", source, "confidence", confidence,
                "updatedAt", LocalDateTime.now().toString()));
    }

    private Object value(Map<String, Object> slots, String key) {
        Object o = slots.get(key);
        if (o instanceof Map<?, ?> m) {
            return m.get("value");
        }
        return o;
    }

    private Object unwrap(Object o) {
        return o instanceof Map<?, ?> m ? m.get("value") : o;
    }

    private List<String> missing(String scene, Map<String, Object> slots) {
        List<String> required = "EXPENSE_REPORT".equals(scene)
                ? List.of("expense.tripId")
                : List.of("trip.purpose", "trip.origin", "trip.destination", "trip.startDate", "trip.endDate");
        List<String> out = new ArrayList<>();
        for (String k : required) {
            if (value(slots, k) == null || String.valueOf(value(slots, k)).isBlank()) {
                out.add(k);
            }
        }
        return out;
    }

    /** 供 Agent 工具使用：直接从一句话创建草稿并返回槽位 */
    public Map<String, Object> quickCreate(String text) {
        Map<String, Object> created = create("TRIP_APPLY", "CHAT", null, null);
        Long draftId = Long.valueOf(String.valueOf(created.get("draftId")));
        Map<String, Object> extracted = extract(draftId, text, "FILL_ONLY");
        extracted.put("draftId", draftId);
        return extracted;
    }

    public String newKey() {
        return UUID.randomUUID().toString();
    }

    public void cachePut(String key, Object v) {
        cache.set(key, Json.write(v), Duration.ofMinutes(5));
    }
}