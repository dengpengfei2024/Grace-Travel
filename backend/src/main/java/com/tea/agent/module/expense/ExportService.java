package com.tea.agent.module.expense;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Money;
import com.tea.agent.entity.ExpenseItem;
import com.tea.agent.entity.ExpenseReport;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * 导出：XLSX（POI，中文无坑）/ PDF（OpenPDF + 内置思源黑体子集嵌入）。
 * 注意：OpenPDF 3.x 包名是 com.lowagie.text（不是 com.lowagie.text）。
 */
@Slf4j
@Service
public class ExportService {

    private static final String CN_FONT = "fonts/NotoSansSC-Regular.ttf";

    public byte[] xlsx(ExpenseReport report, List<ExpenseItem> items) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("报销单");
            String[][] head = {{"报销单号", report.getReportNo()}, {"状态", report.getStatus()},
                    {"合计", Money.str(report.getTotalAmount()) + " " + report.getCurrency()}};
            int r = 0;
            for (String[] h : head) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(h[0]);
                row.createCell(1).setCellValue(h[1]);
            }
            r++;
            Row header = sheet.createRow(r++);
            String[] cols = {"类别", "金额", "币种", "发生日期", "来源", "备注"};
            for (int i = 0; i < cols.length; i++) {
                Cell c = header.createCell(i);
                c.setCellValue(cols[i]);
            }
            for (ExpenseItem it : items) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(it.getCategory());
                row.createCell(1).setCellValue(it.getAmount() == null ? 0 : it.getAmount().doubleValue());
                row.createCell(2).setCellValue(it.getCurrency());
                row.createCell(3).setCellValue(it.getExpenseDate() == null ? "" : it.getExpenseDate().toString());
                row.createCell(4).setCellValue(it.getSource());
                row.createCell(5).setCellValue(it.getRemark() == null ? "" : it.getRemark());
            }
            for (int i = 0; i < cols.length; i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "XLSX 导出失败: " + e.getMessage());
        }
    }

    public byte[] pdf(ExpenseReport report, List<ExpenseItem> items) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BaseFont bf = loadFont();
            Font title = new Font(bf, 16, Font.BOLD);
            Font normal = new Font(bf, 10);

            Document doc = new Document(PageSize.A4, 40, 40, 40, 40);
            PdfWriter.getInstance(doc, out);
            doc.open();
            Paragraph p = new Paragraph("差旅报销单 " + report.getReportNo(), title);
            p.setAlignment(Element.ALIGN_CENTER);
            doc.add(p);
            doc.add(new Paragraph("状态：" + report.getStatus() + "    合计：" + Money.str(report.getTotalAmount())
                    + " " + report.getCurrency(), normal));
            doc.add(new Paragraph(" ", normal));

            PdfPTable table = new PdfPTable(new float[]{2, 2, 1.5f, 2, 2.5f});
            table.setWidthPercentage(100);
            for (String h : new String[]{"类别", "金额", "币种", "日期", "来源"}) {
                table.addCell(new Paragraph(h, normal));
            }
            for (ExpenseItem it : items) {
                table.addCell(new Paragraph(it.getCategory(), normal));
                table.addCell(new Paragraph(Money.str(it.getAmount()), normal));
                table.addCell(new Paragraph(it.getCurrency(), normal));
                table.addCell(new Paragraph(it.getExpenseDate() == null ? "" : it.getExpenseDate().toString(), normal));
                table.addCell(new Paragraph(it.getSource(), normal));
            }
            doc.add(table);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "PDF 导出失败: " + e.getMessage());
        }
    }

    private BaseFont loadFont() throws Exception {
        ClassPathResource res = new ClassPathResource(CN_FONT);
        if (!res.exists()) {
            log.warn("[export] 缺少中文字体 {}，退化为内置字体（中文可能不显示）", CN_FONT);
            return BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
        }
        Path tmp = Files.createTempFile("tea-cn-", ".ttf");
        try (InputStream in = res.getInputStream()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        return BaseFont.createFont(tmp.toAbsolutePath().toString(), BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
    }
}