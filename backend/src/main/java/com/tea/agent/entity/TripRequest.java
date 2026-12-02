package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("trip_request")
public class TripRequest extends BaseEntity {
    private Long employeeId;
    private String tripNo;
    private String purpose;
    /** DOMESTIC / INTERNATIONAL */
    private String tripType;
    private String origin;
    private String destination;
    /** TIER_1 / TIER_2 / OTHER */
    private String cityLevel;
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal budgetAmount;
    private String currency;
    /** DRAFT / APPROVING / APPROVED / BOOKING / BOOKED / COMPLETED / CANCELLED */
    private String status;
    /** 行程段 JSON 数组 */
    private String segmentsJson;
    /** 确认快照 JSON（行程+报价+合规结论+规则版本） */
    private String snapshotJson;
    private LocalDateTime confirmedAt;
    private Integer planCardVersion;
    private String overLimitReason;
    private BigDecimal totalAmount;
}