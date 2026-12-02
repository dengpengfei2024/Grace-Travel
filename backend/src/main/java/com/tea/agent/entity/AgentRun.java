package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("agent_run")
public class AgentRun extends BaseEntity {
    private Long sessionId;
    private Long roundNo;
    /** QUEUED / RUNNING / SUCCEEDED / FAILED / TIMEOUT / CANCELLED / REPLAYED */
    private String status;
    private String leaseOwner;
    private LocalDateTime leaseExpireAt;
    private String resultJson;
    private Integer tokensIn;
    private Integer tokensOut;
    private Integer toolCallCount;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String errorMsg;
}