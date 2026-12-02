package com.tea.agent.module.ai;

import com.tea.agent.config.AppProps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 模型网关：统一走 OpenAI 兼容协议（DashScope 兼容模式 / DeepSeek / Ollama /v1 均可）。
 * 未配置 key 或调用失败时返回 null，由调用方降级到规则逻辑（判定永远不依赖 LLM）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiService {

    private final ObjectProvider<ChatClient.Builder> builderProvider;
    private final AppProps props;

    @Value("${spring.ai.openai.api-key:}")
    private String apiKey;

    private volatile ChatClient client;

    public boolean available() {
        return props.getAi().isEnabled()
                && apiKey != null && !apiKey.isBlank() && !"sk-placeholder".equals(apiKey);
    }

    private ChatClient client() {
        if (client != null) {
            return client;
        }
        synchronized (this) {
            if (client == null) {
                ChatClient.Builder b = builderProvider.getIfAvailable();
                if (b == null) {
                    return null;
                }
                client = b.build();
            }
            return client;
        }
    }

    /** 返回 null 表示不可用/失败，调用方必须能降级 */
    public String chatOrNull(String system, String user) {
        if (!available()) {
            log.debug("[ai] 未启用（无 key 或 tea.ai.enabled=false），走规则降级");
            return null;
        }
        ChatClient c = client();
        if (c == null) {
            return null;
        }
        try {
            return c.prompt().system(system).user(user).call().content();
        } catch (Exception e) {
            log.warn("[ai] 调用失败，降级：{}", e.getMessage());
            return null;
        }
    }

    public String modelName() {
        return props.getAi().getDefaultModel();
    }
}