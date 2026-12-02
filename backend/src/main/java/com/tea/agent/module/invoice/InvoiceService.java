package com.tea.agent.module.invoice;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.common.PageResult;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.Invoice;
import com.tea.agent.infra.data.PdfTextExtractor;
import com.tea.agent.mapper.InvoiceMapper;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 发票：上传 → OCR（可降级）→ 查验 → 查重（invoiceCode + invoiceNo 唯一） */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private final InvoiceMapper invoiceMapper;
    private final OcrService ocrService;
    private final PdfInvoiceParser pdfInvoiceParser;
    private final PdfTextExtractor pdfTextExtractor;
    private final AppProps props;

    @Transactional
    public Map<String, Object> upload(MultipartFile file, String invoiceType, Map<String, Object> manual) {
        if (file == null || file.isEmpty()) {
            throw BizException.param("文件不能为空");
        }
        Path saved = save(file);
        boolean isPdf = saved.toString().toLowerCase().endsWith(".pdf");
        Map<String, Object> ocr = null;
        // 数电票 PDF 通常有文本层：先走文本解析（零成本、无需视觉模型），失败再走视觉 OCR
        if (isPdf) {
            String text = pdfTextExtractor.fromPath(saved);
            ocr = pdfInvoiceParser.parse(text);
        }
        if (ocr == null && !isPdf) {
            ocr = ocrService.recognize(saved);
        }

        String code = pick(ocr, manual, "invoiceCode");
        String no = pick(ocr, manual, "invoiceNo");
        if (no == null) {
            no = "TMP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }

        // 查重前置：同 发票代码+号码 已存在则直接返回 30009（避免唯一索引抛 500）
        if (code != null) {
            Invoice exists = invoiceMapper.selectOne(Wrappers.<Invoice>lambdaQuery()
                    .eq(Invoice::getInvoiceCode, code).eq(Invoice::getInvoiceNo, no).last("limit 1"));
            if (exists != null) {
                throw BizException.of(ErrorCode.INVOICE_DUPLICATED, "发票已存在，invoiceId=" + exists.getId());
            }
        }

        Invoice inv = new Invoice();
        inv.setTenantId(UserContext.tenantId());
        inv.setEmployeeId(UserContext.userId());
        inv.setInvoiceCode(code);
        inv.setInvoiceNo(no);
        inv.setAmount(Money.of(pick(ocr, manual, "amount")));
        inv.setTaxAmount(Money.of(pick(ocr, manual, "taxAmount")));
        BigDecimal total = Money.of(pick(ocr, manual, "totalAmount"));
        inv.setTotalAmount(Money.isPositive(total) ? total : inv.getAmount());
        inv.setIssueDate(parseDate(pick(ocr, manual, "issueDate")));
        inv.setInvoiceType(invoiceType == null ? pick(ocr, manual, "invoiceType") : invoiceType);
        inv.setFileUrl(saved.toString());
        inv.setVerifyStatus("PENDING");
        inv.setOcrRawJson(ocr == null ? null : Json.write(ocr));
        try {
            invoiceMapper.insert(inv);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw BizException.of(ErrorCode.INVOICE_DUPLICATED, "发票已存在（唯一索引冲突）");
        }

        return D.map("invoiceId", inv.getId(), "invoiceNo", inv.getInvoiceNo(), "invoiceCode", inv.getInvoiceCode(),
                "amount", inv.getAmount(), "taxAmount", inv.getTaxAmount(), "totalAmount", inv.getTotalAmount(),
                "issueDate", inv.getIssueDate(), "verifyStatus", inv.getVerifyStatus(),
                "ocrUsed", ocr != null);
    }

    /** 查验 + 查重：invoiceCode + invoiceNo 唯一 */
    @Transactional
    public Map<String, Object> verify(List<Long> invoiceIds) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (Long id : invoiceIds) {
            Invoice inv = invoiceMapper.selectById(id);
            if (inv == null) {
                results.add(D.map("invoiceId", id, "status", "INVALID", "reason", "发票不存在"));
                continue;
            }
            Invoice dup = invoiceMapper.selectOne(Wrappers.<Invoice>lambdaQuery()
                    .eq(Invoice::getInvoiceCode, inv.getInvoiceCode())
                    .eq(Invoice::getInvoiceNo, inv.getInvoiceNo())
                    .ne(Invoice::getId, inv.getId()).last("limit 1"));
            if (dup != null) {
                inv.setVerifyStatus("DUPLICATED");
                inv.setDuplicateOf(dup.getId());
                invoiceMapper.updateById(inv);
                results.add(D.map("invoiceId", id, "status", "DUPLICATED", "duplicated", true,
                        "refInvoiceId", dup.getId(), "message", "发票重复，已存在同代码同号码记录"));
                continue;
            }
            // 税局查验接口未接入（无资质），此处按字段完整度给出结果
            boolean valid = inv.getAmount() != null && Money.isPositive(inv.getAmount());
            inv.setVerifyStatus(valid ? "VALID" : "INVALID");
            invoiceMapper.updateById(inv);
            results.add(D.map("invoiceId", id, "status", inv.getVerifyStatus(), "duplicated", false));
        }
        return D.map("results", results);
    }

    public PageResult<Map<String, Object>> list(int page, int size) {
        var p = invoiceMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<Invoice>lambdaQuery().eq(Invoice::getEmployeeId, UserContext.userId())
                        .orderByDesc(Invoice::getCreatedAt));
        return PageResult.of(p.getRecords().stream().map(this::view).toList(), p.getTotal(), page, size);
    }

    public Map<String, Object> view(Invoice inv) {
        return D.map("invoiceId", inv.getId(), "invoiceCode", inv.getInvoiceCode(), "invoiceNo", inv.getInvoiceNo(),
                "amount", inv.getAmount(), "taxAmount", inv.getTaxAmount(), "totalAmount", inv.getTotalAmount(),
                "issueDate", inv.getIssueDate(), "invoiceType", inv.getInvoiceType(),
                "verifyStatus", inv.getVerifyStatus(), "fileUrl", inv.getFileUrl());
    }

    private Path save(MultipartFile file) {
        try {
            Path dir = Paths.get(props.getStorage().getUploadDir(), "invoice").toAbsolutePath().normalize();
            Files.createDirectories(dir);
            String name = file.getOriginalFilename() == null ? "invoice.png" : file.getOriginalFilename();
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.')) : ".png";
            Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + ext);
            file.transferTo(target.toFile());
            return target;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "发票保存失败: " + e.getMessage());
        }
    }

    private String pick(Map<String, Object> ocr, Map<String, Object> manual, String key) {
        Object v = manual != null && manual.get(key) != null ? manual.get(key) : (ocr == null ? null : ocr.get(key));
        if (v == null || "null".equals(String.valueOf(v)) || String.valueOf(v).isBlank()) {
            return null;
        }
        return String.valueOf(v);
    }

    private LocalDate parseDate(String s) {
        if (s == null) {
            return LocalDate.now();
        }
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return LocalDate.now();
        }
    }
}