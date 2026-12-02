package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opinion_template")
public class OpinionTemplate extends BaseEntity {
    /** TRIP / EXPENSE / INVOICE */
    private String scene;
    /** APPROVER / FINANCE / ADMIN */
    private String roleScope;
    /** COMPLIANCE / BUDGET / INVOICE / MATERIAL / OTHER */
    private String category;
    private String title;
    private String content;
    /** [{key, path, required}] */
    private String variablesJson;
    private String defaultAction;
    private String defaultVisibility;
    /** NONE / AUTHOR / CHAIN */
    private String notifyPolicy;
    private Boolean enabled;
    private Integer sortOrder;
    private Integer usageCount;
    private Integer revision;
}