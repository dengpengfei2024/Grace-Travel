package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("agent_session")
public class AgentSession extends BaseEntity {
    private Long userId;
    /** TRIP_PLAN / EXPENSE / POLICY_QA */
    private String scene;
    private Long tripId;
    /** ACTIVE / CLOSED / EXPIRED */
    private String status;
    private Integer snapshotVersion;
    /** 运行态槽位 JSON（热数据，Redis 里是运行态，这里是冷快照） */
    private String slotsJson;
    private String contextJson;
    private LocalDateTime lastActiveAt;
    private LocalDateTime expiresAt;
}