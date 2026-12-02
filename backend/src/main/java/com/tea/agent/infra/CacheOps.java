package com.tea.agent.infra;

import java.time.Duration;
import java.util.Set;

/**
 * 缓存抽象：Redis 可用时走 Redis；不可用时退化到进程内（便于无 VM 环境启动）。
 * 所有 key 由实现统一加前缀 tea:。
 */
public interface CacheOps {

    String get(String key);

    void set(String key, String value, Duration ttl);

    boolean setIfAbsent(String key, String value, Duration ttl);

    void delete(String key);

    long increment(String key, Duration ttl);

    boolean exists(String key);

    Set<String> keys(String pattern);
}