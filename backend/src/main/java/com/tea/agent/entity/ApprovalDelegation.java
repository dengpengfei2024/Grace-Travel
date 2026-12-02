package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_delegation")
public class ApprovalDelegation extends BaseEntity {
    private Long principalId;
    private Long delegateId;
    /** {bizTypes:[], deptIds:[], maxAmount:"5000.00"} */
    private String scopeJson;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    /** ACTIVE / CANCELLED / EXPIRED */
    private String status;
    private Boolean opinionVisibility;
    private String remark;
}