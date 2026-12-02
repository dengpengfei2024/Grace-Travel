package com.tea.agent.module.ops;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.Money;
import com.tea.agent.entity.BookingOrder;
import com.tea.agent.entity.ExpenseItem;
import com.tea.agent.entity.ExpenseReport;
import com.tea.agent.entity.Invoice;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.mapper.BookingOrderMapper;
import com.tea.agent.mapper.ExpenseItemMapper;
import com.tea.agent.mapper.ExpenseReportMapper;
import com.tea.agent.mapper.InvoiceMapper;
import com.tea.agent.mapper.TripRequestMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对账（替代"给模型一个 MySQL MCP"的危险做法）：
 * 只暴露预定义的只读查询，不接受任意 SQL，避免 prompt injection 直接执行 DROP/UPDATE。
 * 对账口径：报销单金额 ↔ 费用项合计 ↔ 发票合计 ↔ 已支付订单金额。
 */
@Service
@RequiredArgsConstructor
public class ReconciliationService {

    private final ExpenseReportMapper reportMapper;
    private final ExpenseItemMapper itemMapper;
    private final InvoiceMapper invoiceMapper;
    private final BookingOrderMapper bookingMapper;
    private final TripRequestMapper tripMapper;

    public Map<String, Object> byReportNo(String reportNo) {
        ExpenseReport report = reportMapper.selectOne(Wrappers.<ExpenseReport>lambdaQuery()
                .eq(ExpenseReport::getReportNo, reportNo).last("limit 1"));
        if (report == null) {
            throw BizException.param("报销单不存在: " + reportNo);
        }
        List<ExpenseItem> items = itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                .eq(ExpenseItem::getReportId, report.getId()));
        return build(report, items);
    }

    public Map<String, Object> byTripNo(String tripNo) {
        TripRequest trip = tripMapper.selectOne(Wrappers.<TripRequest>lambdaQuery()
                .eq(TripRequest::getTripNo, tripNo).last("limit 1"));
        if (trip == null) {
            throw BizException.param("差旅单不存在: " + tripNo);
        }
        ExpenseReport report = reportMapper.selectOne(Wrappers.<ExpenseReport>lambdaQuery()
                .eq(ExpenseReport::getTripId, trip.getId()).last("limit 1"));
        if (report == null) {
            return D.map("tripNo", tripNo, "reportNo", null, "balanced", false,
                    "diffs", List.of(D.map("type", "NO_REPORT", "message", "该差旅尚未生成报销单")));
        }
        return build(report, itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                .eq(ExpenseItem::getReportId, report.getId())));
    }

    private Map<String, Object> build(ExpenseReport report, List<ExpenseItem> items) {
        BigDecimal itemTotal = Money.ZERO;
        BigDecimal invoiceTotal = Money.ZERO;
        int withInvoice = 0;
        List<Map<String, Object>> diffList = new ArrayList<>();

        for (ExpenseItem it : items) {
            itemTotal = Money.add(itemTotal, it.getAmount());
            if (it.getInvoiceId() != null) {
                withInvoice++;
                Invoice inv = invoiceMapper.selectById(it.getInvoiceId());
                if (inv != null) {
                    invoiceTotal = Money.add(invoiceTotal, inv.getTotalAmount() == null
                            ? inv.getAmount() : inv.getTotalAmount());
                    if (inv.getAmount() != null && !Money.eq(inv.getAmount(), it.getAmount())) {
                        diffList.add(D.map("type", "AMOUNT_MISMATCH", "itemId", it.getId(),
                                "itemAmount", Money.str(it.getAmount()),
                                "invoiceAmount", Money.str(inv.getAmount()),
                                "message", "费用项与发票金额不一致"));
                    }
                }
            } else {
                diffList.add(D.map("type", "MISSING_INVOICE", "itemId", it.getId(),
                        "category", it.getCategory(), "amount", Money.str(it.getAmount()),
                        "message", "费用项没有关联发票"));
            }
        }

        BigDecimal bookedTotal = Money.ZERO;
        List<BookingOrder> orders = bookingMapper.selectList(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getTripId, report.getTripId())
                .in(BookingOrder::getStatus, "PAID", "CONFIRMED", "FULFILLED"));
        for (BookingOrder o : orders) {
            bookedTotal = Money.add(bookedTotal, o.getAmount());
        }

        boolean totalMatch = Money.eq(report.getTotalAmount(), itemTotal);
        if (!totalMatch) {
            diffList.add(D.map("type", "TOTAL_MISMATCH",
                    "reportTotal", Money.str(report.getTotalAmount()),
                    "itemTotal", Money.str(itemTotal),
                    "message", "报销单金额与费用项合计不一致"));
        }
        boolean balanced = totalMatch && diffList.isEmpty();

        Map<String, Object> result = D.map(
                "reportNo", report.getReportNo(),
                "reportStatus", report.getStatus(),
                "tripId", report.getTripId(),
                "reportTotal", Money.str(report.getTotalAmount()),
                "itemTotal", Money.str(itemTotal),
                "invoiceTotal", Money.str(invoiceTotal),
                "bookedTotal", Money.str(bookedTotal),
                "itemCount", items.size(),
                "invoiceCoveredCount", withInvoice,
                "currency", report.getCurrency(),
                "balanced", balanced,
                "diffs", diffList,
                "checkedAt", java.time.LocalDateTime.now().toString());
        return result;
    }

    /** 只读清单：供财务工作台/对账页使用（不含任何写操作） */
    public List<Map<String, Object>> unbalancedReports(int limit) {
        List<ExpenseReport> reports = reportMapper.selectList(Wrappers.<ExpenseReport>lambdaQuery()
                .in(ExpenseReport::getStatus, "APPROVING", "APPROVED", "NEED_SUPPLEMENT")
                .orderByDesc(ExpenseReport::getCreatedAt).last("limit " + Math.min(limit, 100)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExpenseReport r : reports) {
            Map<String, Object> rec = build(r, itemMapper.selectList(Wrappers.<ExpenseItem>lambdaQuery()
                    .eq(ExpenseItem::getReportId, r.getId())));
            if (!Boolean.TRUE.equals(rec.get("balanced"))) {
                out.add(D.map("reportNo", r.getReportNo(), "reportStatus", r.getStatus(),
                        "diffCount", ((List<?>) rec.get("diffs")).size(), "diffs", rec.get("diffs")));
            }
        }
        return out;
    }
}