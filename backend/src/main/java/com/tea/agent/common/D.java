package com.tea.agent.common;

import java.util.LinkedHashMap;
import java.util.Map;

/** 构造有序 Map（响应体拼装用，避免 Map.of 顺序不确定/不支持 null） */
public final class D {

    private D() {
    }

    public static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    public static Map<String, Object> map(Object... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("kv 必须成对");
        }
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    /** 链式 put（返回自身，便于一次链完） */
    public static Map<String, Object> of(String k, Object v) {
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put(k, v);
        return m;
    }

    public static Map<String, Object> with(LinkedHashMap<String, Object> m, String k, Object v) {
        m.put(k, v);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : Map.of();
    }
}