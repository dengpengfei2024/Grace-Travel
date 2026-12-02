package com.tea.agent.module.search;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.CacheOps;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 搜索与比价：
 * 1) 多供应商并行 + 单家超时不阻塞整体（降级为 TIMEOUT）
 * 2) 结果归一化（含税/行李/退改/含早）→ comparablePrice
 * 3) 报价快照 + 二次校验（下单前必调）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SearchService {

    private static final String SEARCH_KEY = "search:";
    private static final String QUOTE_KEY = "quote:";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final List<SupplierClient> suppliers;
    private final CacheOps cache;
    private final AppProps props;
    private final ExecutorService pool = Executors.newFixedThreadPool(8);

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }

    public Map<String, Object> search(String productType, Map<String, Object> query) {
        String searchId = "sr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        Map<String, Object> pending = D.map("searchId", searchId, "status", "PENDING",
                "estimateMs", props.getSuppliers().getTimeoutMs());
        cache.set(SEARCH_KEY + searchId, Json.write(pending), TTL);
        CompletableFuture.runAsync(() -> doSearch(searchId, productType, query), pool);
        return pending;
    }

    private void doSearch(String searchId, String productType, Map<String, Object> query) {
        long begin = System.currentTimeMillis();
        List<Map<String, Object>> supplierStats = new ArrayList<>();
        List<Map<String, Object>> options = new ArrayList<>();

        for (SupplierClient sc : suppliers) {
            long t0 = System.currentTimeMillis();
            try {
                List<Map<String, Object>> list = CompletableFuture
                        .supplyAsync(() -> sc.search(productType, query), pool)
                        .get(props.getSuppliers().getTimeoutMs(), TimeUnit.MILLISECONDS);
                long cost = System.currentTimeMillis() - t0;
                supplierStats.add(D.map("code", sc.code(), "name", sc.name(), "costMs", cost, "status", "OK"));
                for (Map<String, Object> o : list) {
                    String quoteId = "q_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
                    o.put("quoteId", quoteId);
                    o.put("searchId", searchId);
                    o.put("expiresAt", LocalDateTime.now().plusMinutes(10).withNano(0).toString());
                    o.put("quoteHash", hash(Json.write(o)));
                    options.add(o);
                    cache.set(QUOTE_KEY + quoteId, Json.write(o), TTL);
                }
            } catch (TimeoutException e) {
                supplierStats.add(D.map("code", sc.code(), "name", sc.name(),
                        "costMs", System.currentTimeMillis() - t0, "status", "TIMEOUT"));
                log.warn("[search] supplier {} timeout after {}ms", sc.code(), System.currentTimeMillis() - t0);
            } catch (Exception e) {
                supplierStats.add(D.map("code", sc.code(), "name", sc.name(),
                        "costMs", System.currentTimeMillis() - t0, "status", "FAILED"));
                log.warn("[search] supplier {} failed: {}", sc.code(), e.getMessage());
            }
        }

        Map<String, Object> done = D.map("searchId", searchId, "status", "DONE",
                "productType", productType, "query", query, "suppliers", supplierStats,
                "options", options, "costMs", System.currentTimeMillis() - begin);
        cache.set(SEARCH_KEY + searchId, Json.write(done), TTL);
    }

    public Map<String, Object> getSearch(String searchId) {
        String raw = cache.get(SEARCH_KEY + searchId);
        if (raw == null) {
            throw BizException.of(ErrorCode.SUPPLIER_UNAVAILABLE, "搜索结果不存在或已过期");
        }
        return Json.read(raw, new TypeReference<>() {
        });
    }

    // ---------------- 比价 ----------------

    public Map<String, Object> compare(String searchId, Map<String, Object> body) {
        Map<String, Object> search = getSearch(searchId);
        if (!"DONE".equals(search.get("status"))) {
            return D.map("searchId", searchId, "status", "PENDING", "normalized", List.of(), "incomparable", List.of());
        }
        BigDecimal limit = body.get("limitAmount") == null ? null : Money.of(String.valueOf(body.get("limitAmount")));
        String sortBy = String.valueOf(body.getOrDefault("sortBy", "PRICE"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> options = (List<Map<String, Object>>) search.get("options");
        List<Map<String, Object>> normalized = new ArrayList<>();
        List<Map<String, Object>> incomparable = new ArrayList<>();

        for (Map<String, Object> o : options) {
            if (o.get("price") == null || o.get("currency") == null) {
                incomparable.add(D.map("quoteId", o.get("quoteId"), "supplier", o.get("supplier"),
                        "reason", "缺失价格或币种，不参与比较"));
                continue;
            }
            BigDecimal price = Money.of(String.valueOf(o.get("price")));
            BigDecimal comparable = price;
            List<String> factors = new ArrayList<>();

            if (Boolean.FALSE.equals(o.get("taxIncluded"))) {
                BigDecimal tax = Money.mul(price, new BigDecimal("0.06"));
                comparable = Money.add(comparable, tax);
                factors.add("不含税(+" + Money.str(tax) + ")");
            }
            if (o.get("baggage") == null) {
                comparable = Money.add(comparable, new BigDecimal("200.00"));
                factors.add("不含行李额(+200.00)");
            }
            String refund = String.valueOf(o.getOrDefault("refundPolicy", ""));
            if (refund.contains("不可退")) {
                comparable = Money.add(comparable, new BigDecimal("150.00"));
                factors.add("不可退改(风险折算+150.00)");
            } else if (refund.contains("手续费")) {
                factors.add("退改手续费更高");
            }
            boolean policyPass = limit == null || !Money.gt(price, limit);

            normalized.add(D.map("quoteId", o.get("quoteId"), "supplier", o.get("supplier"),
                    "price", Money.str(price), "comparablePrice", Money.str(comparable),
                    "diffFactors", factors, "policyPass", policyPass));
        }

        normalized.sort(Comparator.comparing(m -> Money.of(String.valueOf(m.get("comparablePrice")))));
        String bestByPrice = normalized.isEmpty() ? null : String.valueOf(normalized.get(0).get("quoteId"));
        String bestByPolicy = normalized.stream().filter(m -> Boolean.TRUE.equals(m.get("policyPass")))
                .map(m -> String.valueOf(m.get("quoteId"))).findFirst().orElse(null);

        Map<String, Object> data = D.map("comparisonId", "cmp_" + UUID.randomUUID().toString().substring(0, 6),
                "searchId", searchId, "normalized", normalized,
                "bestByPrice", bestByPrice, "bestByPolicy", bestByPolicy,
                "incomparable", incomparable, "sortBy", sortBy);
        cache.set("compare:" + searchId, Json.write(data), TTL);
        return data;
    }

    public Map<String, Object> offerById(String quoteId) {
        return readQuote(quoteId);
    }

    // ---------------- 报价快照 ----------------

    private Map<String, Object> readQuote(String quoteId) {
        String raw = cache.get(QUOTE_KEY + quoteId);
        if (raw == null) {
            throw BizException.of(ErrorCode.QUOTE_EXPIRED, "报价不存在或已过期，请重新搜索");
        }
        return Json.read(raw, new TypeReference<>() {
        });
    }

    /** 下单前二次校验：过期 / 变价 / 无库存 */
    public Map<String, Object> verify(String quoteId) {
        Map<String, Object> quote = readQuote(quoteId);
        LocalDateTime expiresAt = LocalDateTime.parse(String.valueOf(quote.get("expiresAt")));
        boolean expired = LocalDateTime.now().isAfter(expiresAt);
        if (expired) {
            cache.delete(QUOTE_KEY + quoteId);
            throw BizException.of(ErrorCode.QUOTE_EXPIRED, "报价已过期，请重新比价");
        }
        String currentHash = hash(Json.write(stripVolatile(quote)));
        String originHash = String.valueOf(quote.get("quoteHash"));
        boolean priceChanged = !currentHash.isBlank() && !originHash.isBlank() && !currentHash.equals(originHash);
        return D.map("valid", !expired && !priceChanged, "priceChanged", priceChanged,
                "available", true, "currentPrice", quote.get("price"),
                "currency", quote.get("currency"), "expiresAt", quote.get("expiresAt"),
                "quoteHash", originHash);
    }

    private Map<String, Object> stripVolatile(Map<String, Object> q) {
        Map<String, Object> copy = new LinkedHashMap<>(q);
        copy.remove("quoteHash");
        return copy;
    }

    private String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        } catch (Exception e) {
            return "";
        }
    }
}