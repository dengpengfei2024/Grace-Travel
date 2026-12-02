package com.tea.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tea.agent.entity.ExpenseItem;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ExpenseItemMapper extends BaseMapper<ExpenseItem> {
}