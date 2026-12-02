package com.tea.agent.module.invoice;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数电票 PDF 文本层解析（不依赖 OCR，也不需要税局资质）。
 * 覆盖常见字段：发票号码/代码、金额（不含税）、税额、价税合计、开票日期。
 * 解析不到时返回 null，由上层降级到视觉 OCR 或人工补录。
 */
@Slf4j
@Component
public class PdfInvoiceParser {

    private static final Pattern NO = Pattern.compile("发票号码[:：\\s]*([0-9]{8,20})");
    private static final Pattern CODE = Pattern.compile("发票代码[:：\\s]*([0-9]{10,12})");
    private static final Pattern AMOUNT = Pattern.compile("(?:金额|不含税金额)[:：\\s]*[¥￥]?\\s*([0-9]+\\.[0-9]{2})");
    private static final Pattern TAX = Pattern.compile("(?:税额|税率税额)[:：\\s]*[¥￥]?\\s*([0-9]+\\.[0-9]{2})");
    private static final Pattern TOTAL = Pattern.compile("(?:价税合计|合计)[^0-9¥￥]{0,10}[¥￥]?\\s*([0-9]+\\.[0-9]{2})");
    private static final Pattern DATE = Pattern.compile("(20[0-9]{2})\\s*[年\\-/]\\s*([01]?[0-9])\\s*[月\\-/]\\s*([0-3]?[0-9])");

    public Map<String, Object> parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String invoiceNo = find(NO, text);
        String invoiceCode = find(CODE, text);
        String amount = find(AMOUNT, text);
        String tax = find(TAX, text);
        String total = find(TOTAL, text);
        String date = findDate(text);

        if (invoiceNo == null && amount == null) {
            log.info("[invoice-pdf] 未识别到关键字段，降级 OCR/人工");
            return null;
        }
        LinkedHashMap<String, Object> out = new LinkedHashMap<>();
        out.put("invoiceNo", invoiceNo);
        out.put("invoiceCode", invoiceCode);
        out.put("amount", amount);
        out.put("taxAmount", tax);
        out.put("totalAmount", total);
        out.put("issueDate", date);
        out.put("invoiceType", text.contains("专用发票") ? "VAT_SPECIAL" : "E_INVOICE");
        out.put("source", "PDF_TEXT");
        out.put("confidence", invoiceNo != null && amount != null ? 0.9 : 0.6);
        return out;
    }

    private String find(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private String findDate(String text) {
        Matcher m = DATE.matcher(text);
        if (m.find()) {
            return String.format("%s-%02d-%02d", m.group(1),
                    Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        }
        return null;
    }
}