package com.tea.agent.infra;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;

/** 固定窗口限流：同一主体每分钟 N 次 */
@Service
@RequiredArgsConstructor
public class RateLimiter {

    private final CacheOps cache;

    public void check(String scope, Object subject, int perMinute) {
        if (perMinute <= 0) {
            return;
        }
        long minute = System.currentTimeMillis() / 60_000L;
        String key = "rl:" + scope + ":" + subject + ":" + minute;
        long count = cache.increment(key, Duration.ofSeconds(90));
        if (count > perMinute) {
            long retry = 60 - (System.currentTimeMillis() / 1000L % 60);
            throw BizException.of(ErrorCode.RATE_LIMITED, "触发限流，请 " + retry + " 秒后重试");
        }
    }
}