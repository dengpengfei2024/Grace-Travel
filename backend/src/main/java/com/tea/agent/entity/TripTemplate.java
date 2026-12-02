package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("trip_template")
public class TripTemplate extends BaseEntity {
    private Long ownerId;
    private String name;
    /** 与 draft.slots 同构的 JSON */
    private String payloadJson;
    /** PRIVATE / DEPT / PUBLIC */
    private String visibility;
    private Integer usageCount;

    @TableLogic
    private Integer deleted;
}