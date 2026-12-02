package com.tea.agent.module.booking.duffel;

import com.tea.agent.entity.BookingOrder;
import com.tea.agent.module.booking.BookingGateway;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Duffel 测试环境出票：用 offerId 创建测试订单，返回 booking_reference 作为票号 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "tea.providers.duffel.enabled", havingValue = "true")
public class DuffelBookingGateway implements BookingGateway {

    private final DuffelClient client;

    @Override
    public String name() {
        return "DUFFEL";
    }

    @Override
    @SuppressWarnings("unchecked")
    public String issue(BookingOrder order) {
        if (!client.configured()) {
            log.warn("[duffel] 未配置 token，回退 Mock 出票");
            return "MOCK-" + order.getOrderNo();
        }
        try {
            // 从订单快照里取 Duffel 的 offerId / passengerId（下单必须回传）
            java.util.List<Map<String, Object>> items = com.tea.agent.common.Json.read(
                    order.getItemsJson(), new com.fasterxml.jackson.core.type.TypeReference<>() {
                    });
            Map<String, Object> quote = items == null || items.isEmpty() ? Map.of() : items.get(0);
            Object rawOffer = quote.get("rawOfferId");
            if (rawOffer == null || String.valueOf(rawOffer).isBlank()) {
                // 该报价不是 Duffel 来源（Mock 供应商），跳过真实出票，回退 Mock 票号
                log.info("[duffel] 报价 {} 非 Duffel 来源，回退 Mock 出票", order.getQuoteId());
                return "MOCK-" + order.getOrderNo();
            }
            String offerId = String.valueOf(rawOffer);
            Object pid = quote.get("rawPassengerId");
            String passengerId = pid == null ? null : String.valueOf(pid);

            Map<String, Object> raw;
            try {
                raw = client.createOrder(offerId, passengerId, "张三");
            } catch (Exception ex) {
                if (String.valueOf(ex.getMessage()).contains("offer_no_longer_available")) {
                    // offer 过期：刷新一次报价后重试（生产同理，必须重新询价再下单）
                    log.warn("[duffel] offer 已过期，刷新报价后重试: {}", order.getQuoteId());
                    Map<String, Object> fresh = client.requestOffers(
                            String.valueOf(quote.get("from")), String.valueOf(quote.get("to")),
                            String.valueOf(quote.get("date")), true);
                    String newOfferId = firstOfferId(fresh);
                    if (newOfferId == null) {
                        throw ex;
                    }
                    raw = client.createOrder(newOfferId, firstPassengerId(fresh), "张三");
                } else {
                    throw ex;
                }
            }
            if (raw != null && raw.get("data") instanceof Map<?, ?> data) {
                Map<String, Object> d = (Map<String, Object>) data;
                Object ref = d.get("booking_reference");
                if (ref == null) {
                    ref = d.get("id");
                }
                log.info("[duffel] 测试订单创建成功 ref={} status={}", ref, d.get("status"));
                return String.valueOf(ref);
            }
        } catch (Exception e) {
            log.warn("[duffel] 出票失败（保留 PAID 待补偿）: {}", e.getMessage());
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String firstOfferId(Map<String, Object> raw) {
        if (raw != null && raw.get("data") instanceof Map<?, ?> data
                && data.get("offers") instanceof java.util.List<?> list && !list.isEmpty()
                && list.get(0) instanceof Map<?, ?> offer) {
            Object id = offer.get("id");
            return id == null ? null : String.valueOf(id);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String firstPassengerId(Map<String, Object> raw) {
        if (raw != null && raw.get("data") instanceof Map<?, ?> data
                && data.get("offers") instanceof java.util.List<?> list && !list.isEmpty()
                && list.get(0) instanceof Map<?, ?> offer
                && offer.get("passengers") instanceof java.util.List<?> ps && !ps.isEmpty()
                && ps.get(0) instanceof Map<?, ?> p) {
            Object id = p.get("id");
            return id == null ? null : String.valueOf(id);
        }
        return null;
    }
}