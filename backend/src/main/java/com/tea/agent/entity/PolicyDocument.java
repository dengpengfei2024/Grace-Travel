package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("policy_document")
public class PolicyDocument extends BaseEntity {
    private String title;
    private String fileName;
    private String fileUrl;
    /** EXTRACTING / READY / PUBLISHED / FAILED */
    private String status;
    private Integer currentVersion;
    private LocalDate effectiveFrom;
    private String scope;
    private LocalDateTime extractedAt;
    private Integer clauseCount;
}