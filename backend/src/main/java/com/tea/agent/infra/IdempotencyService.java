package com.tea.agent.infra;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * 幂等：Idempotency-Key → 首次结果缓存（默认 24h）。
 * 并发同 key：SETNX 标记，抢不到标记直接拒绝（30006），避免重复扣费/重复下单。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    public static final Duration RESULT_TTL = Duration.ofHours(24);
    private static final Duration LOCK_TTL = Duration.ofSeconds(15);

    private final CacheOps cache;

    public <T> T run(String scope, String idemKey, Class<T> type, Supplier<T> supplier) {
        if (idemKey == null || idemKey.isBlank()) {
            return supplier.get();
        }
        String resultKey = "idem:result:" + scope + ":" + idemKey;
        String cached = cache.get(resultKey);
        if (cached != null) {
            log.info("[idem] replay scope={} key={}", scope, idemKey);
            return Json.read(cached, type);
        }
        String lockKey = "idem:lock:" + scope + ":" + idemKey;
        if (!cache.setIfAbsent(lockKey, "1", LOCK_TTL)) {
            throw BizException.of(ErrorCode.DUPLICATE_SUBMIT, "相同 Idempotency-Key 正在处理中");
        }
        try {
            T result = supplier.get();
            cache.set(resultKey, Json.write(result), RESULT_TTL);
            return result;
        } finally {
            cache.delete(lockKey);
        }
    }
}