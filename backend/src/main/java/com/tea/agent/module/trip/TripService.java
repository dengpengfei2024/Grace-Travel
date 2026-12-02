package com.tea.agent.module.trip;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.common.PageResult;
import com.tea.agent.entity.BookingOrder;
import com.tea.agent.entity.Department;
import com.tea.agent.entity.ExpenseReport;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.entity.TripTemplate;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.BookingOrderMapper;
import com.tea.agent.mapper.DepartmentMapper;
import com.tea.agent.mapper.ExpenseReportMapper;
import com.tea.agent.mapper.TripRequestMapper;
import com.tea.agent.mapper.TripTemplateMapper;
import com.tea.agent.module.approval.ApprovalFlowService;
import com.tea.agent.module.policy.PolicyService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/** 差旅域：申请 → 行程卡片 → 确认快照 → 提交审批；含常用模板 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TripService {

    private final TripRequestMapper tripMapper;
    private final TripTemplateMapper templateMapper;
    private final DepartmentMapper departmentMapper;
    private final BookingOrderMapper bookingMapper;
    private final ExpenseReportMapper reportMapper;
    private final PolicyService policyService;
    private final ApprovalFlowService approvalFlow;
    private final EventBus eventBus;
    private final com.tea.agent.module.search.airport.AirportDirectory airportDirectory;

    // ---------------- 差旅申请 ----------------

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        Long employeeId = UserContext.userId();
        TripRequest t = new TripRequest();
        t.setTenantId(UserContext.tenantId());
        t.setEmployeeId(employeeId);
        t.setTripNo("TR" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10000)));
        t.setPurpose(str(body.get("purpose")));
        t.setTripType(str(body.getOrDefault("tripType", "DOMESTIC")));
        t.setOrigin(str(body.get("origin")));
        t.setDestination(str(body.get("destination")));
        t.setCityLevel(cityLevelOf(t.getDestination()));
        t.setStartDate(date(body.get("startDate")));
        t.setEndDate(date(body.get("endDate")));
        t.setBudgetAmount(Money.of(str(body.get("budgetAmount"))));
        t.setCurrency(str(body.getOrDefault("currency", "CNY")));
        t.setStatus("DRAFT");
        t.setPlanCardVersion(1);
        t.setTotalAmount(t.getBudgetAmount());
        if (body.get("segments") instanceof List<?> list) {
            t.setSegmentsJson(Json.write(list));
        }
        tripMapper.insert(t);
        return D.map("tripId", t.getId(), "tripNo", t.getTripNo(), "status", t.getStatus());
    }

    public PageResult<Map<String, Object>> list(String status, int page, int size) {
        var p = tripMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<TripRequest>lambdaQuery()
                        .eq(TripRequest::getEmployeeId, UserContext.userId())
                        .eq(status != null && !status.isBlank(), TripRequest::getStatus, status)
                        .orderByDesc(TripRequest::getCreatedAt));
        return PageResult.of(p.getRecords().stream().map(this::view).toList(), p.getTotal(), page, size);
    }

    public Map<String, Object> detail(Long id) {
        TripRequest t = require(id, true);
        Map<String, Object> m = view(t);
        m.put("approvals", approvalFlow.itemsOf("TRIP", id));
        List<BookingOrder> orders = bookingMapper.selectList(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getTripId, id).orderByDesc(BookingOrder::getCreatedAt));
        m.put("bookings", orders);
        List<ExpenseReport> reports = reportMapper.selectList(Wrappers.<ExpenseReport>lambdaQuery()
                .eq(ExpenseReport::getTripId, id));
        m.put("reports", reports.stream().map(r -> D.map("reportId", r.getId(), "reportNo", r.getReportNo(),
                "status", r.getStatus(), "totalAmount", r.getTotalAmount())).toList());
        return m;
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body) {
        TripRequest t = require(id, true);
        requireStatus(t, "DRAFT");
        if (body.get("purpose") != null) {
            t.setPurpose(str(body.get("purpose")));
        }
        if (body.get("destination") != null) {
            t.setDestination(str(body.get("destination")));
            t.setCityLevel(cityLevelOf(t.getDestination()));
        }
        if (body.get("startDate") != null) {
            t.setStartDate(date(body.get("startDate")));
        }
        if (body.get("endDate") != null) {
            t.setEndDate(date(body.get("endDate")));
        }
        if (body.get("budgetAmount") != null) {
            t.setBudgetAmount(Money.of(str(body.get("budgetAmount"))));
        }
        if (body.get("segments") instanceof List<?> list) {
            t.setSegmentsJson(Json.write(list));
        }
        t.setPlanCardVersion(t.getPlanCardVersion() == null ? 2 : t.getPlanCardVersion() + 1);
        tripMapper.updateById(t);
        return view(t);
    }

    @Transactional
    public Map<String, Object> submit(Long id, String idemKey) {
        TripRequest t = require(id, true);
        requireStatus(t, "DRAFT");
        if (t.getConfirmedAt() == null) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "请先确认行程卡片（POST /plan-card/confirm）再提交");
        }
        Map<String, Object> check = checkPolicy(t);
        if ("FORBIDDEN".equals(check.get("result"))) {
            throw BizException.of(ErrorCode.POLICY_DENIED, "制度禁止该行程，无法提交：" + firstMessage(check));
        }
        var item = approvalFlow.start("TRIP", t.getId(), t.getTripNo(), t.getEmployeeId(),
                t.getTotalAmount() == null ? t.getBudgetAmount() : t.getTotalAmount(), check, t.getCityLevel());
        t.setStatus("APPROVING");
        tripMapper.updateById(t);
        return D.map("tripId", t.getId(), "status", t.getStatus(), "approvalId", item.getId(),
                "autoApproved", item.getAutoDecided());
    }

    @Transactional
    public Map<String, Object> cancel(Long id) {
        TripRequest t = require(id, true);
        if (!List.of("DRAFT", "APPROVED", "APPROVING").contains(t.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态不可取消：" + t.getStatus());
        }
        if ("BOOKED".equals(t.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "已预订请走订单取消");
        }
        t.setStatus("CANCELLED");
        tripMapper.updateById(t);
        approvalFlow.closeOf("TRIP", id);
        return D.map("tripId", id, "status", t.getStatus());
    }

    // ---------------- 行程卡片 ----------------

    public Map<String, Object> planCard(Long id) {
        TripRequest t = require(id, true);
        Map<String, Object> check = checkPolicy(t);
        List<Map<String, Object>> segments = segments(t);
        Department dept = t.getEmployeeId() == null ? null
                : departmentMapper.selectOne(Wrappers.<Department>lambdaQuery()
                .eq(Department::getTenantId, t.getTenantId()).last("limit 1"));

        BigDecimal total = check.get("totalAmount") == null ? Money.ZERO
                : Money.of(String.valueOf(check.get("totalAmount")));
        BigDecimal remaining = dept == null ? Money.ZERO : Money.sub(dept.getBudgetAmount(), dept.getBudgetUsed());

        List<Map<String, Object>> risks = new ArrayList<>();
        if ("OVER_LIMIT".equals(check.get("result"))) {
            risks.add(D.map("level", "HIGH", "code", "OVER_LIMIT",
                    "message", "存在超标项，需说明理由或改选", "suggestion", "改选合规报价，或提交特批理由"));
        }
        if ("NEED_APPROVAL".equals(check.get("result"))) {
            risks.add(D.map("level", "MEDIUM", "code", "NEED_APPROVAL", "message", "需上级特批"));
        }
        if (Money.gt(total, remaining)) {
            risks.add(D.map("level", "MEDIUM", "code", "BUDGET_TIGHT",
                    "message", "部门预算余额不足（剩 " + Money.str(remaining) + "）"));
        }
        if (t.getConfirmedAt() == null) {
            risks.add(D.map("level", "INFO", "code", "NOT_CONFIRMED", "message", "尚未确认行程卡片"));
        }

        boolean confirmed = t.getConfirmedAt() != null;
        LinkedHashMap<String, Object> actions = new LinkedHashMap<>();
        List<Map<String, Object>> actionList = new ArrayList<>();
        actionList.add(D.map("action", "CONFIRM", "enabled", !confirmed, "requiresOpinion", false));
        actionList.add(D.map("action", "EDIT", "enabled", "DRAFT".equals(t.getStatus()), "requiresOpinion", false));
        actionList.add(D.map("action", "SUBMIT", "enabled", confirmed && "DRAFT".equals(t.getStatus()),
                "requiresOpinion", false,
                "reason", confirmed ? null : "需先确认行程卡片"));

        Map<String, Object> data = D.map(
                "tripId", t.getId(), "tripNo", t.getTripNo(), "status", t.getStatus(),
                "planCardVersion", t.getPlanCardVersion(), "generatedAt", LocalDateTime.now().toString(),
                "summary", D.map("origin", t.getOrigin(), "destination", t.getDestination(),
                        "cityLevel", t.getCityLevel(), "startDate", t.getStartDate(), "endDate", t.getEndDate(),
                        "days", days(t), "purpose", t.getPurpose()),
                "segments", segments,
                "offers", D.map("selected", segments.stream().filter(s -> s.get("quoteId") != null).findFirst().orElse(null),
                        "alternatives", List.of()),
                "compliance", check,
                "budget", D.map("budget", dept == null ? null : Money.str(dept.getBudgetAmount()),
                        "used", dept == null ? null : Money.str(dept.getBudgetUsed()),
                        "remaining", Money.str(remaining),
                        "afterThisTrip", Money.str(Money.sub(remaining, total))),
                "risks", risks,
                "actions", actionList);
        return data;
    }

    @Transactional
    public Map<String, Object> confirmPlanCard(Long id, Map<String, Object> body) {
        TripRequest t = require(id, true);
        int version = intOf(body.get("planCardVersion"), -1);
        if (version > 0 && t.getPlanCardVersion() != null && version != t.getPlanCardVersion()) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "行程卡片已更新，请刷新后重试");
        }
        Map<String, Object> check = checkPolicy(t);
        String result = String.valueOf(check.get("result"));
        boolean overLimit = "OVER_LIMIT".equals(result);
        if ("FORBIDDEN".equals(result)) {
            throw BizException.of(ErrorCode.POLICY_DENIED, "制度禁止，无法确认");
        }
        if (overLimit) {
            if (!Boolean.parseBoolean(String.valueOf(body.getOrDefault("acceptedOverLimit", false)))) {
                throw BizException.of(ErrorCode.POLICY_DENIED, "存在超标项，需确认接受超标或改选");
            }
            String reason = str(body.get("overLimitReason"));
            if (reason == null || reason.length() < 10) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "超标说明不少于 10 字");
            }
            t.setOverLimitReason(reason);
        }
        Map<String, Object> snapshot = D.map("tripId", t.getId(), "segments", segments(t),
                "compliance", check, "confirmedAt", LocalDateTime.now().toString(), "version", t.getPlanCardVersion());
        t.setSnapshotJson(Json.write(snapshot));
        t.setConfirmedAt(LocalDateTime.now());
        tripMapper.updateById(t);
        return D.map("tripId", id, "status", t.getStatus(), "snapshotId", "s_" + id,
                "confirmedAt", t.getConfirmedAt().toString(), "planCardVersion", t.getPlanCardVersion());
    }

    // ---------------- 常用模板 ----------------

    public Map<String, Object> listTemplates(String scope, int page, int size) {
        var q = Wrappers.<TripTemplate>lambdaQuery().orderByDesc(TripTemplate::getUsageCount);
        if ("MINE".equalsIgnoreCase(scope)) {
            q.eq(TripTemplate::getOwnerId, UserContext.userId());
        } else if ("PUBLIC".equalsIgnoreCase(scope)) {
            q.eq(TripTemplate::getVisibility, "PUBLIC");
        }
        var p = templateMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size), q);
        return D.map("list", p.getRecords().stream().map(this::templateView).toList(),
                "total", p.getTotal(), "page", page, "size", size);
    }

    public Map<String, Object> createTemplate(Map<String, Object> body) {
        TripTemplate t = new TripTemplate();
        t.setTenantId(UserContext.tenantId());
        t.setOwnerId(UserContext.userId());
        t.setName(str(body.getOrDefault("name", "未命名模板")));
        t.setPayloadJson(Json.write(body.get("payload") == null ? Map.of() : body.get("payload")));
        t.setVisibility(str(body.getOrDefault("visibility", "PRIVATE")));
        t.setUsageCount(0);
        t.setDeleted(0);
        templateMapper.insert(t);
        return templateView(t);
    }

    public Map<String, Object> updateTemplate(Long id, Map<String, Object> body) {
        TripTemplate t = templateMapper.selectById(id);
        if (t == null) {
            throw BizException.param("模板不存在");
        }
        if (!Objects.equals(t.getOwnerId(), UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能修改自己的模板");
        }
        if (body.get("name") != null) {
            t.setName(str(body.get("name")));
        }
        if (body.get("payload") != null) {
            t.setPayloadJson(Json.write(body.get("payload")));
        }
        if (body.get("visibility") != null) {
            t.setVisibility(str(body.get("visibility")));
        }
        templateMapper.updateById(t);
        return templateView(t);
    }

    public void deleteTemplate(Long id) {
        TripTemplate t = templateMapper.selectById(id);
        if (t == null) {
            return;
        }
        if (!Objects.equals(t.getOwnerId(), UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能删除自己的模板");
        }
        templateMapper.deleteById(id);
    }

    /** 一键复用：模板 payload → 草稿（由 draft 模块负责落库，这里返回预填槽位） */
    public Map<String, Object> applyTemplate(Long id) {
        TripTemplate t = templateMapper.selectById(id);
        if (t == null) {
            throw BizException.param("模板不存在");
        }
        t.setUsageCount(t.getUsageCount() == null ? 1 : t.getUsageCount() + 1);
        templateMapper.updateById(t);
        Map<String, Object> payload = Json.read(t.getPayloadJson(), new TypeReference<>() {
        });
        return D.map("templateId", id, "name", t.getName(), "prefilled", payload);
    }

    public Map<String, Object> templateFromTrip(Long tripId) {
        TripRequest t = require(tripId, true);
        Map<String, Object> payload = D.map(
                "trip.purpose", t.getPurpose(), "trip.origin", t.getOrigin(),
                "trip.destination", t.getDestination(), "trip.cityLevel", t.getCityLevel(),
                "trip.tripType", t.getTripType(),
                "trip.segments", segments(t));
        TripTemplate tpl = new TripTemplate();
        tpl.setTenantId(UserContext.tenantId());
        tpl.setOwnerId(UserContext.userId());
        tpl.setName(t.getDestination() + " 行程（来自 " + t.getTripNo() + "）");
        tpl.setPayloadJson(Json.write(payload));
        tpl.setVisibility("PRIVATE");
        tpl.setUsageCount(0);
        tpl.setDeleted(0);
        templateMapper.insert(tpl);
        return templateView(tpl);
    }

    // ---------------- 内部 ----------------

    public TripRequest require(Long id, boolean ownerCheck) {
        TripRequest t = tripMapper.selectById(id);
        if (t == null) {
            throw BizException.param("差旅申请不存在: " + id);
        }
        if (ownerCheck && !Objects.equals(t.getEmployeeId(), UserContext.userId())
                && !UserContext.get().isAdmin() && !UserContext.get().isApprover()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能查看自己的差旅");
        }
        return t;
    }

    public Map<String, Object> checkPolicy(TripRequest t) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> s : segments(t)) {
            Object price = s.get("price");
            if (price == null) {
                continue;
            }
            items.add(D.map("category", categoryOf(str(s.get("type"))), "amount", str(price),
                    "currency", str(s.getOrDefault("currency", "CNY"))));
        }
        if (items.isEmpty()) {
            items.add(D.map("category", "HOTEL", "amount", Money.str(t.getBudgetAmount()), "currency", "CNY"));
        }
        return policyService.check(t.getEmployeeId(), t.getTripType(),
                t.getCityLevel() == null ? "TIER_1" : t.getCityLevel(), items);
    }

    public List<Map<String, Object>> segments(TripRequest t) {
        if (t.getSegmentsJson() == null || t.getSegmentsJson().isBlank()) {
            return List.of();
        }
        return Json.read(t.getSegmentsJson(), new TypeReference<>() {
        });
    }

    private Map<String, Object> view(TripRequest t) {
        return D.map("tripId", t.getId(), "tripNo", t.getTripNo(), "purpose", t.getPurpose(),
                "tripType", t.getTripType(), "origin", t.getOrigin(), "destination", t.getDestination(),
                "cityLevel", t.getCityLevel(), "startDate", t.getStartDate(), "endDate", t.getEndDate(),
                "budgetAmount", t.getBudgetAmount(), "currency", t.getCurrency(), "status", t.getStatus(),
                "totalAmount", t.getTotalAmount(), "confirmedAt", t.getConfirmedAt(),
                "planCardVersion", t.getPlanCardVersion(), "overLimitReason", t.getOverLimitReason(),
                "segments", segments(t));
    }

    private Map<String, Object> templateView(TripTemplate t) {
        return D.map("templateId", t.getId(), "name", t.getName(), "visibility", t.getVisibility(),
                "usageCount", t.getUsageCount(),
                "payload", t.getPayloadJson() == null ? Map.of() : Json.read(t.getPayloadJson(), new TypeReference<>() {
                }));
    }

    private void requireStatus(TripRequest t, String expect) {
        if (!expect.equals(t.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态 " + t.getStatus() + " 不允许该操作");
        }
    }

    private String firstMessage(Map<String, Object> check) {
        Object v = check.get("violations");
        if (v instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> m) {
            return String.valueOf(m.get("message"));
        }
        return "";
    }

    private String categoryOf(String type) {
        return switch (type == null ? "" : type) {
            case "FLIGHT" -> "AIRFARE";
            case "HOTEL" -> "HOTEL";
            case "CAR", "TRAIN" -> "TRANSPORT";
            default -> "OTHER";
        };
    }

    private String cityLevelOf(String city) {
        if (city == null) {
            return "OTHER";
        }
        // 城市等级来自 airports.csv 静态真实数据集（TIER_1/TIER_2/OTHER/INTL），不再硬编码
        return airportDirectory.cityLevelOf(city);
    }

    private int days(TripRequest t) {
        if (t.getStartDate() == null || t.getEndDate() == null) {
            return 1;
        }
        return (int) (t.getEndDate().toEpochDay() - t.getStartDate().toEpochDay()) + 1;
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private int intOf(Object o, int def) {
        try {
            return o == null ? def : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private LocalDate date(Object o) {
        if (o == null || String.valueOf(o).isBlank()) {
            return null;
        }
        return LocalDate.parse(String.valueOf(o).substring(0, 10));
    }
}