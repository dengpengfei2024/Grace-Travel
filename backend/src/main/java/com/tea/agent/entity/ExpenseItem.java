package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("expense_item")
public class ExpenseItem extends BaseEntity {
    private Long reportId;
    /** AIRFARE / HOTEL / MEAL / TRANSPORT / OTHER */
    private String category;
    private BigDecimal amount;
    private String currency;
    private LocalDate expenseDate;
    private Long invoiceId;
    /** TRIP / MANUAL */
    private String source;
    /** 发票问题（内嵌在费用项上，避免多一张表）：DUPLICATED / TITLE_MISMATCH / AMOUNT_MISMATCH / MISSING / EXPIRED / FAKE_SUSPECT */
    private String issueType;
    private String issueSeverity;
    private String issueRemark;
    /** OPEN / RESOLVED */
    private String issueStatus;
    private String remark;
}