package com.tea.agent.module.ops;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tea.agent.common.D;
import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.AgentRun;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.infra.InProcessEventBus;
import com.tea.agent.mapper.AgentRunMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Tag(name = "11 运维观测")
@RestController
@RequestMapping("/api/v1/ops")
@RequiredArgsConstructor
public class OpsController {

    private final AgentRunMapper runMapper;
    private final CacheOps cache;
    private final AppProps props;
    private final ObjectProvider<InProcessEventBus> eventBus;

    @Operation(summary = "Agent 运行记录")
    @GetMapping("/agent/runs")
    public Result<PageResult<Map<String, Object>>> runs(@RequestParam(required = false) String status,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        var p = runMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<AgentRun>lambdaQuery()
                        .eq(status != null && !status.isBlank(), AgentRun::getStatus, status)
                        .orderByDesc(AgentRun::getCreatedAt));
        List<Map<String, Object>> list = p.getRecords().stream().map(r -> D.map(
                "runId", "r_" + r.getId(), "sessionId", "s_" + r.getSessionId(), "roundNo", r.getRoundNo(),
                "status", r.getStatus(), "tokensIn", r.getTokensIn(), "tokensOut", r.getTokensOut(),
                "toolCallCount", r.getToolCallCount(), "startedAt", r.getStartedAt(),
                "finishedAt", r.getFinishedAt(),
                "costMs", r.getStartedAt() != null && r.getFinishedAt() != null
                        ? java.time.Duration.between(r.getStartedAt(), r.getFinishedAt()).toMillis() : null)).toList();
        return Result.ok(PageResult.of(list, p.getTotal(), page, size));
    }

    @Operation(summary = "单次运行详情")
    @GetMapping("/agent/runs/{id}")
    public Result<Map<String, Object>> run(@PathVariable Long id) {
        AgentRun r = runMapper.selectById(id);
        if (r == null) {
            return Result.ok(Map.of());
        }
        return Result.ok(D.map("runId", "r_" + r.getId(), "status", r.getStatus(),
                "result", r.getResultJson(), "errorMsg", r.getErrorMsg(),
                "leaseOwner", r.getLeaseOwner(), "leaseExpireAt", r.getLeaseExpireAt()));
    }

    @Operation(summary = "单飞占用监控")
    @GetMapping("/single-flight")
    public Result<List<String>> singleFlight() {
        Set<String> keys = cache.keys("sf:*");
        return Result.ok(keys.stream().toList());
    }

    @Operation(summary = "关键指标")
    @GetMapping("/metrics")
    public Result<Map<String, Object>> metrics() {
        long total = runMapper.selectCount(Wrappers.<AgentRun>lambdaQuery());
        long failed = runMapper.selectCount(Wrappers.<AgentRun>lambdaQuery().eq(AgentRun::getStatus, "FAILED"));
        long replayed = runMapper.selectCount(Wrappers.<AgentRun>lambdaQuery().eq(AgentRun::getStatus, "REPLAYED"));
        List<Map<String, Object>> events = eventBus.getIfAvailable() == null
                ? List.of() : eventBus.getIfAvailable().recent(20);
        return Result.ok(D.map("agentRuns", total, "failed", failed, "replayed", replayed,
                "replayRate", total == 0 ? 0 : (double) replayed / total,
                "aiEnabled", props.getAi().isEnabled(),
                "redisEnabled", props.getRedis().isEnabled(),
                "mqEnabled", props.getMq().isEnabled(),
                "recentEvents", events));
    }

    @Operation(summary = "模型配置")
    @GetMapping("/models")
    public Result<Map<String, Object>> models() {
        return Result.ok(D.map("defaultModel", props.getAi().getDefaultModel(),
                "extractionModel", props.getAi().getExtractionModel(),
                "visionModel", props.getAi().getVisionModel(),
                "timeoutSeconds", props.getAi().getTimeoutSeconds(),
                "aiEnabled", props.getAi().isEnabled()));
    }

    @Operation(summary = "运行时切换模型（灰度）")
    @PutMapping("/models/{id}")
    public Result<Map<String, Object>> switchModel(@PathVariable String id, @RequestBody Map<String, Object> body) {
        cache.set("cfg:model:" + id, com.tea.agent.common.Json.write(body), java.time.Duration.ofDays(30));
        return Result.ok(D.map("model", id, "applied", body, "note", "写入配置缓存，下一次请求生效"));
    }
}