package com.tea.agent.module.invoice;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发票 OCR：优先 qwen-vl-ocr（DashScope 兼容模式，真实网络调用）；未配置 key 或调用失败返回 null 由上层降级。
 * 注意 prompt 必须显式定义金额口径（不含税 / 税额 / 价税合计），否则不同模型会取错字段。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OcrService {

    private final RestClient restClient;
    private final AppProps props;

    @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key:}")
    private String apiKey;

    public Map<String, Object> recognize(Path file) {
        if (apiKey == null || apiKey.isBlank() || "sk-placeholder".equals(apiKey)) {
            log.info("[ocr] 未配置模型 key，跳过 OCR（发票信息需人工补录）");
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            String mime = file.toString().toLowerCase().endsWith(".pdf") ? "application/pdf" : "image/png";
            String dataUrl = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);

            String prompt = "提取发票信息，只输出 JSON，字段："
                    + "invoiceCode(发票代码), invoiceNo(发票号码), amount(不含税金额), taxAmount(税额), "
                    + "totalAmount(价税合计), issueDate(yyyy-MM-dd), invoiceType(VAT_SPECIAL/VAT_NORMAL/E_INVOICE)。"
                    + "识别不到的字段填 null。";

            Map<String, Object> payload = Map.of(
                    "model", props.getAi().getVisionModel(),
                    "messages", List.of(Map.of("role", "user", "content", List.of(
                            Map.of("type", "image_url", "image_url", Map.of("url", dataUrl)),
                            Map.of("type", "text", "text", prompt)))),
                    "max_tokens", 400);

            String resp = restClient.post()
                    .uri(props.getAi().getVisionEndpoint())
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .body(payload)
                    .retrieve()
                    .body(String.class);

            Map<String, Object> root = Json.read(resp, new TypeReference<>() {
            });
            List<Map<String, Object>> choices = (List<Map<String, Object>>) root.get("choices");
            if (choices == null || choices.isEmpty()) {
                return null;
            }
            Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
            String content = String.valueOf(message.get("content"));
            String json = Json.extractJsonObject(content);
            if (json == null) {
                return null;
            }
            Map<String, Object> parsed = Json.read(json, new TypeReference<>() {
            });
            LinkedHashMap<String, Object> out = new LinkedHashMap<>(parsed);
            out.put("raw", content);
            return out;
        } catch (Exception e) {
            log.warn("[ocr] 识别失败（降级为人工录入）: {}", e.getMessage());
            return null;
        }
    }
}