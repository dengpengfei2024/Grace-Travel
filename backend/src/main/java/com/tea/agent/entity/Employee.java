package com.tea.agent.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("employee")
public class Employee extends BaseEntity {
    private String name;
    private String phone;
    private Long deptId;
    private String level;
    private String role;
    private Integer status;
    private String email;
}