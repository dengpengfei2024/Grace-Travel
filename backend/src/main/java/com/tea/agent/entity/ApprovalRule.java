package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_rule")
public class ApprovalRule extends BaseEntity {
    private String name;
    private Integer priority;
    /** {deptIds, levels, tripTypes, bizTypes} */
    private String scopeJson;
    /** {all:[{field,op,value}], any:[]} */
    private String conditionJson;
    /** AUTO_APPROVE / AUTO_REJECT / SKIP_NODE */
    private String action;
    private String targetNode;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private Integer version;
    private Boolean enabled;
    private Integer hitCount;
}