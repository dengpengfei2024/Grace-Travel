package com.tea.agent.module.search.amadeus;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.D;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.infra.data.DataGateway;
import com.tea.agent.module.search.airport.AirportDirectory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Amadeus Self-Service 客户端（测试环境 test.api.amadeus.com，免费额度 / 10 TPS / 数据有限且缓存）。
 * 真实调用走 DataGateway，支持 live / record / replay 三态；无凭证时由 Supplier Bean 的条件注解整体禁用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AmadeusClient {

    private static final String TOKEN_KEY = "amadeus:token";

    private final AppProps props;
    private final RestClient restClient;
    private final CacheOps cache;
    private final DataGateway dataGateway;
    private final AirportDirectory airports;

    public boolean configured() {
        return props.getProviders().getAmadeus().isEnabled()
                && !props.getProviders().getAmadeus().getApiKey().isBlank()
                && !props.getProviders().getAmadeus().getApiSecret().isBlank();
    }

    private String token() {
        String cached = cache.get(TOKEN_KEY);
        if (cached != null) {
            return cached;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", props.getProviders().getAmadeus().getApiKey());
        form.add("client_secret", props.getProviders().getAmadeus().getApiSecret());
        try {
            Map<String, Object> resp = restClient.post()
                    .uri(props.getProviders().getAmadeus().getBaseUrl() + "/v1/security/oauth2/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(new org.springframework.core.ParameterizedTypeReference<>() {
                    });
            String token = resp == null ? null : String.valueOf(resp.get("access_token"));
            if (token == null || "null".equals(token)) {
                throw new IllegalStateException("Amadeus 未返回 access_token");
            }
            cache.set(TOKEN_KEY, token, Duration.ofMinutes(25));
            return token;
        } catch (Exception e) {
            throw new IllegalStateException("Amadeus 取 token 失败: " + e.getMessage(), e);
        }
    }

    /** 查询航班报价并归一化为内部报价结构 */
    public List<Map<String, Object>> searchFlights(String origin, String destination, String date) {
        String from = airports.iataOf(origin);
        String to = airports.iataOf(destination);
        Map<String, Object> raw = dataGateway.call("amadeus/flight-offers", Map.class,
                () -> fetchRaw(from, to, date));
        return toOptions(raw, from, to, date);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> fetchRaw(String origin, String destination, String date) {
        String url = props.getProviders().getAmadeus().getBaseUrl()
                + "/v2/shopping/flight-offers?originLocationCode=" + origin
                + "&destinationLocationCode=" + destination
                + "&departureDate=" + date
                + "&adults=1&currencyCode=CNY&max=" + props.getProviders().getAmadeus().getMaxResults();
        try {
            String body = restClient.get().uri(url)
                    .header("Authorization", "Bearer " + token())
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
            return Json.read(body, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("Amadeus 查询失败: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> toOptions(Map<String, Object> raw, String origin, String destination, String date) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw == null || !(raw.get("data") instanceof List<?> list)) {
            return out;
        }
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> item)) {
                continue;
            }
            Map<String, Object> data = (Map<String, Object>) item;
            Map<String, Object> price = cast(data.get("price"));
            Map<String, Object> itineraries = firstMap(data.get("itineraries"));
            Map<String, Object> seg = firstMap(itineraries.get("segments"));

            String flightNo = str(seg.get("carrierCode")) + str(seg.get("number"));
            String cabin = "ECONOMY";
            String baggage = "20kg";
            List<Map<String, Object>> travels = (List<Map<String, Object>>) data.get("travelerPricings");
            if (travels != null && !travels.isEmpty()) {
                List<Map<String, Object>> fares = (List<Map<String, Object>>) travels.get(0).get("fareDetailsBySegment");
                if (fares != null && !fares.isEmpty()) {
                    Object c = fares.get(0).get("cabin");
                    if (c != null) {
                        cabin = String.valueOf(c);
                    }
                }
            }

            LinkedHashMap<String, Object> opt = new LinkedHashMap<>();
            opt.put("supplier", "SUP_AMADEUS");
            opt.put("productType", "FLIGHT");
            opt.put("price", Money.str(Money.of(str(price.get("grandTotal")))));
            opt.put("currency", str(price.getOrDefault("currency", "CNY")));
            opt.put("taxIncluded", true);
            opt.put("baggage", baggage);
            opt.put("refundPolicy", "按航司客规");
            opt.put("breakfast", false);
            opt.put("flightNo", flightNo);
            opt.put("cabin", cabin);
            opt.put("from", origin);
            opt.put("to", destination);
            opt.put("date", date);
            opt.put("source", "AMADEUS");
            opt.put("rawOfferId", str(data.get("id")));
            out.add(opt);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : D.map();
    }

    private Map<String, Object> firstMap(Object o) {
        if (o instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m) {
            return cast(m);
        }
        return D.map();
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}