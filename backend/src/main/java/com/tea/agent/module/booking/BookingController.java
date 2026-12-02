package com.tea.agent.module.booking;

import com.tea.agent.common.Result;
import com.tea.agent.infra.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "08 预订与支付")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;
    private final IdempotencyService idem;

    @Operation(summary = "创建预订（必须幂等键；下单前二次校验）")
    @PostMapping("/bookings")
    public Result<Map<String, Object>> create(@RequestHeader("Idempotency-Key") String key,
                                              @RequestBody Map<String, Object> body) {
        String quoteId = String.valueOf(body.get("quoteId"));
        Long tripId = Long.valueOf(String.valueOf(body.get("tripId")));
        Map<String, Object> created = idem.run("booking:" + quoteId, key, Map.class,
                () -> bookingService.create(quoteId, tripId, body));
        return Result.ok(created);
    }

    @Operation(summary = "订单详情")
    @GetMapping("/bookings/{id}")
    public Result<Map<String, Object>> get(@PathVariable Long id) {
        return Result.ok(bookingService.get(id));
    }

    @Operation(summary = "订单时间线")
    @GetMapping("/bookings/{id}/timeline")
    public Result<Map<String, Object>> timeline(@PathVariable Long id) {
        return Result.ok(bookingService.timeline(id));
    }

    @Operation(summary = "发起支付（Mock）")
    @PostMapping("/bookings/{id}/pay")
    public Result<Map<String, Object>> pay(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(bookingService.pay(id, String.valueOf(body.getOrDefault("channel", "ALIPAY"))));
    }

    @Operation(summary = "取消订单")
    @PostMapping("/bookings/{id}/cancel")
    public Result<Map<String, Object>> cancel(@PathVariable Long id) {
        return Result.ok(bookingService.cancel(id));
    }

    @Operation(summary = "手动补偿（Saga）")
    @PostMapping("/bookings/{id}/compensate")
    public Result<Map<String, Object>> compensate(@PathVariable Long id) {
        return Result.ok(bookingService.compensate(id));
    }

    // ---------- 开放回调（无鉴权，验签 + 幂等） ----------

    @Operation(summary = "支付回调（验签 + 金额校验 + 幂等）")
    @PostMapping("/open/pay/callback")
    public Result<Map<String, Object>> payCallback(@RequestBody Map<String, Object> body) {
        return Result.ok(bookingService.payCallback(body));
    }

    @Operation(summary = "演示：生成支付回调签名（仅 Mock 环境）")
    @GetMapping("/open/pay/mock-sign")
    public Result<Map<String, Object>> mockSign(@RequestParam String orderNo,
                                                @RequestParam String tradeNo,
                                                @RequestParam String amount) {
        String sign = bookingService.sign(orderNo + "|" + tradeNo + "|" + amount);
        return Result.ok(Map.of("sign", sign,
                "body", Map.of("orderNo", orderNo, "tradeNo", tradeNo, "amount", amount, "sign", sign)));
    }
}