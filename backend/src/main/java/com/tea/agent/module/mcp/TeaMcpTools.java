package com.tea.agent.module.mcp;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tea.agent.common.D;
import com.tea.agent.common.Json;
import com.tea.agent.entity.BookingOrder;
import com.tea.agent.entity.Invoice;
import com.tea.agent.mapper.BookingOrderMapper;
import com.tea.agent.mapper.InvoiceMapper;
import com.tea.agent.module.approval.ApprovalFlowService;
import com.tea.agent.module.expense.ExpenseService;
import com.tea.agent.module.ops.ReconciliationService;
import com.tea.agent.module.policy.PolicyService;
import com.tea.agent.module.search.SearchService;
import com.tea.agent.module.trip.TripService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * MCP Server 暴露的只读工具，按 5 个命名空间组织（policy_ / supplier_ / booking_
 * / expense_ / invoice_ / reconcile_），写操作一律不暴露，避免外部绕过审批。
 * <p>
 * 与 Controller 复用同一套 Service；MCP 端点不在 /api 下，没有 JWT 上下文，
 * 因此这里对依赖 UserContext 的查询使用"演示员工"兜底（生产应由 MCP 透传 token）。
 */
@Component
@RequiredArgsConstructor
public class TeaMcpTools {

    private static final long DEMO_USER_ID = 1004L;
    private static final long DEMO_TENANT_ID = 1L;

    private final PolicyService policyService;
    private final SearchService searchService;
    private final TripService tripService;
    private final ApprovalFlowService approvalFlow;
    private final ExpenseService expenseService;
    private final ReconciliationService reconciliationService;
    private final BookingOrderMapper bookingOrderMapper;
    private final InvoiceMapper invoiceMapper;

    // ---------------- policy_* ----------------

    @Tool(name = "policy_check", description = "合规预检：按城市等级与费用类别返回 PASS/OVER_LIMIT/NEED_APPROVAL/FORBIDDEN、超标额与制度引用")
    public String policyCheck(@ToolParam(description = "城市等级 TIER_1/TIER_2/OTHER") String cityLevel,
                              @ToolParam(description = "类别 HOTEL/AIRFARE/MEAL/TRANSPORT") String category,
                              @ToolParam(description = "金额，如 800.00") String amount) {
        return Json.write(policyService.check(null, "DOMESTIC", cityLevel,
                List.of(D.map("category", category, "amount", amount, "currency", "CNY"))));
    }

    @Tool(name = "policy_explain", description = "解释差旅制度，返回带原文引用的答案；无依据时 degraded=true")
    public String policyExplain(@ToolParam(description = "问题") String question) {
        return Json.write(policyService.explain(question, Map.of()));
    }

    // ---------------- supplier_* ----------------

    @Tool(name = "supplier_search", description = "查询航班/酒店/用车报价（多供应商并行：Mock + Amadeus/Duffel 真实沙箱，可能部分超时降级）")
    public String supplierSearch(@ToolParam(description = "FLIGHT/HOTEL/CAR") String productType,
                                 @ToolParam(description = "城市或出发地（支持城市名或 IATA）") String city,
                                 @ToolParam(description = "日期 yyyy-MM-dd") String date) {
        return Json.write(searchService.search(productType,
                D.map("from", city, "to", city, "city", city, "date", date)));
    }

    @Tool(name = "supplier_compare", description = "对一次搜索结果做归一化比价（含税/行李/退改折算），返回可比价与推荐项")
    public String supplierCompare(@ToolParam(description = "searchId") String searchId) {
        return Json.write(searchService.compare(searchId, Map.of()));
    }

    // ---------------- booking_* ----------------

    @Tool(name = "booking_status", description = "按订单号查询预订状态与时间线（只读）")
    public String bookingStatus(@ToolParam(description = "订单号，如 BK20261119...") String orderNo) {
        BookingOrder o = bookingOrderMapper.selectOne(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getOrderNo, orderNo).last("limit 1"));
        if (o == null) {
            return Json.write(D.map("found", false, "orderNo", orderNo));
        }
        return Json.write(D.map("found", true, "orderNo", o.getOrderNo(), "status", o.getStatus(),
                "amount", o.getAmount(), "currency", o.getCurrency(),
                "paidAt", o.getPaidAt(), "timeline", Json.read(o.getTimelineJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<Map<String, Object>>>() {
                        })));
    }

    // ---------------- expense_* ----------------

    @Tool(name = "expense_preview", description = "一键报销预检（只读，不落库）：返回可报销金额、缺票清单、合规结论")
    public String expensePreview(@ToolParam(description = "差旅申请 ID") Long tripId) {
        return Json.write(expenseService.quickReimburse(tripId, true, null));
    }

    @Tool(name = "expense_missing_invoices", description = "缺票清单（按类别给出应开票金额与缺口）")
    public String expenseMissingInvoices(@ToolParam(description = "差旅申请 ID") Long tripId) {
        return Json.write(expenseService.missingInvoices(tripId, null));
    }

    // ---------------- invoice_* ----------------

    @Tool(name = "invoice_duplicate_check", description = "发票查重：同发票代码+号码是否已存在（只读）")
    public String invoiceDuplicateCheck(@ToolParam(description = "发票代码") String invoiceCode,
                                        @ToolParam(description = "发票号码") String invoiceNo) {
        Invoice inv = invoiceMapper.selectOne(Wrappers.<Invoice>lambdaQuery()
                .eq(Invoice::getInvoiceCode, invoiceCode)
                .eq(Invoice::getInvoiceNo, invoiceNo).last("limit 1"));
        return Json.write(D.map("duplicated", inv != null,
                "invoiceId", inv == null ? null : inv.getId(),
                "verifyStatus", inv == null ? null : inv.getVerifyStatus()));
    }

    // ---------------- reconcile_* ----------------

    @Tool(name = "reconcile_report", description = "对账（只读）：报销单金额 ↔ 费用项 ↔ 发票 ↔ 已支付订单，返回差异明细")
    public String reconcileReport(@ToolParam(description = "报销单号，如 EX20261119001") String reportNo) {
        return Json.write(reconciliationService.byReportNo(reportNo));
    }

    // ---------------- trip_* ----------------

    @Tool(name = "trip_list", description = "列出差旅申请（演示员工视角）")
    public String tripList() {
        return asDemoUser(() -> Json.write(tripService.list(null, 1, 10)));
    }

    @Tool(name = "pending_approvals", description = "列出当前用户待处理审批")
    public String pendingApprovals() {
        return asDemoUser(() -> Json.write(approvalFlow.pendingOf(UserContext.userId())
                .stream().map(approvalFlow::itemView).toList()));
    }

    /** MCP 端点没有 JWT：依赖 UserContext 的查询用演示员工兜底，用完清理，避免污染线程 */
    private String asDemoUser(Supplier<String> supplier) {
        boolean absent = UserContext.getOrNull() == null;
        if (absent) {
            UserContext.set(new UserContext.UserInfo(DEMO_USER_ID, DEMO_TENANT_ID, "EMPLOYEE", "MCP 调用", "10"));
        }
        try {
            return supplier.get();
        } finally {
            if (absent) {
                UserContext.clear();
            }
        }
    }
}