package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("draft")
public class Draft extends BaseEntity {
    private Long employeeId;
    /** TRIP_APPLY / EXPENSE_REPORT */
    private String scene;
    /** FORM / CHAT */
    private String mode;
    /** 槽位 JSON：{key: {value, source, confidence, updatedAt}} */
    private String slotsJson;

    private Integer version;

    /** ACTIVE / COMMITTED / EXPIRED / DISCARDED */
    private String status;
    private LocalDateTime expiresAt;
    private String bizType;
    private Long bizId;
}