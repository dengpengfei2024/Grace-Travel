package com.tea.agent.infra;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

/** 进程内事件总线（默认）：打日志 + 保留最近 200 条供 /ops 观测 */
@Slf4j
@Service
@ConditionalOnProperty(name = "tea.mq.enabled", havingValue = "false", matchIfMissing = true)
public class InProcessEventBus implements EventBus {

    private static final int CAPACITY = 200;
    private final Deque<Event> recent = new ConcurrentLinkedDeque<>();

    @Override
    public void publish(String type, Map<String, Object> payload) {
        Event e = new Event(type, payload, LocalDateTime.now());
        recent.addFirst(e);
        while (recent.size() > CAPACITY) {
            recent.pollLast();
        }
        log.info("[event] {} {}", type, payload);
        // 通知类事件在 demo 中只落日志；接入企微/短信时在此扩展
    }

    public List<Map<String, Object>> recent(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        int i = 0;
        for (Event e : recent) {
            if (i++ >= limit) {
                break;
            }
            out.add(Map.of("type", e.type(), "payload", e.payload(), "at", e.at().toString()));
        }
        return out;
    }
}