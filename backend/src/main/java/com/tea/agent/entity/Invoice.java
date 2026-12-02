package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("invoice")
public class Invoice extends BaseEntity {
    private String invoiceCode;
    private String invoiceNo;
    private BigDecimal amount;
    private BigDecimal taxAmount;
    private BigDecimal totalAmount;
    private LocalDate issueDate;
    /** VAT_SPECIAL / VAT_NORMAL / E_INVOICE */
    private String invoiceType;
    private String fileUrl;
    /** PENDING / VALID / INVALID / DUPLICATED */
    private String verifyStatus;
    /** OCR 原始结果 JSON */
    private String ocrRawJson;
    private Long duplicateOf;
    private Long employeeId;
}