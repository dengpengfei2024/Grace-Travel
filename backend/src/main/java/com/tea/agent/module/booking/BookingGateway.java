package com.tea.agent.module.booking;

import com.tea.agent.entity.BookingOrder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 出票网关：把"订单已支付 → 出票"这步外部动作抽象出来。
 * 默认 Mock；配置 Duffel 测试环境后切到真实（测试）出票，失败不影响主流程（保留 PAID 待补偿）。
 */
public interface BookingGateway {

    String name();

    /** 返回票号；返回 null 表示出票失败，由 Saga 补偿处理 */
    String issue(BookingOrder order);
}

@Slf4j
@Component
@ConditionalOnProperty(name = "tea.providers.duffel.enabled", havingValue = "false", matchIfMissing = true)
class MockBookingGateway implements BookingGateway {

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public String issue(BookingOrder order) {
        log.info("[booking] Mock 出票 orderNo={}", order.getOrderNo());
        return "MOCK-" + order.getOrderNo();
    }
}