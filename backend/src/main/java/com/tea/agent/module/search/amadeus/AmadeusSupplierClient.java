package com.tea.agent.module.search.amadeus;

import com.tea.agent.module.search.SupplierClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Amadeus 供应商适配器：只有配置了凭证且 tea.providers.amadeus.enabled=true 才注册。
 * 注册后自动进入 SearchService 的并行比价列表（与 3 家 Mock 供应商同台比较）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "tea.providers.amadeus.enabled", havingValue = "true")
public class AmadeusSupplierClient implements SupplierClient {

    private final AmadeusClient client;

    @Override
    public String code() {
        return "SUP_AMADEUS";
    }

    @Override
    public String name() {
        return "Amadeus 测试环境";
    }

    @Override
    public List<Map<String, Object>> search(String productType, Map<String, Object> query) {
        if (!"FLIGHT".equalsIgnoreCase(productType)) {
            return List.of();
        }
        if (!client.configured()) {
            log.warn("[amadeus] 未配置 AMADEUS_API_KEY / AMADEUS_API_SECRET，跳过");
            return List.of();
        }
        return client.searchFlights(
                String.valueOf(query.getOrDefault("from", query.get("city"))),
                String.valueOf(query.getOrDefault("to", query.get("city"))),
                String.valueOf(query.getOrDefault("date", "")));
    }
}