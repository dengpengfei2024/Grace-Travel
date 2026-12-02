package com.tea.agent.infra;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 进程内实现：tea.redis.enabled=false 时启用。
 * 仅用于本机无 Redis 的演示；单机语义与 Redis 等价，多实例不保证。
 */
@Component
@ConditionalOnProperty(name = "tea.redis.enabled", havingValue = "false")
public class LocalCacheOps implements CacheOps {

    private record Entry(String value, long expireAt) {
        boolean expired() {
            return expireAt > 0 && System.currentTimeMillis() > expireAt;
        }
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Long> counters = new ConcurrentHashMap<>();

    private long expireAt(Duration ttl) {
        return ttl == null || ttl.isZero() ? 0L : System.currentTimeMillis() + ttl.toMillis();
    }

    private Entry alive(String key) {
        Entry e = store.get(key);
        if (e != null && e.expired()) {
            store.remove(key);
            return null;
        }
        return e;
    }

    @Override
    public String get(String key) {
        Entry e = alive(key);
        return e == null ? null : e.value();
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        store.put(key, new Entry(value, expireAt(ttl)));
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        Entry old = alive(key);
        if (old != null) {
            return false;
        }
        store.put(key, new Entry(value, expireAt(ttl)));
        return true;
    }

    @Override
    public void delete(String key) {
        store.remove(key);
        counters.remove(key);
    }

    @Override
    public long increment(String key, Duration ttl) {
        Entry old = alive(key);
        if (old == null) {
            store.put(key, new Entry("0", expireAt(ttl)));
        }
        long v = counters.merge(key, 1L, Long::sum);
        store.computeIfPresent(key, (k2, e) -> new Entry(String.valueOf(v), e.expireAt()));
        return v;
    }

    @Override
    public boolean exists(String key) {
        return alive(key) != null;
    }

    @Override
    public Set<String> keys(String pattern) {
        String regex = pattern.replace(".", "\\.").replace("*", ".*");
        Pattern p = Pattern.compile(regex);
        return store.keySet().stream()
                .filter(k -> alive(k) != null && p.matcher(k).matches())
                .collect(Collectors.toSet());
    }
}