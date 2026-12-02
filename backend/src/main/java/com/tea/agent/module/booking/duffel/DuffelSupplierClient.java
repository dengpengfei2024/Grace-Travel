package com.tea.agent.module.booking.duffel;

import com.tea.agent.common.Money;
import com.tea.agent.module.ai.FxRateService;
import com.tea.agent.module.search.SupplierClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Duffel 供应商适配器（test mode）。
 * 关键点：
 * 1) 真实报文映射：marketing_carrier.iata_code / marketing_flight_number / passengers[].cabin_class / baggages
 * 2) 币种归一：Duffel 测试环境返回 GBP 等外币，按实时汇率折算为 CNY 后再参与比价
 * 3) 保留 rawOfferId / rawPassengerId：下单时 Duffel 要求传 offer 里的 passenger id
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "tea.providers.duffel.enabled", havingValue = "true")
public class DuffelSupplierClient implements SupplierClient {

    private final DuffelClient client;
    private final FxRateService fxRateService;

    @Override
    public String code() {
        return "SUP_DUFFEL";
    }

    @Override
    public String name() {
        return "Duffel 测试环境";
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> search(String productType, Map<String, Object> query) {
        if (!"FLIGHT".equalsIgnoreCase(productType) || !client.configured()) {
            return List.of();
        }
        Map<String, Object> raw = client.requestOffers(
                String.valueOf(query.getOrDefault("from", query.get("city"))),
                String.valueOf(query.getOrDefault("to", query.get("city"))),
                String.valueOf(query.getOrDefault("date", "")));
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw == null || !(raw.get("data") instanceof Map<?, ?> data)) {
            return out;
        }
        Object offers = ((Map<String, Object>) data).get("offers");
        if (!(offers instanceof List<?> list)) {
            return out;
        }
        int taken = 0;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> offer) || taken >= 10) {
                continue;
            }
            taken++;
            Map<String, Object> m = (Map<String, Object>) offer;
            String currency = String.valueOf(m.getOrDefault("total_currency", "CNY"));
            BigDecimal amount = Money.of(String.valueOf(m.getOrDefault("total_amount", "0")));
            BigDecimal cny = toCny(amount, currency);

            LinkedHashMap<String, Object> opt = new LinkedHashMap<>();
            opt.put("supplier", code());
            opt.put("productType", "FLIGHT");
            opt.put("price", Money.str(cny));
            opt.put("currency", "CNY");
            opt.put("originalAmount", Money.str(amount));
            opt.put("originalCurrency", currency);
            opt.put("taxIncluded", true);
            opt.put("baggage", baggage(m));
            opt.put("refundPolicy", refundPolicy(m));
            opt.put("breakfast", false);
            opt.put("flightNo", flightNo(m));
            opt.put("cabin", cabin(m));
            opt.put("from", query.get("from"));
            opt.put("to", query.get("to"));
            opt.put("date", query.get("date"));
            opt.put("source", "DUFFEL");
            opt.put("rawOfferId", String.valueOf(m.get("id")));
            opt.put("rawPassengerId", passengerId(m));
            out.add(opt);
        }
        return out;
    }

    /** 外币 → CNY：rates 以 CNY 为基准（1 CNY = x 外币），故 CNY = 外币 / rate */
    private BigDecimal toCny(BigDecimal amount, String currency) {
        if (currency == null || "CNY".equalsIgnoreCase(currency)) {
            return amount;
        }
        try {
            Object rates = fxRateService.rates("CNY").get("rates");
            if (rates instanceof Map<?, ?> map) {
                Object rate = map.get(currency);
                if (rate != null) {
                    BigDecimal r = new BigDecimal(String.valueOf(rate));
                    if (r.signum() > 0) {
                        return amount.divide(r, 2, RoundingMode.HALF_UP);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[duffel] 汇率换算失败 {}→CNY: {}", currency, e.getMessage());
        }
        return amount;
    }

    @SuppressWarnings("unchecked")
    private String flightNo(Map<String, Object> offer) {
        Object slices = offer.get("slices");
        if (slices instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> s
                && s.get("segments") instanceof List<?> segs && !segs.isEmpty()
                && segs.get(0) instanceof Map<?, ?> seg) {
            Object carrier = seg.get("marketing_carrier");
            String code = carrier instanceof Map<?, ?> c && c.get("iata_code") != null
                    ? String.valueOf(c.get("iata_code")) : "";
            Object number = seg.get("marketing_flight_number");
            return code + (number == null ? "" : String.valueOf(number));
        }
        return "";
    }

    /** offer.passengers[0].id（pas_xxx），下单必传 */
    @SuppressWarnings("unchecked")
    private String passengerId(Map<String, Object> offer) {
        Object pax = offer.get("passengers");
        if (pax instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> p) {
            Object id = p.get("id");
            return id == null ? null : String.valueOf(id);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String cabin(Map<String, Object> offer) {
        if (offer.get("slices") instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> s
                && s.get("segments") instanceof List<?> segs && !segs.isEmpty()
                && segs.get(0) instanceof Map<?, ?> seg && seg.get("passengers") instanceof List<?> ps
                && !ps.isEmpty() && ps.get(0) instanceof Map<?, ?> p && p.get("cabin_class") != null) {
            return String.valueOf(p.get("cabin_class")).toUpperCase();
        }
        return "ECONOMY";
    }

    @SuppressWarnings("unchecked")
    private String baggage(Map<String, Object> offer) {
        if (offer.get("slices") instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> s
                && s.get("segments") instanceof List<?> segs && !segs.isEmpty()
                && segs.get(0) instanceof Map<?, ?> seg && seg.get("passengers") instanceof List<?> ps
                && !ps.isEmpty() && ps.get(0) instanceof Map<?, ?> p && p.get("baggages") instanceof List<?> bags) {
            for (Object b : bags) {
                if (b instanceof Map<?, ?> bag && "checked".equals(String.valueOf(bag.get("type")))) {
                    Object q = bag.get("quantity");
                    return (q == null ? 0 : q) + "件托运";
                }
            }
            return "无托运额度";
        }
        return "见航司规则";
    }

    @SuppressWarnings("unchecked")
    private String refundPolicy(Map<String, Object> offer) {
        if (offer.get("conditions") instanceof Map<?, ?> c
                && c.get("refund_before_departure") instanceof Map<?, ?> r) {
            boolean allowed = Boolean.TRUE.equals(r.get("allowed"));
            if (!allowed) {
                return "不可退改";
            }
            Object penalty = r.get("penalty_amount");
            Object cur = r.get("penalty_currency");
            return "起飞前可退" + (penalty == null ? "" : "（手续费 " + penalty + " " + (cur == null ? "" : cur) + "）");
        }
        return "按航司规则";
    }
}