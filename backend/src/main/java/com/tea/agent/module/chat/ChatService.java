package com.tea.agent.module.chat;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.AgentMessage;
import com.tea.agent.entity.AgentRun;
import com.tea.agent.entity.AgentSession;
import com.tea.agent.infra.EventBus;
import com.tea.agent.infra.SingleFlight;
import com.tea.agent.mapper.AgentMessageMapper;
import com.tea.agent.mapper.AgentRunMapper;
import com.tea.agent.mapper.AgentSessionMapper;
import com.tea.agent.module.ai.AiService;
import com.tea.agent.module.draft.DraftService;
import com.tea.agent.module.policy.PolicyService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 会话：单飞（同一轮只允许一个 run，抢不到直接回放）+ 消息落库 + 断点恢复（快照 CAS）。
 * 说明：demo 采用同步执行 + SSE 回放结果；生产应改为异步 token 流（见 README「已知简化」）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final AgentSessionMapper sessionMapper;
    private final AgentMessageMapper messageMapper;
    private final AgentRunMapper runMapper;
    private final SingleFlight singleFlight;
    private final AiService aiService;
    private final DraftService draftService;
    private final PolicyService policyService;
    private final EventBus eventBus;
    private final AppProps props;
    private final ObjectProvider<ChatClient> chatClientProvider;

    public Map<String, Object> createSession(String scene, Long tripId) {
        AgentSession s = new AgentSession();
        s.setTenantId(UserContext.tenantId());
        s.setUserId(UserContext.userId());
        s.setScene(scene == null ? "TRIP_PLAN" : scene);
        s.setTripId(tripId);
        s.setStatus("ACTIVE");
        s.setSnapshotVersion(1);
        s.setSlotsJson("{}");
        s.setLastActiveAt(LocalDateTime.now());
        s.setExpiresAt(LocalDateTime.now().plusHours(4));
        sessionMapper.insert(s);
        return D.map("sessionId", "s_" + s.getId(), "id", s.getId(), "status", s.getStatus(),
                "expiresAt", s.getExpiresAt().toString());
    }

    public Map<String, Object> getSession(Long id) {
        AgentSession s = require(id);
        return D.map("sessionId", "s_" + s.getId(), "scene", s.getScene(), "status", s.getStatus(),
                "tripId", s.getTripId(), "snapshotVersion", s.getSnapshotVersion(),
                "slots", Json.read(s.getSlotsJson(), new TypeReference<>() {
                }),
                "expiresAt", s.getExpiresAt());
    }

    public void close(Long id) {
        AgentSession s = require(id);
        s.setStatus("CLOSED");
        sessionMapper.updateById(s);
    }

    public Map<String, Object> messages(Long id, int page, int size) {
        require(id);
        var p = messageMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<AgentMessage>lambdaQuery().eq(AgentMessage::getSessionId, id)
                        .orderByAsc(AgentMessage::getCreatedAt));
        return D.map("list", p.getRecords().stream().map(m -> D.map(
                "messageId", m.getId(), "role", m.getRole(), "content", m.getContent(),
                "toolCalls", m.getToolCallsJson() == null ? List.of()
                        : Json.read(m.getToolCallsJson(), new TypeReference<>() {
                }),
                "runId", m.getRunId(), "createdAt", m.getCreatedAt())).toList(),
                "total", p.getTotal(), "page", page, "size", size);
    }

    public Map<String, Object> sendMessage(Long sessionId, String content, String clientMsgId) {
        AgentSession s = require(sessionId);
        if (!"ACTIVE".equals(s.getStatus())) {
            throw BizException.of(ErrorCode.SESSION_EXPIRED, "会话已关闭或过期");
        }
        long round = runMapper.selectCount(Wrappers.<AgentRun>lambdaQuery()
                .eq(AgentRun::getSessionId, sessionId)) + 1;
        String lockKey = singleFlight.runKey("s_" + sessionId, round);
        String owner = singleFlight.tryAcquire(lockKey, Duration.ofSeconds(60));
        if (owner == null) {
            AgentRun running = runMapper.selectOne(Wrappers.<AgentRun>lambdaQuery()
                    .eq(AgentRun::getSessionId, sessionId).orderByDesc(AgentRun::getCreatedAt).last("limit 1"));
            if (running != null) {
                return D.map("messageId", null, "runId", "r_" + running.getId(), "status", "REPLAYED",
                        "streamUrl", "/api/v1/agent/sessions/s_" + sessionId + "/stream?runId=r_" + running.getId(),
                        "note", "同一轮已有执行者，直接回放已有 run");
            }
            throw BizException.of(ErrorCode.SINGLE_FLIGHT_BUSY);
        }

        AgentRun run = new AgentRun();
        run.setTenantId(s.getTenantId());
        run.setSessionId(sessionId);
        run.setRoundNo(round);
        run.setStatus("RUNNING");
        run.setLeaseOwner(owner);
        run.setLeaseExpireAt(LocalDateTime.now().plusSeconds(60));
        run.setStartedAt(LocalDateTime.now());
        runMapper.insert(run);

        AgentMessage userMsg = new AgentMessage();
        userMsg.setTenantId(s.getTenantId());
        userMsg.setSessionId(sessionId);
        userMsg.setRole("USER");
        userMsg.setContent(content);
        userMsg.setRunId("r_" + run.getId());
        messageMapper.insert(userMsg);

        try {
            String reply = reply(s, content);
            AgentMessage bot = new AgentMessage();
            bot.setTenantId(s.getTenantId());
            bot.setSessionId(sessionId);
            bot.setRole("ASSISTANT");
            bot.setContent(reply);
            bot.setRunId("r_" + run.getId());
            messageMapper.insert(bot);

            run.setStatus("SUCCEEDED");
            run.setFinishedAt(LocalDateTime.now());
            run.setResultJson(Json.write(D.map("reply", reply, "messageId", bot.getId())));
            run.setTokensIn(content.length() / 2);
            run.setTokensOut(reply.length() / 2);
            runMapper.updateById(run);

            s.setLastActiveAt(LocalDateTime.now());
            s.setSnapshotVersion(s.getSnapshotVersion() == null ? 2 : s.getSnapshotVersion() + 1);
            sessionMapper.updateById(s);
            eventBus.publish(EventBus.EventTypes.AGENT_RUN_FINISHED,
                    D.map("runId", run.getId(), "status", run.getStatus()));

            return D.map("messageId", bot.getId(), "runId", "r_" + run.getId(), "status", "SUCCEEDED",
                    "streamUrl", "/api/v1/agent/sessions/s_" + sessionId + "/stream?runId=r_" + run.getId());
        } catch (Exception e) {
            log.error("[chat] agent run failed", e);
            run.setStatus("FAILED");
            run.setFinishedAt(LocalDateTime.now());
            run.setErrorMsg(e.getMessage());
            runMapper.updateById(run);
            throw BizException.of(ErrorCode.MODEL_CALL_FAILED, "模型调用失败：" + e.getMessage());
        } finally {
            singleFlight.release(lockKey, owner);
        }
    }

    /** SSE：把已完成 run 的回复分片推送（token → done） */
    public Map<String, Object> streamPayload(Long sessionId, String runId) {
        require(sessionId);
        AgentRun run = runMapper.selectOne(Wrappers.<AgentRun>lambdaQuery()
                .eq(AgentRun::getSessionId, sessionId).orderByDesc(AgentRun::getCreatedAt).last("limit 1"));
        if (run == null) {
            throw BizException.param("运行记录不存在，请先发送消息");
        }
        Map<String, Object> result = run.getResultJson() == null ? Map.of()
                : Json.read(run.getResultJson(), new TypeReference<>() {
        });
        return D.map("runId", "r_" + run.getId(), "status", run.getStatus(),
                "reply", result.getOrDefault("reply", ""),
                "messageId", result.get("messageId"));
    }

    public Map<String, Object> resume(Long sessionId) {
        AgentSession s = require(sessionId);
        List<AgentMessage> recent = messageMapper.selectList(Wrappers.<AgentMessage>lambdaQuery()
                .eq(AgentMessage::getSessionId, sessionId).orderByDesc(AgentMessage::getCreatedAt).last("limit 10"));
        return D.map("sessionId", "s_" + sessionId, "snapshotVersion", s.getSnapshotVersion(),
                "restoredAt", LocalDateTime.now().toString(), "pendingToolCalls", List.of(),
                "context", D.map("slots", Json.read(s.getSlotsJson(), new TypeReference<>() {
                }), "recentMessages", recent.size()),
                "status", s.getStatus());
    }

    public Map<String, Object> cancel(Long sessionId) {
        AgentRun run = runMapper.selectOne(Wrappers.<AgentRun>lambdaQuery()
                .eq(AgentRun::getSessionId, sessionId).in(AgentRun::getStatus, "RUNNING", "QUEUED")
                .orderByDesc(AgentRun::getCreatedAt).last("limit 1"));
        if (run == null) {
            return D.map("runId", null, "status", "CANCELLED");
        }
        run.setStatus("CANCELLED");
        run.setFinishedAt(LocalDateTime.now());
        runMapper.updateById(run);
        return D.map("runId", "r_" + run.getId(), "status", run.getStatus());
    }

    // ---------------- 内部 ----------------

    private AgentSession require(Long id) {
        AgentSession s = sessionMapper.selectById(id);
        if (s == null) {
            throw BizException.of(ErrorCode.SESSION_EXPIRED, "会话不存在");
        }
        if (!Objects.equals(s.getUserId(), UserContext.userId()) && !UserContext.get().isAdmin()) {
            throw BizException.of(ErrorCode.FORBIDDEN, "只能操作自己的会话");
        }
        return s;
    }

    /** 有模型走模型，无模型走确定性降级 */
    private String reply(AgentSession s, String content) {
        ChatClient client = chatClientProvider.getIfAvailable();
        if (client != null && aiService.available()) {
            try {
                String userPrompt = "场景=" + s.getScene() + "；已有槽位=" + s.getSlotsJson() + "；用户说：" + content;
                String answer = client.prompt().user(userPrompt).call().content();
                if (answer != null && !answer.isBlank()) {
                    return answer;
                }
            } catch (Exception e) {
                log.warn("[chat] 模型调用失败，转降级：{}", e.getMessage());
            }
        }
        return fallback(s, content);
    }

    /** 模型不可用时的确定性回复：仍能完成抽取 + 制度解释，保证 demo 可演示 */
    private String fallback(AgentSession s, String content) {
        StringBuilder sb = new StringBuilder();
        if ("POLICY_QA".equals(s.getScene())) {
            Map<String, Object> explain = policyService.explain(content, Map.of());
            sb.append(explain.get("answer"));
            Object cites = explain.get("citations");
            if (cites instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m) {
                sb.append("\n依据：").append(m.get("text"));
            }
            return sb.toString();
        }
        Map<String, Object> draft = draftService.quickCreate(content);
        Object slots = draft.get("slots");
        sb.append("（当前未配置模型 key，已用规则引擎处理）\n");
        sb.append("我从你的描述里抽到：").append(slots);
        sb.append("\n还缺：").append(draft.get("missingKeys"));
        sb.append("\n下一步：补齐后调用 POST /api/v1/employee/drafts/")
                .append(draft.get("draftId")).append("/commit 生成差旅申请。");
        return sb.toString();
    }

    public Duration sessionTtl() {
        return Duration.ofHours(4);
    }

    public AppProps props() {
        return props;
    }
}