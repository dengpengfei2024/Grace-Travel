package com.tea.agent.infra;

import com.tea.agent.config.AppProps;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;

/** Redis 实现（tea.redis.enabled=true，默认） */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "tea.redis.enabled", havingValue = "true", matchIfMissing = true)
public class RedisCacheOps implements CacheOps {

    private final StringRedisTemplate redis;
    private final AppProps props;

    private String k(String key) {
        return props.getRedis().getKeyPrefix() + key;
    }

    @Override
    public String get(String key) {
        return redis.opsForValue().get(k(key));
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            redis.opsForValue().set(k(key), value);
        } else {
            redis.opsForValue().set(k(key), value, ttl);
        }
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        Boolean ok = ttl == null || ttl.isZero()
                ? redis.opsForValue().setIfAbsent(k(key), value)
                : redis.opsForValue().setIfAbsent(k(key), value, ttl);
        return Boolean.TRUE.equals(ok);
    }

    @Override
    public void delete(String key) {
        redis.delete(k(key));
    }

    @Override
    public long increment(String key, Duration ttl) {
        Long v = redis.opsForValue().increment(k(key));
        if (v != null && v == 1L && ttl != null) {
            redis.expire(k(key), ttl);
        }
        return v == null ? 0L : v;
    }

    @Override
    public boolean exists(String key) {
        return Boolean.TRUE.equals(redis.hasKey(k(key)));
    }

    @Override
    public Set<String> keys(String pattern) {
        Set<String> raw = redis.keys(k(pattern));
        return raw == null ? Set.of()
                : raw.stream().map(s -> s.substring(props.getRedis().getKeyPrefix().length()))
                .collect(Collectors.toSet());
    }
}