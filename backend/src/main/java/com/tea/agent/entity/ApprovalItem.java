package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_item")
public class ApprovalItem extends BaseEntity {
    /** TRIP / EXPENSE */
    private String bizType;
    private Long bizId;
    private String bizNo;
    /** MANAGER / FINANCE / DIRECTOR */
    private String node;
    private Long assigneeId;
    /** PENDING / APPROVED / REJECTED / RETURNED / TRANSFERRED / HOLDING / DELEGATED / AUTO_APPROVED / AUTO_REJECTED */
    private String status;
    private LocalDateTime slaDueAt;
    private LocalDateTime urgedAt;
    private Long delegationId;
    private Long onBehalfOf;
    private Boolean autoDecided;
    private Long ruleId;
    private Integer ruleVersion;
    private LocalDateTime decidedAt;

    private Integer version;

    private String summaryJson;
}