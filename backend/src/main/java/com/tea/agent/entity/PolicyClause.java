package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("policy_clause")
public class PolicyClause extends BaseEntity {
    private Long docId;
    private Integer versionNo;
    private Integer seq;
    private String text;
    /** 规则 DSL（JSON 字符串）；null 表示说明性条款 */
    private String ruleDsl;
    private BigDecimal confidence;
    /** {page, paragraph} */
    private String sourceRef;
    private Boolean enabled;
    private Boolean needsReview;
    private String category;
}