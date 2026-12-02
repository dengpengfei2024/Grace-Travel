package com.tea.agent.infra.data;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;

/** PDF 文本层提取（数电票/制度文件都有文本层，无需 OCR 即可拿到文字） */
@Slf4j
@Component
public class PdfTextExtractor {

    public String fromPath(Path path) {
        try (PDDocument doc = Loader.loadPDF(path.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(doc);
        } catch (Exception e) {
            log.warn("[pdf] 文本提取失败 {}: {}", path, e.getMessage());
            return "";
        }
    }

    public String fromBytes(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(doc);
        } catch (Exception e) {
            log.warn("[pdf] 文本提取失败: {}", e.getMessage());
            return "";
        }
    }

    public String fromMultipart(MultipartFile file) {
        try {
            return fromBytes(file.getBytes());
        } catch (Exception e) {
            log.warn("[pdf] 读取上传文件失败: {}", e.getMessage());
            return "";
        }
    }
}