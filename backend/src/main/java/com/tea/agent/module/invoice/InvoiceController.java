package com.tea.agent.module.invoice;

import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@Tag(name = "10 发票")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;

    @Operation(summary = "上传发票（OCR 可降级，字段可人工补录）")
    @PostMapping("/invoices/upload")
    public Result<Map<String, Object>> upload(@RequestParam("file") MultipartFile file,
                                              @RequestParam(required = false) String invoiceType,
                                              @RequestParam(required = false) String invoiceCode,
                                              @RequestParam(required = false) String invoiceNo,
                                              @RequestParam(required = false) String amount,
                                              @RequestParam(required = false) String taxAmount,
                                              @RequestParam(required = false) String totalAmount,
                                              @RequestParam(required = false) String issueDate) {
        Map<String, Object> manual = new java.util.LinkedHashMap<>();
        if (invoiceCode != null) {
            manual.put("invoiceCode", invoiceCode);
        }
        if (invoiceNo != null) {
            manual.put("invoiceNo", invoiceNo);
        }
        if (amount != null) {
            manual.put("amount", amount);
        }
        if (taxAmount != null) {
            manual.put("taxAmount", taxAmount);
        }
        if (totalAmount != null) {
            manual.put("totalAmount", totalAmount);
        }
        if (issueDate != null) {
            manual.put("issueDate", issueDate);
        }
        return Result.ok(invoiceService.upload(file, invoiceType, manual));
    }

    @Operation(summary = "查验 + 查重（invoiceCode + invoiceNo 唯一）")
    @PostMapping("/invoices/verify")
    public Result<Map<String, Object>> verify(@RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<Object>) body.get("invoiceIds")).stream()
                .map(o -> Long.valueOf(String.valueOf(o))).toList();
        return Result.ok(invoiceService.verify(ids));
    }

    @Operation(summary = "发票列表")
    @GetMapping("/invoices")
    public Result<PageResult<Map<String, Object>>> list(@RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return Result.ok(invoiceService.list(page, Math.min(size, 100)));
    }
}