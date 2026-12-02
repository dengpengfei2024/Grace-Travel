package com.tea.agent.module.booking.duffel;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.infra.data.DataGateway;
import com.tea.agent.module.search.airport.AirportDirectory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Duffel 客户端（test mode：duffel_test_ token + 航司 sandbox，可创建测试订单）。
 * 用于演示"真实 API 调用 + 真实订单生命周期"，不产生任何费用。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DuffelClient {

    private final AppProps props;
    private final RestClient restClient;
    private final DataGateway dataGateway;
    private final AirportDirectory airports;
    private final CacheOps cache;

    public boolean configured() {
        return props.getProviders().getDuffel().isEnabled()
                && !props.getProviders().getDuffel().getToken().isBlank();
    }

    private Map<String, String> headers() {
        return Map.of(
                "Authorization", "Bearer " + props.getProviders().getDuffel().getToken(),
                "Duffel-Version", props.getProviders().getDuffel().getVersion(),
                "Accept", "application/json",
                "Content-Type", "application/json");
    }

    /** 创建 offer request（含报价） */
    public Map<String, Object> requestOffers(String origin, String destination, String date) {
        return requestOffers(origin, destination, date, false);
    }

    public Map<String, Object> requestOffers(String origin, String destination, String date, boolean bypassCache) {
        String from = airports.iataOf(origin);
        String to = airports.iataOf(destination);
        Map<String, Object> payload = Map.of("data", Map.of(
                "slices", java.util.List.of(Map.of(
                        "origin", from, "destination", to, "departure_date", date)),
                "passengers", java.util.List.of(Map.of("type", "adult")),
                "cabin_class", "economy"));
        String key = "duffel:offers:" + from + "-" + to + "-" + date;
        String cached = bypassCache ? null : cache.get(key);
        if (cached != null) {
            return Json.read(cached, Map.class);
        }
        Map<String, Object> raw = dataGateway.call("duffel/offer-requests", Map.class,
                () -> post("/air/offer_requests?return_offers=true&supplier_timeout=4000", payload));
        if (raw != null) {
            cache.set(key, Json.write(raw), java.time.Duration.ofMinutes(2));
        }
        return raw;
    }

    /**
     * 用 offer 创建测试订单（type=hold：无需支付，生成待确认测试订单，不产生任何费用）。
     * Duffel 要求 passengers[].id 必须传 offer 里的 passenger id（pas_xxx），并补齐
     * born_on / gender / title / phone_number / email，否则 422。
     */
    public Map<String, Object> createOrder(String offerId, String passengerId, String passengerName) {
        java.util.LinkedHashMap<String, Object> pax = new java.util.LinkedHashMap<>();
        if (passengerId != null && !passengerId.isBlank()) {
            pax.put("id", passengerId);
        }
        pax.put("type", "adult");
        pax.put("given_name", givenName(passengerName));
        pax.put("family_name", familyName(passengerName));
        pax.put("born_on", "1990-01-01");
        pax.put("gender", "m");
        pax.put("title", "mr");
        pax.put("phone_number", "+8613800000000");
        pax.put("email", "demo@tea.local");

        Map<String, Object> payload = Map.of("data", Map.of(
                "type", "hold",
                "selected_offers", java.util.List.of(offerId),
                "passengers", java.util.List.of(pax)));
        return dataGateway.call("duffel/orders", Map.class, () -> post("/air/orders", payload));
    }

    private Map<String, Object> post(String path, Object payload) {
        try {
            String body = restClient.post()
                    .uri(props.getProviders().getDuffel().getBaseUrl() + path)
                    .headers(h -> headers().forEach(h::set))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            return Json.read(body, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("Duffel 调用失败: " + e.getMessage(), e);
        }
    }

    /** Duffel 测试环境只接受拉丁字母姓名，中文名回退为演示姓名（避免 422 invalid format） */
    private boolean latin(String s) {
        return s != null && s.matches("[A-Za-z .'-]+");
    }

    private String givenName(String name) {
        if (!latin(name)) {
            return "San";
        }
        String n = name.trim();
        int i = n.indexOf(' ');
        return i > 0 ? n.substring(0, i) : n;
    }

    private String familyName(String name) {
        if (!latin(name)) {
            return "Zhang";
        }
        String n = name.trim();
        int i = n.lastIndexOf(' ');
        return i > 0 ? n.substring(i + 1) : "Zhang";
    }
}