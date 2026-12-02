package com.tea.agent.module.expense;

import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "09 报销")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ExpenseController {

    private final ExpenseService expenseService;

    public record CreateBody(Long tripId, Boolean autoCollect, List<Long> invoiceIds) {
    }

    @Operation(summary = "生成报销单（按 tripId 幂等）")
    @PostMapping("/expenses/reports")
    public Result<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        Long tripId = body.get("tripId") == null ? null : Long.valueOf(String.valueOf(body.get("tripId")));
        boolean auto = body.get("autoCollect") == null || Boolean.parseBoolean(String.valueOf(body.get("autoCollect")));
        @SuppressWarnings("unchecked")
        List<Long> invoiceIds = body.get("invoiceIds") instanceof List<?> l
                ? l.stream().map(o -> Long.valueOf(String.valueOf(o))).toList() : null;
        return Result.ok(expenseService.createReport(tripId, auto, invoiceIds));
    }

    @Operation(summary = "报销单列表")
    @GetMapping("/expenses/reports")
    public Result<PageResult<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return Result.ok(expenseService.list(status, page, Math.min(size, 100)));
    }

    @Operation(summary = "报销单详情")
    @GetMapping("/expenses/reports/{id}")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(expenseService.detail(id));
    }

    @Operation(summary = "编辑报销单（仅 DRAFT）")
    @PutMapping("/expenses/reports/{id}")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.updateReport(id, body));
    }

    @Operation(summary = "新增费用项")
    @PostMapping("/expenses/reports/{id}/items")
    public Result<Map<String, Object>> addItem(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.addItem(id, body));
    }

    @Operation(summary = "修改费用项")
    @PutMapping("/expenses/items/{id}")
    public Result<Map<String, Object>> updateItem(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.updateItem(id, body));
    }

    @Operation(summary = "删除费用项")
    @DeleteMapping("/expenses/items/{id}")
    public Result<Void> deleteItem(@PathVariable Long id) {
        expenseService.deleteItem(id);
        return Result.ok();
    }

    @Operation(summary = "提交报销审批（自动跑制度校验）")
    @PostMapping("/expenses/reports/{id}/submit")
    public Result<Map<String, Object>> submit(@PathVariable Long id) {
        return Result.ok(expenseService.submit(id));
    }

    @Operation(summary = "报销审批（兼容入口）")
    @PostMapping("/expenses/reports/{id}/approve")
    public Result<Map<String, Object>> approve(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        String action = body == null ? "APPROVE" : String.valueOf(body.getOrDefault("action", "APPROVE"));
        String remark = body == null ? null : String.valueOf(body.getOrDefault("remark", "同意"));
        return Result.ok(expenseService.approve(id, action, remark));
    }

    @Operation(summary = "撤回（审批中）")
    @PostMapping("/expenses/reports/{id}/withdraw")
    public Result<Map<String, Object>> withdraw(@PathVariable Long id) {
        return Result.ok(expenseService.withdraw(id));
    }

    @Operation(summary = "导出报销单（PDF / XLSX）")
    @GetMapping("/expenses/reports/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
                                         @RequestParam(defaultValue = "XLSX") String format) {
        byte[] bytes = expenseService.export(id, format);
        String ext = "PDF".equalsIgnoreCase(format) ? "pdf" : "xlsx";
        MediaType type = "PDF".equalsIgnoreCase(format) ? MediaType.APPLICATION_PDF
                : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=expense-" + id + "." + ext)
                .contentType(type)
                .body(bytes);
    }

    // ---------- v1.1 一键报销 / 缺票 ----------

    @Operation(summary = "一键报销（dryRun 预检 / 落库）")
    @PostMapping("/employee/trips/{tripId}/quick-reimburse")
    public Result<Map<String, Object>> quick(@PathVariable Long tripId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        boolean dryRun = body == null || body.get("dryRun") == null
                || Boolean.parseBoolean(String.valueOf(body.get("dryRun")));
        return Result.ok(expenseService.quickReimburse(tripId, dryRun, null));
    }

    @Operation(summary = "缺票清单")
    @GetMapping("/employee/expenses/missing-invoices")
    public Result<Map<String, Object>> missing(@RequestParam Long tripId,
                                               @RequestParam(required = false) Long reportId) {
        return Result.ok(expenseService.missingInvoices(tripId, reportId));
    }

    @Operation(summary = "缺票提醒（4h 节流）")
    @PostMapping("/expenses/reports/{id}/remind")
    public Result<Map<String, Object>> remind(@PathVariable Long id,
                                              @RequestBody(required = false) Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<String> channels = body != null && body.get("channels") instanceof List<?> l
                ? l.stream().map(String::valueOf).toList() : List.of("INAPP");
        return Result.ok(expenseService.remind(id, channels,
                body == null ? null : (String) body.get("message")));
    }

    // ---------- v1.1 财务补充要求 / 发票问题 ----------

    @Operation(summary = "发起补充要求（blocking 时挂起）")
    @PostMapping("/expenses/reports/{id}/supplement-requests")
    public Result<Map<String, Object>> createSupplement(@PathVariable Long id,
                                                        @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.createSupplement(id, body));
    }

    @Operation(summary = "提交补充材料（回原节点）")
    @PostMapping("/expenses/reports/{id}/supplement-requests/{sid}/submit")
    public Result<Map<String, Object>> submitSupplement(@PathVariable Long id,
                                                        @PathVariable Long sid,
                                                        @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.submitSupplement(id, sid, body));
    }

    @Operation(summary = "补充要求列表")
    @GetMapping("/expenses/reports/{id}/supplement-requests")
    public Result<List<Map<String, Object>>> supplements(@PathVariable Long id) {
        return Result.ok(expenseService.supplements(id));
    }

    @Operation(summary = "登记发票问题")
    @PostMapping("/expenses/reports/{id}/invoice-issues")
    public Result<Map<String, Object>> createIssue(@PathVariable Long id,
                                                   @RequestBody Map<String, Object> body) {
        return Result.ok(expenseService.createInvoiceIssue(id, body));
    }

    @Operation(summary = "发票问题列表")
    @GetMapping("/expenses/reports/{id}/invoice-issues")
    public Result<List<Map<String, Object>>> issues(@PathVariable Long id) {
        return Result.ok(expenseService.invoiceIssues(id));
    }
}