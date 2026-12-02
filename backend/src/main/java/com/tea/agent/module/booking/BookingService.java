package com.tea.agent.module.booking;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.BookingOrder;
import com.tea.agent.entity.TripRequest;
import com.tea.agent.infra.EventBus;
import com.tea.agent.mapper.BookingOrderMapper;
import com.tea.agent.mapper.TripRequestMapper;
import com.tea.agent.module.search.SearchService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 预订域：幂等下单 → Mock 支付 → 回调验签 → 超时释放 → Saga 补偿。
 * 支付为 Mock（演示用），但验签、金额校验、幂等、状态机与真实对接一致。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingOrderMapper orderMapper;
    private final TripRequestMapper tripMapper;
    private final SearchService searchService;
    private final EventBus eventBus;
    private final AppProps props;
    private final BookingGateway bookingGateway;

    @Transactional
    public Map<String, Object> create(String quoteId, Long tripId, Map<String, Object> body) {
        BookingOrder existing = orderMapper.selectOne(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getQuoteId, quoteId).eq(BookingOrder::getEmployeeId, UserContext.userId())
                .in(BookingOrder::getStatus, "CREATED", "PAYING", "PAID", "CONFIRMED", "FULFILLED")
                .last("limit 1"));
        if (existing != null) {
            return D.map("bookingId", existing.getId(), "orderNo", existing.getOrderNo(),
                    "status", existing.getStatus(), "amount", Money.str(existing.getAmount()),
                    "currency", existing.getCurrency(), "expiresAt", existing.getExpiresAt(), "idempotentReplay", true);
        }
        TripRequest trip = tripMapper.selectById(tripId);
        if (trip == null) {
            throw BizException.param("差旅申请不存在");
        }
        if (!"APPROVED".equals(trip.getStatus()) && !"BOOKING".equals(trip.getStatus())) {
            throw BizException.of(ErrorCode.APPROVAL_NOT_PASSED, "差旅未审批通过，不能预订");
        }
        Map<String, Object> quote = searchService.offerById(quoteId);
        Map<String, Object> verified = searchService.verify(quoteId);
        if (!Boolean.TRUE.equals(verified.get("valid"))) {
            throw BizException.of(ErrorCode.QUOTE_EXPIRED, "报价二次校验未通过，请重新比价");
        }

        BookingOrder o = new BookingOrder();
        o.setTenantId(UserContext.tenantId());
        o.setOrderNo("BK" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000)));
        o.setTripId(tripId);
        o.setQuoteId(quoteId);
        o.setEmployeeId(UserContext.userId());
        o.setAmount(Money.of(String.valueOf(quote.get("price"))));
        o.setCurrency(String.valueOf(quote.getOrDefault("currency", "CNY")));
        o.setStatus("CREATED");
        o.setExpiresAt(LocalDateTime.now().plusMinutes(props.getPay().getTimeoutMinutes()));
        o.setItemsJson(Json.write(List.of(quote)));
        o.setTimelineJson(Json.write(List.of(event("CREATED", "订单创建"))));
        orderMapper.insert(o);

        trip.setStatus("BOOKING");
        tripMapper.updateById(trip);
        eventBus.publish(EventBus.EventTypes.BOOKING_CREATED,
                D.map("orderNo", o.getOrderNo(), "tripId", tripId, "amount", Money.str(o.getAmount())));
        return D.map("bookingId", o.getId(), "orderNo", o.getOrderNo(), "status", o.getStatus(),
                "amount", Money.str(o.getAmount()), "currency", o.getCurrency(),
                "expiresAt", o.getExpiresAt(), "idempotentReplay", false);
    }

    public Map<String, Object> get(Long id) {
        BookingOrder o = require(id);
        return D.map("bookingId", o.getId(), "orderNo", o.getOrderNo(), "tripId", o.getTripId(),
                "quoteId", o.getQuoteId(), "amount", o.getAmount(), "currency", o.getCurrency(),
                "status", o.getStatus(), "expiresAt", o.getExpiresAt(), "paidAt", o.getPaidAt(),
                "items", Json.read(o.getItemsJson(), new TypeReference<>() {
                }));
    }

    public Map<String, Object> timeline(Long id) {
        BookingOrder o = require(id);
        return D.map("bookingId", id, "events", Json.read(o.getTimelineJson(), new TypeReference<>() {
        }));
    }

    @Transactional
    public Map<String, Object> pay(Long id, String channel) {
        BookingOrder o = require(id);
        if (!"CREATED".equals(o.getStatus()) && !"PAYING".equals(o.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态不可支付：" + o.getStatus());
        }
        String tradeNo = "T" + System.currentTimeMillis();
        o.setStatus("PAYING");
        o.setPayTradeNo(tradeNo);
        appendTimeline(o, "PAYING", "发起支付 channel=" + channel);
        orderMapper.updateById(o);
        return D.map("payUrl", "mock://pay/" + o.getOrderNo() + "?tradeNo=" + tradeNo,
                "tradeNo", tradeNo, "status", o.getStatus(), "mock", props.getPay().isMock());
    }

    /** 支付回调：验签 + 金额校验 + 幂等（tradeNo） */
    @Transactional
    public Map<String, Object> payCallback(Map<String, Object> body) {
        String orderNo = String.valueOf(body.get("orderNo"));
        String tradeNo = String.valueOf(body.get("tradeNo"));
        String amount = String.valueOf(body.get("amount"));
        String sign = String.valueOf(body.get("sign"));

        BookingOrder o = orderMapper.selectOne(Wrappers.<BookingOrder>lambdaQuery()
                .eq(BookingOrder::getOrderNo, orderNo).last("limit 1"));
        if (o == null) {
            throw BizException.param("订单不存在");
        }
        String expect = sign(orderNo + "|" + tradeNo + "|" + amount);
        if (!expect.equalsIgnoreCase(sign)) {
            throw BizException.of(ErrorCode.PAY_SIGN_INVALID);
        }
        if (!Money.eq(o.getAmount(), Money.of(amount))) {
            throw BizException.of(ErrorCode.PAY_SIGN_INVALID, "回调金额与订单金额不一致");
        }
        if (List.of("PAID", "CONFIRMED", "FULFILLED").contains(o.getStatus())) {
            return D.map("orderNo", o.getOrderNo(), "status", o.getStatus(), "idempotentReplay", true);
        }
        o.setStatus("PAID");
        o.setPaidAt(LocalDateTime.now());
        appendTimeline(o, "PAID", "支付回调成功 tradeNo=" + tradeNo);

        // 出票：Mock 网关 / Duffel 测试环境（真实 API）。失败保留 PAID，由补偿接口重试
        String ticketNo = null;
        try {
            ticketNo = bookingGateway.issue(o);
        } catch (Exception e) {
            log.warn("[booking] 出票异常，保留 PAID 待补偿: {}", e.getMessage());
        }
        if (ticketNo != null) {
            o.setStatus("CONFIRMED");
            appendTimeline(o, "TICKETED", "出票成功 gateway=" + bookingGateway.name() + " ticketNo=" + ticketNo);
        }
        orderMapper.updateById(o);

        TripRequest trip = tripMapper.selectById(o.getTripId());
        if (trip != null) {
            trip.setStatus("BOOKED");
            tripMapper.updateById(trip);
        }
        eventBus.publish(EventBus.EventTypes.BOOKING_PAID, D.map("orderNo", orderNo, "tradeNo", tradeNo));
        return D.map("orderNo", o.getOrderNo(), "status", o.getStatus(), "idempotentReplay", false);
    }

    @Transactional
    public Map<String, Object> cancel(Long id) {
        BookingOrder o = require(id);
        if (List.of("FULFILLED", "CANCELLED").contains(o.getStatus())) {
            throw BizException.of(ErrorCode.STATE_NOT_ALLOWED, "当前状态不可取消");
        }
        boolean paid = "PAID".equals(o.getStatus()) || "CONFIRMED".equals(o.getStatus());
        o.setStatus("CANCELLED");
        appendTimeline(o, "CANCELLED", paid ? "已支付，走退款流程（Mock）" : "未支付，直接释放");
        orderMapper.updateById(o);
        resetTrip(o.getTripId());
        return D.map("bookingId", id, "status", o.getStatus(), "refund", paid);
    }

    /** Saga 补偿：逆向取消已成功的子项 */
    @Transactional
    public Map<String, Object> compensate(Long id) {
        BookingOrder o = require(id);
        o.setStatus("COMPENSATING");
        appendTimeline(o, "COMPENSATING", "开始逆向补偿");
        orderMapper.updateById(o);
        try {
            // 外部供应商取消（Mock）：真实实现需逐个调用供应商撤销接口
            o.setStatus("COMPENSATED");
            appendTimeline(o, "COMPENSATED", "补偿完成");
            orderMapper.updateById(o);
            eventBus.publish(EventBus.EventTypes.BOOKING_COMPENSATE, D.map("orderNo", o.getOrderNo()));
            return D.map("bookingId", id, "status", o.getStatus());
        } catch (Exception e) {
            appendTimeline(o, "COMPENSATE_FAILED", e.getMessage());
            orderMapper.updateById(o);
            throw BizException.of(ErrorCode.SYSTEM_ERROR, "补偿失败，已进入死信等待人工处理");
        }
    }

    /** 超时未支付自动取消（每 60 秒扫描；生产用延迟队列） */
    @Scheduled(fixedDelay = 60_000)
    public void releaseTimeout() {
        List<BookingOrder> expired = orderMapper.selectList(Wrappers.<BookingOrder>lambdaQuery()
                .in(BookingOrder::getStatus, "CREATED", "PAYING")
                .lt(BookingOrder::getExpiresAt, LocalDateTime.now()));
        for (BookingOrder o : expired) {
            o.setStatus("CANCELLED");
            appendTimeline(o, "CANCELLED", "超时未支付，自动释放");
            orderMapper.updateById(o);
            resetTrip(o.getTripId());
            eventBus.publish(EventBus.EventTypes.BOOKING_TIMEOUT, D.map("orderNo", o.getOrderNo()));
            log.info("[booking] 超时释放 orderNo={}", o.getOrderNo());
        }
    }

    private void resetTrip(Long tripId) {
        TripRequest trip = tripMapper.selectById(tripId);
        if (trip != null && List.of("BOOKING", "BOOKED").contains(trip.getStatus())) {
            trip.setStatus("APPROVED");
            tripMapper.updateById(trip);
        }
    }

    private BookingOrder require(Long id) {
        BookingOrder o = orderMapper.selectById(id);
        if (o == null) {
            throw BizException.param("订单不存在");
        }
        if (!Objects.equals(o.getEmployeeId(), UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能查看自己的订单");
        }
        return o;
    }

    private void appendTimeline(BookingOrder o, String type, String remark) {
        List<Map<String, Object>> events = o.getTimelineJson() == null ? new ArrayList<>()
                : Json.read(o.getTimelineJson(), new TypeReference<>() {
        });
        events.add(event(type, remark));
        o.setTimelineJson(Json.write(events));
    }

    private Map<String, Object> event(String type, String remark) {
        return D.map("type", type, "at", LocalDateTime.now().toString(), "remark", remark);
    }

    /** 演示用 HMAC-SHA256 签名（真实支付按渠道文档实现） */
    public String sign(String raw) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(props.getPay().getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }
}