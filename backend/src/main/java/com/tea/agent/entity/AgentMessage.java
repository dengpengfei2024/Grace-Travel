package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("agent_message")
public class AgentMessage extends BaseEntity {
    private Long sessionId;
    /** USER / ASSISTANT / TOOL */
    private String role;
    private String content;
    private String toolCallsJson;
    private String runId;
}