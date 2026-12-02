package com.tea.agent.module.approval;

import com.tea.agent.common.D;
import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Tag(name = "06 审批（动作/批量/时效/代理/规则）")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalActionService actionService;
    private final ApprovalFlowService flowService;
    private final ApprovalRuleService ruleService;
    private final OpinionService opinionService;
    private final CacheOps cache;

    // ---------- 待办与摘要 ----------

    @Operation(summary = "待办审批列表")
    @GetMapping("/employee/approvals")
    public Result<PageResult<Map<String, Object>>> pending(@RequestParam(defaultValue = "1") int page,
                                                           @RequestParam(defaultValue = "20") int size) {
        List<Map<String, Object>> all = flowService.pendingOf(UserContext.userId())
                .stream().map(flowService::itemView).toList();
        int from = Math.min((page - 1) * size, all.size());
        int to = Math.min(from + size, all.size());
        return Result.ok(PageResult.of(new ArrayList<>(all.subList(from, to)), all.size(), page, size));
    }

    @Operation(summary = "审批摘要 + 合规风险提示")
    @GetMapping("/employee/approvals/{id}/summary")
    public Result<Map<String, Object>> summary(@PathVariable Long id) {
        return Result.ok(flowService.summary(id));
    }

    @Operation(summary = "意见模板推荐")
    @GetMapping("/employee/approvals/{id}/opinion-suggestions")
    public Result<Map<String, Object>> suggestions(@PathVariable Long id) {
        return Result.ok(opinionService.suggestions(id));
    }

    // ---------- 统一动作 ----------

    @Operation(summary = "统一审批动作（动作 + 意见 + 意见列表）")
    @PostMapping("/approvals/{id}/actions")
    public Result<Map<String, Object>> act(@PathVariable Long id,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                           @RequestBody Map<String, Object> body) {
        return Result.ok(actionService.act(id, key, body));
    }

    @Operation(summary = "通过（兼容别名，v1.2 移除）")
    @PostMapping("/employee/approvals/{id}/approve")
    public Result<Map<String, Object>> approve(@PathVariable Long id,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return Result.ok(actionService.act(id, null,
                D.map("action", "APPROVE", "opinion", D.map("content",
                        body == null ? "同意" : String.valueOf(body.getOrDefault("remark", "同意"))))));
    }

    @Operation(summary = "驳回（兼容别名，v1.2 移除；reason 必填 ≥5 字）")
    @PostMapping("/employee/approvals/{id}/reject")
    public Result<Map<String, Object>> reject(@PathVariable Long id,
                                              @RequestBody(required = false) Map<String, Object> body) {
        String reason = body == null ? null : String.valueOf(body.getOrDefault("reason", ""));
        return Result.ok(actionService.act(id, null,
                D.map("action", "REJECT", "opinion", D.map("content", reason))));
    }

    @Operation(summary = "批量审批（≤100，atomic 可选）")
    @PostMapping("/employee/approvals/batch")
    public Result<Map<String, Object>> batch(@RequestBody Map<String, Object> body) {
        boolean atomic = Boolean.parseBoolean(String.valueOf(body.getOrDefault("atomic", false)));
        return Result.ok(actionService.batch(body, atomic));
    }

    @Operation(summary = "批量审批结果（同步执行，直接回放）")
    @GetMapping("/employee/approvals/batch/{batchId}")
    public Result<Map<String, Object>> batchResult(@PathVariable String batchId) {
        return Result.ok(D.map("batchId", batchId, "status", "DONE", "results", List.of()));
    }

    // ---------- 时效与催办 ----------

    @Operation(summary = "审批时效看板")
    @GetMapping("/employee/approvals/sla")
    public Result<Map<String, Object>> sla() {
        return Result.ok(actionService.sla());
    }

    @Operation(summary = "催办（同单 4h 一次）")
    @PostMapping("/employee/approvals/{id}/urge")
    public Result<Map<String, Object>> urge(@PathVariable Long id,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return Result.ok(actionService.urge(id, body));
    }

    // ---------- 代理审批 ----------

    @Operation(summary = "代理审批列表")
    @GetMapping("/admin/approval-delegations")
    public Result<List<Map<String, Object>>> delegations(@RequestParam(required = false) Long principalId,
                                                         @RequestParam(required = false) String status) {
        return Result.ok(actionService.listDelegations(principalId, status));
    }

    @Operation(summary = "新建代理审批")
    @PostMapping("/admin/approval-delegations")
    public Result<Map<String, Object>> createDelegation(@RequestBody Map<String, Object> body) {
        return Result.ok(actionService.createDelegation(body));
    }

    @Operation(summary = "取消代理审批")
    @DeleteMapping("/admin/approval-delegations/{id}")
    public Result<Void> cancelDelegation(@PathVariable Long id) {
        actionService.cancelDelegation(id);
        return Result.ok();
    }

    // ---------- 自动审批规则 ----------

    @Operation(summary = "自动审批规则列表")
    @GetMapping("/admin/approval-rules")
    public Result<List<Map<String, Object>>> rules(@RequestParam(required = false) String keyword,
                                                   @RequestParam(required = false) Boolean enabled) {
        return Result.ok(ruleService.list(keyword, enabled));
    }

    @Operation(summary = "新建自动审批规则")
    @PostMapping("/admin/approval-rules")
    public Result<Map<String, Object>> createRule(@RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(ruleService.create(body));
    }

    @Operation(summary = "修改自动审批规则（生成新版本）")
    @PutMapping("/admin/approval-rules/{id}")
    public Result<Map<String, Object>> updateRule(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(ruleService.update(id, body));
    }

    @Operation(summary = "停用规则")
    @DeleteMapping("/admin/approval-rules/{id}")
    public Result<Void> deleteRule(@PathVariable Long id) {
        UserContext.requireRole("TENANT_ADMIN");
        ruleService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "规则试跑（历史样本回放）")
    @PostMapping("/admin/approval-rules/{id}/dry-run")
    public Result<Map<String, Object>> dryRun(@PathVariable Long id,
                                              @RequestBody(required = false) Map<String, Object> body) {
        int sample = body == null || body.get("sampleSize") == null ? 500
                : Integer.parseInt(String.valueOf(body.get("sampleSize")));
        return Result.ok(ruleService.dryRun(id, sample));
    }

    @Operation(summary = "规则命中记录")
    @GetMapping("/admin/approval-rules/{id}/hits")
    public Result<Map<String, Object>> hits(@PathVariable Long id) {
        return Result.ok(ruleService.hits(id));
    }

    // ---------- SLA 配置 ----------

    @Operation(summary = "SLA 配置查询")
    @GetMapping("/admin/approval-sla")
    public Result<Map<String, Object>> getSlaConfig() {
        String raw = cache.get("cfg:sla");
        return Result.ok(raw == null ? D.map("MANAGER", 480, "FINANCE", 240, "warningRatio", 0.8) : Map.of("raw", raw));
    }

    @Operation(summary = "SLA 配置更新")
    @PostMapping("/admin/approval-sla")
    public Result<Map<String, Object>> saveSlaConfig(@RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        cache.set("cfg:sla", com.tea.agent.common.Json.write(body), Duration.ofDays(365));
        return Result.ok(body);
    }
}