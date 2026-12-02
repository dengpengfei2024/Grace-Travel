package com.tea.agent.module.ops;

import com.tea.agent.common.D;
import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "11.1 对账（只读）")
@RestController
@RequestMapping("/api/v1/ops")
@RequiredArgsConstructor
public class ReconciliationController {

    private final ReconciliationService reconciliationService;

    @Operation(summary = "按报销单号对账（报销单/费用项/发票/订单四处核对）")
    @GetMapping("/reconciliation")
    public Result<Map<String, Object>> byReport(@RequestParam String reportNo) {
        return Result.ok(reconciliationService.byReportNo(reportNo));
    }

    @Operation(summary = "按差旅单号对账")
    @GetMapping("/reconciliation/trip")
    public Result<Map<String, Object>> byTrip(@RequestParam String tripNo) {
        return Result.ok(reconciliationService.byTripNo(tripNo));
    }

    @Operation(summary = "未平账报销单清单")
    @GetMapping("/reconciliation/unbalanced")
    public Result<List<Map<String, Object>>> unbalanced(@RequestParam(defaultValue = "20") int limit) {
        return Result.ok(reconciliationService.unbalancedReports(limit));
    }

    @Operation(summary = "对账口径说明")
    @GetMapping("/reconciliation/schema")
    public Result<Map<String, Object>> schema() {
        return Result.ok(D.map(
                "readOnly", true,
                "note", "只暴露预定义只读查询，不接受任意 SQL（替代通用 MySQL MCP 的安全做法）",
                "rules", List.of(
                        D.map("code", "TOTAL_MISMATCH", "message", "报销单金额 ≠ 费用项合计"),
                        D.map("code", "MISSING_INVOICE", "message", "费用项无关联发票"),
                        D.map("code", "AMOUNT_MISMATCH", "message", "费用项金额 ≠ 发票金额"))));
    }
}