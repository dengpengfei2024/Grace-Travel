package com.tea.agent.module.chat;

import com.tea.agent.common.Result;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.RateLimiter;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@Tag(name = "02 Agent 会话")
@RestController
@RequestMapping("/api/v1/agent/sessions")
@RequiredArgsConstructor
@Slf4j
public class ChatController {

    private final ChatService chatService;
    private final RateLimiter rateLimiter;
    private final AppProps props;

    @Operation(summary = "创建会话（TRIP_PLAN/EXPENSE/POLICY_QA）")
    @PostMapping
    public Result<Map<String, Object>> create(@RequestBody(required = false) Map<String, Object> body) {
        String scene = body == null ? "TRIP_PLAN" : String.valueOf(body.getOrDefault("scene", "TRIP_PLAN"));
        Long tripId = body == null || body.get("tripId") == null ? null
                : Long.valueOf(String.valueOf(body.get("tripId")));
        return Result.ok(chatService.createSession(scene, tripId));
    }

    @Operation(summary = "会话详情")
    @GetMapping("/{sid}")
    public Result<Map<String, Object>> session(@PathVariable String sid) {
        return Result.ok(chatService.getSession(parse(sid)));
    }

    @Operation(summary = "关闭会话")
    @DeleteMapping("/{sid}")
    public Result<Void> close(@PathVariable String sid) {
        chatService.close(parse(sid));
        return Result.ok();
    }

    @Operation(summary = "发送消息（单飞，抢不到锁回放已有 run）")
    @PostMapping("/{sid}/messages")
    public Result<Map<String, Object>> send(@PathVariable String sid,
                                            @RequestBody Map<String, Object> body) {
        rateLimiter.check("agent-msg", UserContext.userId(), props.getLimits().getAgentPerMinute());
        return Result.ok(chatService.sendMessage(parse(sid),
                String.valueOf(body.get("content")),
                body.get("clientMsgId") == null ? null : String.valueOf(body.get("clientMsgId"))));
    }

    @Operation(summary = "消息列表")
    @GetMapping("/{sid}/messages")
    public Result<Map<String, Object>> messages(@PathVariable String sid,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return Result.ok(chatService.messages(parse(sid), page, Math.min(size, 100)));
    }

    @Operation(summary = "SSE 流式输出（token/tool_call/done）")
    @GetMapping(value = "/{sid}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String sid, @RequestParam(required = false) String runId) {
        SseEmitter emitter = new SseEmitter(120_000L);
        Long sessionId = parse(sid);
        try {
            Map<String, Object> payload = chatService.streamPayload(sessionId, runId);
            String reply = String.valueOf(payload.getOrDefault("reply", ""));
            emitter.send(SseEmitter.event().name("plan_update").data(Map.of("step", 1, "total", 2)));
            int chunk = 24;
            for (int i = 0; i < reply.length(); i += chunk) {
                String delta = reply.substring(i, Math.min(reply.length(), i + chunk));
                emitter.send(SseEmitter.event().name("token").data(Map.of("delta", delta)));
            }
            emitter.send(SseEmitter.event().name("done")
                    .data(Map.of("runId", payload.get("runId"), "status", payload.get("status"))));
            emitter.complete();
        } catch (Exception e) {
            log.warn("[sse] {}", e.getMessage());
            try {
                emitter.send(SseEmitter.event().name("error")
                        .data(Map.of("code", 40003, "message", String.valueOf(e.getMessage()))));
            } catch (Exception ignored) {
                // 客户端已断开
            }
            emitter.complete();
        }
        return emitter;
    }

    @Operation(summary = "断点恢复（快照 + 版本号）")
    @PostMapping("/{sid}/resume")
    public Result<Map<String, Object>> resume(@PathVariable String sid) {
        return Result.ok(chatService.resume(parse(sid)));
    }

    @Operation(summary = "取消当前轮次")
    @PostMapping("/{sid}/cancel")
    public Result<Map<String, Object>> cancel(@PathVariable String sid) {
        return Result.ok(chatService.cancel(parse(sid)));
    }

    private Long parse(String sid) {
        String s = sid.startsWith("s_") ? sid.substring(2) : sid;
        return Long.valueOf(s);
    }
}