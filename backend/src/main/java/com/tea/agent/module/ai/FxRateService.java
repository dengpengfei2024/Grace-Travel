package com.tea.agent.module.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.CacheOps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 汇率：真实网络数据（open.er-api.com，免 key），Redis 缓存 6 小时；网络不可用时回落内置汇率。
 * 这是本项目「Agent 工具依赖真实网络数据」的落地示例之一。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FxRateService {

    private static final String CACHE_KEY = "fx:rates:CNY";
    private static final Map<String, BigDecimal> FALLBACK = Map.of(
            "USD", new BigDecimal("0.1389"),
            "EUR", new BigDecimal("0.1276"),
            "JPY", new BigDecimal("21.3500"),
            "HKD", new BigDecimal("1.0840"),
            "GBP", new BigDecimal("0.1093"));

    private final RestClient restClient;
    private final CacheOps cache;
    private final AppProps props;

    public Map<String, Object> rates(String base) {
        if (!props.getFx().isEnabled()) {
            return view(FALLBACK, "disabled");
        }
        String cached = cache.get(CACHE_KEY);
        if (cached != null) {
            Map<String, BigDecimal> m = Json.read(cached, new TypeReference<>() {
            });
            return view(m, "cache");
        }
        try {
            String body = restClient.get().uri(props.getFx().getEndpoint()).retrieve().body(String.class);
            Map<String, Object> root = Json.read(body, new TypeReference<>() {
            });
            Object r = root == null ? null : root.get("rates");
            if (r instanceof Map<?, ?> raw) {
                LinkedHashMap<String, BigDecimal> rates = new LinkedHashMap<>();
                raw.forEach((k, v) -> rates.put(String.valueOf(k), new BigDecimal(String.valueOf(v))));
                cache.set(CACHE_KEY, Json.write(rates), Duration.ofHours(6));
                return view(rates, "remote");
            }
        } catch (Exception e) {
            log.warn("[fx] 远程汇率失败，回落内置值: {}", e.getMessage());
        }
        return view(FALLBACK, "fallback");
    }

    private Map<String, Object> view(Map<String, BigDecimal> rates, String source) {
        LinkedHashMap<String, Object> out = new LinkedHashMap<>();
        out.put("base", "CNY");
        out.put("source", source);
        out.put("updatedAt", LocalDateTime.now().toString());
        out.put("rates", rates);
        return out;
    }
}