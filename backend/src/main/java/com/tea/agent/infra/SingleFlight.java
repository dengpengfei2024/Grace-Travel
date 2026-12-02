package com.tea.agent.infra;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/**
 * 单飞（single-flight）：同一 session+round 只允许一个执行者。
 * Redis SETNX 抢锁 + 租约；抢不到直接回放已有 runId（不重复调模型）。
 */
@Service
@RequiredArgsConstructor
public class SingleFlight {

    private final CacheOps cache;

    public String tryAcquire(String key, Duration ttl) {
        String owner = UUID.randomUUID().toString();
        boolean ok = cache.setIfAbsent("sf:" + key, owner, ttl);
        return ok ? owner : null;
    }

    public boolean renew(String key, String owner, Duration ttl) {
        String cur = cache.get("sf:" + key);
        if (owner != null && owner.equals(cur)) {
            cache.set("sf:" + key, owner, ttl);
            return true;
        }
        return false;
    }

    public void release(String key, String owner) {
        String cur = cache.get("sf:" + key);
        if (owner != null && owner.equals(cur)) {
            cache.delete("sf:" + key);
        }
    }

    public String holder(String key) {
        return cache.get("sf:" + key);
    }

    public String runKey(String sessionId, long roundNo) {
        return "session:" + sessionId + ":" + roundNo;
    }
}