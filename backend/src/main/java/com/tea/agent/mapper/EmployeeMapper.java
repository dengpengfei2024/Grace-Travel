package com.tea.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tea.agent.entity.Employee;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EmployeeMapper extends BaseMapper<Employee> {
}