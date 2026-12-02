package com.tea.agent.infra.data;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.config.AppProps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * 真实外部数据统一出口（live / record / replay）。
 * 约定：key 使用固定不变的名字（如 "amadeus/flight-offers"），保证回放能命中；
 * 同一 key 多次录制会覆盖，演示场景足够。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataGateway {

    private final AppProps props;
    private final FixtureStore fixtures;

    public String mode() {
        return props.getData().getMode();
    }

    public <T> T call(String key, Class<T> type, Supplier<T> live) {
        String mode = mode();
        if ("replay".equalsIgnoreCase(mode)) {
            T v = fixtures.load(key, type);
            if (v == null) {
                throw BizException.of(ErrorCode.SUPPLIER_UNAVAILABLE,
                        "回放模式缺少数据：" + key + "（请用 record 模式先录一次，或切回 live）");
            }
            log.info("[data] replay {}", key);
            return v;
        }
        if ("record".equalsIgnoreCase(mode)) {
            T v = live.get();
            fixtures.save(key, v);
            log.info("[data] record {}", key);
            return v;
        }
        return live.get();
    }
}