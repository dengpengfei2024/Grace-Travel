package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("booking_order")
public class BookingOrder extends BaseEntity {
    private String orderNo;
    private Long tripId;
    private String quoteId;
    private Long employeeId;
    private BigDecimal amount;
    private String currency;
    /** CREATED / PAYING / PAID / CONFIRMED / FULFILLED / CANCELLED / FAILED / COMPENSATING / COMPENSATED */
    private String status;
    private String idempotencyKey;
    private String itemsJson;
    private String timelineJson;
    private LocalDateTime expiresAt;
    private LocalDateTime paidAt;
    private String payTradeNo;
}