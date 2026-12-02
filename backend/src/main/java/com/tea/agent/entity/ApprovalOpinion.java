package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("approval_opinion")
public class ApprovalOpinion extends BaseEntity {
    private String bizType;
    private Long bizId;
    private String node;
    private Long authorId;
    private String authorName;
    private String authorRole;
    /** APPROVE / REJECT / RETURN / TRANSFER / ADD_SIGN / HOLD / RESUME / COMMENT */
    private String action;
    private String content;
    /** PUBLIC / APPROVER_ONLY / FINANCE_ONLY / PRIVATE */
    private String visibility;
    private Long parentId;
    private Long rootId;
    private Integer depth;
    private String attachmentsJson;
    private String mentionsJson;
    private Long templateId;
    private LocalDateTime deletedAt;
    private Integer revision;
}