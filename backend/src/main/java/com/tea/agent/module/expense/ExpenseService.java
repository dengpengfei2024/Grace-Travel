package com.tea.agent.module.expense;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.common.PageResult;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.BookingOrder;
import com.tea.agent.entity.ExpenseItem;
import com.tea.agent.entity.ExpenseReport;
import com.tea.agent.entity.Invoice;
import com.tea.agent.entity.SupplementRequest;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.BookingOrderMapper;
import com.tea.agent.mapper.ExpenseItemMapper;
import com.tea.agent.mapper.ExpenseReportMapper;
import com.tea.agent.mapper.InvoiceMapper;
import com.tea.agent.mapper.SupplementRequestMapper;
import com.tea.agent.mapper.TripRequestMapper;
import com.tea.agent.module.approval.ApprovalActionService;
import com.tea.agent.module.approval.ApprovalFlowService;
import com.tea.agent.module.policy.PolicyService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/** 报销域：归集 → 单据 → 明细 → 提交审批 → 补充要求/发票问题 → 导出 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpenseService {

    private final ExpenseReportMapper reportMapper;
    private final ExpenseItemMapper itemMapper;
    private final TripRequestMapper tripMapper;
    private final BookingOrderMapper bookingMapper;
    private final InvoiceMapper invoiceMapper;
    private final SupplementRequestMapper supplementMapper;
    private final PolicyService policyService;
    private final ApprovalFlowService flowService;
    private final ApprovalActionService actionService;
    private final ExportService exportService;
    private final EventBus eventBus;
    private final CacheOps cache;
    private final AppProps props;

    // ---------------- 生成报销单（按 tripId 幂等） ----------------

    @Transactional
    public Map<String, Object> createReport(Long tripId, boolean autoCollect, List<Long> invoiceIds) {
        ExpenseReport exists = reportMapper.selectOne(Wrappers.<ExpenseReport>lambdaQuery()
                .eq(ExpenseReport::getTripId, tripId).last("limit 1"));
        if (exists != null) {
            return detail(exists.getId());
        }
        TripRequest trip = tripMapper.selectById(tripId);
        if (trip == null) {
            throw BizException.param("差旅申请不存在: " + tripId);
        }
        if (!Objects.equals(trip.getEmployeeId(), UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能为自己的差旅报销");
        }

        ExpenseReport r = new ExpenseReport();
        r.setTenantId(UserContext.tenantId());
        r.setReportNo("EX" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000)));
        r.setEmployeeId(trip.getEmployeeId());
        r.setTripId(tripId);
        r.setCurrency(trip.getCurrency() == null ? "CNY" : trip.getCurrency());
        r.setStatus("DRAFT");
        r.setTotalAmount(Money.ZERO);
        reportMapper.insert(r);

        if (autoCollect) {
            collect(r, trip, invoiceIds);
        }
        recomputeTotal(r);
        eventBus.publish(EventBus.EventTypes.EXPENSE_GENERATED, D.map("reportId", r.getId(), "tripId", tripId));
        return detail(r.getId());
    }

    private void collect(ExpenseReport report, TripRequest trip, List<Long> invoiceIds) {
        List<Map<String, Object>> segments = trip.getSegmentsJson() == null ? List.of()
                : Json.read(trip.getSegmentsJson(), new TypeReference<>() {
        });
        for (Map<String, Object> s : segments) {
            if (s.get("price") == null) {
                continue;
            }
            ExpenseItem it = new ExpenseItem();
            it.setTenantId(report.getTenantId());
            it.setReportId(report.getId());
            it.setCategory(categoryOf(String.valueOf(s.get("type"))));
            it.setAmount(Money.of(String.valueOf(s.get("price"))));
            it.setCurrency(report.getCurrency());
            it.setExpenseDate(trip.getStartDate());
            it.setSource("TRIP");
            it.setRemark(s.get("supplier") == null ? null : "自动归集：" + s.get("supplier"));
            itemMapper.insert(it);
        }
        // 订单金额补充归集
        List<BookingOrder> orders = bookingMapper.selectList(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getTripId, trip.getId()).in(BookingOrder::getStatus, "PAID", "CONFIRMED", "FULFILLED"));
        for (BookingOrder o : orders) {
            if (segments.stream().anyMatch(s -> String.valueOf(s.get("quoteId")).equals(o.getQuoteId()))) {
                continue;
            }
            ExpenseItem it = new ExpenseItem();
            it.setTenantId(report.getTenantId());
            it.setReportId(report.getId());
            it.setCategory("OTHER");
            it.setAmount(o.getAmount());
            it.setCurrency(o.getCurrency());
            it.setExpenseDate(trip.getStartDate());
            it.setSource("TRIP");
            it.setRemark("订单 " + o.getOrderNo());
            itemMapper.insert(it);
        }
        if (invoiceIds != null) {
            for (Long invoiceId : invoiceIds) {
                Invoice inv = invoiceMapper.selectById(invoiceId);
                if (inv == null) {
                    continue;
                }
                ExpenseItem it = new ExpenseItem();
                it.setTenantId(report.getTenantId());
                it.setReportId(report.getId());
                it.setCategory("OTHER");
                it.setAmount(inv.getAmount());
                it.setCurrency(report.getCurrency());
                it.setExpenseDate(inv.getIssueDate());
                it.setInvoiceId(invoiceId);
                it.setSource("MANUAL");
                itemMapper.insert(it);
            }
        }
    }

    public PageResult<Map<String, Object>> list(String status, int page, int size) {
        var p = reportMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<ExpenseReport>lambdaQuery()
                        .eq(ExpenseReport::getEmployeeId, UserContext.userId())
                        .eq(status != null && !status.isBlank(), ExpenseReport::getStatus, status)
                        .orderByDesc(ExpenseReport::getCreatedAt));
        return PageResult.of(p.getRecords().stream().map(this::view).toList(), p.getTotal(), page, size);
    }

    public Map<String, Object> detail(Long id) {
        ExpenseReport r = require(id);
        Map<String, Object> m = view(r);
        m.put("items", itemsOf(id));
        m.put("supplements", supplements(id));
        m.put("invoiceIssues", invoiceIssues(id));
        m.put("approvals", flowService.itemsOf("EXPENSE", id));
        return m;
    }

    public List<Map<String, Object>> itemsOf(Long reportId) {
        return itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                        .eq(ExpenseItem::getReportId, reportId).orderByAsc(ExpenseItem::getCreatedAt))
                .stream().map(this::itemView).toList();
    }

    @Transactional
    public Map<String, Object> updateReport(Long id, Map<String, Object> body) {
        ExpenseReport r = require(id);
        requireStatus(r, "DRAFT");
        if (body.get("overLimitReason") != null) {
            r.setOverLimitReason(String.valueOf(body.get("overLimitReason")));
        }
        reportMapper.updateById(r);
        return detail(id);
    }

    @Transactional
    public Map<String, Object> addItem(Long id, Map<String, Object> body) {
        ExpenseReport r = require(id);
        requireStatus(r, "DRAFT");
        ExpenseItem it = new ExpenseItem();
        it.setTenantId(r.getTenantId());
        it.setReportId(id);
        it.setCategory(String.valueOf(body.getOrDefault("category", "OTHER")));
        it.setAmount(Money.of(String.valueOf(body.get("amount"))));
        it.setCurrency(String.valueOf(body.getOrDefault("currency", r.getCurrency())));
        it.setExpenseDate(body.get("date") == null ? LocalDate.now() : LocalDate.parse(String.valueOf(body.get("date"))));
        it.setInvoiceId(body.get("invoiceId") == null ? null : Long.valueOf(String.valueOf(body.get("invoiceId"))));
        it.setSource("MANUAL");
        it.setRemark(body.get("remark") == null ? null : String.valueOf(body.get("remark")));
        itemMapper.insert(it);
        recomputeTotal(r);
        return itemView(it);
    }

    @Transactional
    public Map<String, Object> updateItem(Long itemId, Map<String, Object> body) {
        ExpenseItem it = itemMapper.selectById(itemId);
        if (it == null) {
            throw BizException.param("费用项不存在");
        }
        ExpenseReport r = require(it.getReportId());
        requireStatus(r, "DRAFT");
        if (body.get("amount") != null) {
            it.setAmount(Money.of(String.valueOf(body.get("amount"))));
        }
        if (body.get("category") != null) {
            it.setCategory(String.valueOf(body.get("category")));
        }
        if (body.get("remark") != null) {
            it.setRemark(String.valueOf(body.get("remark")));
        }
        if (body.get("invoiceId") != null) {
            it.setInvoiceId(Long.valueOf(String.valueOf(body.get("invoiceId"))));
        }
        itemMapper.updateById(it);
        recomputeTotal(r);
        return itemView(it);
    }

    @Transactional
    public void deleteItem(Long itemId) {
        ExpenseItem it = itemMapper.selectById(itemId);
        if (it == null) {
            return;
        }
        ExpenseReport r = require(it.getReportId());
        requireStatus(r, "DRAFT");
        itemMapper.deleteById(itemId);
        recomputeTotal(r);
    }

    // ---------------- 提交 / 撤回 ----------------

    @Transactional
    public Map<String, Object> submit(Long id) {
        ExpenseReport r = require(id);
        if (!List.of("DRAFT", "RETURNED").contains(r.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态不可提交：" + r.getStatus());
        }
        List<ExpenseItem> items = itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                .eq(ExpenseItem::getReportId, id));
        if (items.isEmpty()) {
            throw BizException.param("报销单没有费用项");
        }
        long blocking = items.stream().filter(i -> "BLOCK".equals(i.getIssueSeverity()) && !"RESOLVED".equals(i.getIssueStatus())).count();
        if (blocking > 0) {
            throw BizException.of(ErrorCode.POLICY_DENIED, "存在未解决的发票问题，不可提交");
        }
        Map<String, Object> check = checkPolicy(r, items);
        if ("FORBIDDEN".equals(check.get("result"))) {
            throw BizException.of(ErrorCode.POLICY_DENIED, "制度禁止");
        }
        if ("OVER_LIMIT".equals(check.get("result")) && (r.getOverLimitReason() == null || r.getOverLimitReason().isBlank())) {
            throw BizException.of(ErrorCode.POLICY_DENIED, "存在超标项，请填写超标说明后再提交");
        }
        var item = flowService.start("EXPENSE", r.getId(), r.getReportNo(), r.getEmployeeId(),
                r.getTotalAmount(), check, "TIER_1");
        r.setStatus("APPROVING");
        r.setSubmittedAt(LocalDateTime.now());
        reportMapper.updateById(r);
        return D.map("reportId", id, "status", r.getStatus(), "approvalId", item.getId(),
                "autoApproved", item.getAutoDecided(), "policyCheck", check);
    }

    @Transactional
    public Map<String, Object> approve(Long id, String action, String remark) {
        var items = flowService.itemsOf("EXPENSE", id);
        if (items.isEmpty()) {
            throw BizException.param("该报销单没有审批节点");
        }
        Long approvalId = Long.valueOf(String.valueOf(items.get(items.size() - 1).get("approvalId")));
        return actionService.act(approvalId, null,
                D.map("action", action, "opinion", D.map("content", remark == null ? "同意" : remark)));
    }

    @Transactional
    public Map<String, Object> withdraw(Long id) {
        ExpenseReport r = require(id);
        if (!"APPROVING".equals(r.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "仅审批中可撤回");
        }
        flowService.closeOf("EXPENSE", id);
        r.setStatus("DRAFT");
        reportMapper.updateById(r);
        return D.map("reportId", id, "status", r.getStatus());
    }

    // ---------------- 一键报销 / 缺票 ----------------

    public Map<String, Object> quickReimburse(Long tripId, boolean dryRun, List<Long> invoiceIds) {
        TripRequest trip = tripMapper.selectById(tripId);
        if (trip == null) {
            throw BizException.param("差旅申请不存在");
        }
        Map<String, Object> preview = previewItems(trip);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) preview.get("items");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> missing = (List<Map<String, Object>>) preview.get("missingInvoices");
        BigDecimal total = Money.ZERO;
        for (Map<String, Object> it : items) {
            total = Money.add(total, Money.of(String.valueOf(it.get("amount"))));
        }
        Map<String, Object> check = policyService.check(trip.getEmployeeId(),
                trip.getTripType(), trip.getCityLevel() == null ? "TIER_1" : trip.getCityLevel(), items);
        Map<String, Object> data = D.map("tripId", tripId, "reportId", null, "dryRun", dryRun,
                "canSubmit", missing.isEmpty(), "totalAmount", Money.str(total), "currency", trip.getCurrency(),
                "items", items, "missingInvoices", missing,
                "blockers", missing.isEmpty() ? List.of()
                        : List.of(D.map("code", "INVOICE_MISSING", "message", "缺少发票 " + missing.size() + " 项")),
                "policyCheck", check);
        if (dryRun) {
            return data;
        }
        Map<String, Object> created = createReport(tripId, true, invoiceIds);
        data.put("reportId", created.get("reportId"));
        return data;
    }

    private Map<String, Object> previewItems(TripRequest trip) {
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> missing = new ArrayList<>();
        List<Map<String, Object>> segments = trip.getSegmentsJson() == null ? List.of()
                : Json.read(trip.getSegmentsJson(), new TypeReference<>() {
        });
        for (Map<String, Object> s : segments) {
            if (s.get("price") == null) {
                continue;
            }
            String category = categoryOf(String.valueOf(s.get("type")));
            BigDecimal amount = Money.of(String.valueOf(s.get("price")));
            items.add(D.map("category", category, "amount", Money.str(amount), "source", "TRIP",
                    "invoiceMatched", "HOTEL".equals(category)));
            if (!"HOTEL".equals(category)) {
                missing.add(D.map("category", category, "expectedAmount", Money.str(amount),
                        "matchedAmount", "0.00", "gapAmount", Money.str(amount),
                        "reason", "行程期内未匹配到发票",
                        "suggestion", "补传发票或说明不可开票原因", "invoicable", true));
            }
        }
        if (items.isEmpty()) {
            items.add(D.map("category", "HOTEL", "amount", Money.str(trip.getBudgetAmount()), "source", "TRIP",
                    "invoiceMatched", false));
        }
        return D.map("items", items, "missingInvoices", missing);
    }

    public Map<String, Object> missingInvoices(Long tripId, Long reportId) {
        TripRequest trip = tripMapper.selectById(tripId);
        if (trip == null) {
            throw BizException.param("差旅申请不存在");
        }
        Map<String, Object> preview = previewItems(trip);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> missing = (List<Map<String, Object>>) preview.get("missingInvoices");
        BigDecimal gap = Money.ZERO;
        for (Map<String, Object> m : missing) {
            gap = Money.add(gap, Money.of(String.valueOf(m.get("gapAmount"))));
        }
        return D.map("tripId", tripId, "reportId", reportId, "generatedAt", LocalDateTime.now().toString(),
                "items", missing, "summary", D.map("totalGap", Money.str(gap),
                        "blocking", !missing.isEmpty(), "currency", trip.getCurrency()));
    }

    public Map<String, Object> remind(Long reportId, List<String> channels, String message) {
        require(reportId);
        String key = "remind:expense:" + reportId;
        if (cache.exists(key)) {
            throw BizException.of(ErrorCode.TOO_FREQUENT, "同一报销单 4 小时内只能提醒一次");
        }
        cache.set(key, "1", Duration.ofHours(4));
        eventBus.publish(EventBus.EventTypes.OPINION_CREATED, D.map("reportId", reportId,
                "content", message == null ? "请尽快补充发票" : message));
        return D.map("remindId", "rm_" + System.currentTimeMillis(),
                "channels", channels == null || channels.isEmpty() ? List.of("INAPP") : channels,
                "sentAt", LocalDateTime.now().toString(),
                "nextAllowedAt", LocalDateTime.now().plusHours(4).toString());
    }

    // ---------------- 财务补充要求 ----------------

    @Transactional
    public Map<String, Object> createSupplement(Long reportId, Map<String, Object> body) {
        ExpenseReport r = require(reportId);
        if (!"APPROVING".equals(r.getStatus()) && !"SUBMITTED".equals(r.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "仅审批中可发起补充要求");
        }
        long open = supplementMapper.selectCount(Wrappers.<SupplementRequest>lambdaQuery()
                .eq(SupplementRequest::getReportId, reportId).eq(SupplementRequest::getStatus, "REQUESTED"));
        if (open >= 3) {
            throw BizException.param("未关闭的补充要求已达上限 3 条");
        }
        SupplementRequest s = new SupplementRequest();
        s.setTenantId(r.getTenantId());
        s.setReportId(reportId);
        s.setItemsJson(Json.write(body.getOrDefault("items", List.of())));
        s.setDueAt(LocalDateTime.now().plusDays(3));
        s.setStatus("REQUESTED");
        s.setCreatedBy(UserContext.userId());
        s.setRemark(body.get("remark") == null ? null : String.valueOf(body.get("remark")));
        s.setExtendCount(0);
        supplementMapper.insert(s);

        boolean blocking = body.get("blocking") == null || Boolean.parseBoolean(String.valueOf(body.get("blocking")));
        if (blocking) {
            r.setStatus("NEED_SUPPLEMENT");
            reportMapper.updateById(r);
        }
        eventBus.publish(EventBus.EventTypes.SUPPLEMENT_REQUESTED,
                D.map("reportId", reportId, "supplementId", s.getId()));
        return D.map("supplementId", s.getId(), "reportStatus", r.getStatus(),
                "dueAt", s.getDueAt().toString(), "notified", List.of(r.getEmployeeId()));
    }

    @Transactional
    public Map<String, Object> submitSupplement(Long reportId, Long supplementId, Map<String, Object> body) {
        SupplementRequest s = supplementMapper.selectById(supplementId);
        if (s == null || !s.getReportId().equals(reportId)) {
            throw BizException.param("补充要求不存在");
        }
        if ("EXPIRED".equals(s.getStatus())) {
            throw BizException.of(ErrorCode.SUPPLEMENT_EXPIRED);
        }
        s.setStatus("SUBMITTED");
        s.setSubmittedAt(LocalDateTime.now());
        supplementMapper.updateById(s);

        ExpenseReport r = require(reportId);
        r.setStatus("APPROVING");
        reportMapper.updateById(r);
        eventBus.publish(EventBus.EventTypes.SUPPLEMENT_SUBMITTED,
                D.map("reportId", reportId, "supplementId", supplementId));
        return D.map("supplementId", supplementId, "status", s.getStatus(),
                "reportStatus", r.getStatus(), "resubmittedAt", s.getSubmittedAt().toString(),
                "policyRecheck", checkPolicy(r, itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                        .eq(ExpenseItem::getReportId, reportId))));
    }

    public List<Map<String, Object>> supplements(Long reportId) {
        return supplementMapper.selectList(Wrappers.<SupplementRequest>lambdaQuery()
                        .eq(SupplementRequest::getReportId, reportId).orderByDesc(SupplementRequest::getCreatedAt))
                .stream().map(s -> D.map("supplementId", s.getId(), "items",
                        Json.read(s.getItemsJson(), new TypeReference<>() {
                        }),
                        "dueAt", s.getDueAt(), "status", s.getStatus(),
                        "createdAt", s.getCreatedAt(), "submittedAt", s.getSubmittedAt())).toList();
    }

    // ---------------- 发票问题 ----------------

    @Transactional
    public Map<String, Object> createInvoiceIssue(Long reportId, Map<String, Object> body) {
        ExpenseReport r = require(reportId);
        Long itemId = Long.valueOf(String.valueOf(body.get("itemId")));
        ExpenseItem it = itemMapper.selectById(itemId);
        if (it == null || !it.getReportId().equals(reportId)) {
            throw BizException.param("费用项不存在");
        }
        String issueType = String.valueOf(body.getOrDefault("issueType", "MISSING"));
        String severity = String.valueOf(body.getOrDefault("severity", "WARN"));
        it.setIssueType(issueType);
        it.setIssueSeverity(severity);
        it.setIssueRemark(String.valueOf(body.getOrDefault("remark", "")));
        it.setIssueStatus("OPEN");
        itemMapper.updateById(it);
        if ("BLOCK".equals(severity)) {
            r.setStatus("NEED_SUPPLEMENT");
            reportMapper.updateById(r);
        }
        eventBus.publish(EventBus.EventTypes.OPINION_CREATED,
                D.map("reportId", reportId, "invoiceId", it.getInvoiceId(), "issueType", issueType));
        return D.map("issueId", it.getId(), "reportStatus", r.getStatus(), "severity", severity,
                "notified", List.of(r.getEmployeeId()));
    }

    public List<Map<String, Object>> invoiceIssues(Long reportId) {
        return itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                        .eq(ExpenseItem::getReportId, reportId).isNotNull(ExpenseItem::getIssueType))
                .stream().map(i -> D.map("issueId", i.getId(), "itemId", i.getId(), "invoiceId", i.getInvoiceId(),
                        "issueType", i.getIssueType(), "severity", i.getIssueSeverity(),
                        "remark", i.getIssueRemark(), "status", i.getIssueStatus(),
                        "createdAt", i.getCreatedAt())).toList();
    }

    // ---------------- 导出 ----------------

    public byte[] export(Long id, String format) {
        ExpenseReport r = require(id);
        List<ExpenseItem> items = itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                .eq(ExpenseItem::getReportId, id).orderByAsc(ExpenseItem::getCreatedAt));
        if ("PDF".equalsIgnoreCase(format)) {
            return exportService.pdf(r, items);
        }
        return exportService.xlsx(r, items);
    }

    // ---------------- 内部 ----------------

    private Map<String, Object> checkPolicy(ExpenseReport r, List<ExpenseItem> items) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (ExpenseItem it : items) {
            payload.add(D.map("category", it.getCategory(), "amount", Money.str(it.getAmount()),
                    "currency", it.getCurrency()));
        }
        return policyService.check(r.getEmployeeId(), "DOMESTIC", "TIER_1", payload);
    }

    private void recomputeTotal(ExpenseReport r) {
        List<ExpenseItem> items = itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                .eq(ExpenseItem::getReportId, r.getId()));
        BigDecimal total = Money.ZERO;
        for (ExpenseItem it : items) {
            total = Money.add(total, it.getAmount());
        }
        r.setTotalAmount(total);
        reportMapper.updateById(r);
    }

    private ExpenseReport require(Long id) {
        ExpenseReport r = reportMapper.selectById(id);
        if (r == null) {
            throw BizException.param("报销单不存在: " + id);
        }
        if (!Objects.equals(r.getEmployeeId(), UserContext.userId()) && !UserContext.get().isAdmin()
                && !UserContext.get().isFinance()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "无权访问该报销单");
        }
        return r;
    }

    private void requireStatus(ExpenseReport r, String status) {
        if (!status.equals(r.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态 " + r.getStatus() + " 不允许该操作");
        }
    }

    private Map<String, Object> view(ExpenseReport r) {
        return D.map("reportId", r.getId(), "reportNo", r.getReportNo(), "employeeId", r.getEmployeeId(),
                "tripId", r.getTripId(), "totalAmount", r.getTotalAmount(), "currency", r.getCurrency(),
                "status", r.getStatus(), "overLimitReason", r.getOverLimitReason(),
                "submittedAt", r.getSubmittedAt(), "approvedAt", r.getApprovedAt());
    }

    private Map<String, Object> itemView(ExpenseItem it) {
        return D.map("itemId", it.getId(), "category", it.getCategory(), "amount", it.getAmount(),
                "currency", it.getCurrency(), "expenseDate", it.getExpenseDate(),
                "invoiceId", it.getInvoiceId(), "source", it.getSource(),
                "issueType", it.getIssueType(), "issueSeverity", it.getIssueSeverity(),
                "issueStatus", it.getIssueStatus(), "remark", it.getRemark());
    }

    private String categoryOf(String type) {
        return switch (type == null ? "" : type) {
            case "FLIGHT" -> "AIRFARE";
            case "HOTEL" -> "HOTEL";
            case "CAR", "TRAIN" -> "TRANSPORT";
            default -> "OTHER";
        };
    }
}