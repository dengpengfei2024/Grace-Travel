package com.tea.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tea.agent.entity.BookingOrder;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BookingOrderMapper extends BaseMapper<BookingOrder> {
}