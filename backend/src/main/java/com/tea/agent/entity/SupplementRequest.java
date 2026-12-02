package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("supplement_request")
public class SupplementRequest extends BaseEntity {
    private Long reportId;
    /** [{category, reason, requiredFields:[], dueAt}] */
    private String itemsJson;
    private LocalDateTime dueAt;
    /** REQUESTED / SUBMITTED / CLOSED / EXPIRED / CANCELLED */
    private String status;
    private Long createdBy;
    private String remark;
    private LocalDateTime submittedAt;
    private Integer extendCount;
}