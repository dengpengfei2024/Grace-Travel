package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("expense_report")
public class ExpenseReport extends BaseEntity {
    private String reportNo;
    private Long employeeId;
    private Long tripId;
    private BigDecimal totalAmount;
    private String currency;
    /** DRAFT / SUBMITTED / APPROVING / APPROVED / PAID / RETURNED / NEED_SUPPLEMENT / SUPPLEMENT_EXPIRED */
    private String status;
    private LocalDateTime submittedAt;
    private LocalDateTime approvedAt;
    private String overLimitReason;
}