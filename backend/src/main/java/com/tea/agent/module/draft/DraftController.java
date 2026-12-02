package com.tea.agent.module.draft;

import com.tea.agent.common.Result;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.RateLimiter;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "05.1 双模入口与草稿")
@RestController
@RequestMapping("/api/v1/employee")
@RequiredArgsConstructor
public class DraftController {

    private final DraftService draftService;
    private final RateLimiter rateLimiter;
    private final AppProps props;

    @Operation(summary = "表单定义（快捷表单分步 schema）")
    @GetMapping("/forms/{scene}")
    public Result<Map<String, Object>> form(@PathVariable String scene) {
        return Result.ok(draftService.form(scene));
    }

    @Operation(summary = "创建草稿（双模同源）")
    @PostMapping("/drafts")
    public Result<Map<String, Object>> create(@RequestBody(required = false) Map<String, Object> body) {
        String scene = body == null ? "TRIP_APPLY" : String.valueOf(body.getOrDefault("scene", "TRIP_APPLY"));
        String mode = body == null ? "FORM" : String.valueOf(body.getOrDefault("mode", "FORM"));
        Long templateId = body == null || body.get("templateId") == null ? null
                : Long.valueOf(String.valueOf(body.get("templateId")));
        Long tripId = body == null || body.get("tripId") == null ? null
                : Long.valueOf(String.valueOf(body.get("tripId")));
        return Result.ok(draftService.create(scene, mode, templateId, tripId));
    }

    @Operation(summary = "草稿详情（槽位态）")
    @GetMapping("/drafts/{id}")
    public Result<Map<String, Object>> get(@PathVariable Long id) {
        return Result.ok(draftService.get(id));
    }

    @Operation(summary = "表单逐字段写入（CAS）")
    @PatchMapping("/drafts/{id}/slots")
    public Result<Map<String, Object>> patch(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Integer version = body.get("expectedVersion") == null ? null
                : Integer.valueOf(String.valueOf(body.get("expectedVersion")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> slots = (List<Map<String, Object>>) body.get("slots");
        @SuppressWarnings("unchecked")
        List<String> remove = (List<String>) body.get("removeKeys");
        return Result.ok(draftService.patchSlots(id, version, slots, remove));
    }

    @Operation(summary = "自然语言抽取槽位（带置信度）")
    @PostMapping("/drafts/{id}/extract")
    public Result<Map<String, Object>> extract(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        rateLimiter.check("draft-extract", UserContext.userId(), props.getLimits().getExtractPerMinute());
        return Result.ok(draftService.extract(id, String.valueOf(body.get("text")),
                body.get("mergeStrategy") == null ? "FILL_ONLY" : String.valueOf(body.get("mergeStrategy"))));
    }

    @Operation(summary = "提交为差旅/报销（幂等）")
    @PostMapping("/drafts/{id}/commit")
    public Result<Map<String, Object>> commit(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        Integer version = body == null || body.get("expectedVersion") == null ? null
                : Integer.valueOf(String.valueOf(body.get("expectedVersion")));
        String target = body == null ? "TRIP" : String.valueOf(body.getOrDefault("target", "TRIP"));
        boolean confirmLow = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("confirmLowConfidence", false)));
        return Result.ok(draftService.commit(id, version, target, confirmLow));
    }

    @Operation(summary = "丢弃草稿")
    @DeleteMapping("/drafts/{id}")
    public Result<Void> discard(@PathVariable Long id) {
        draftService.discard(id);
        return Result.ok();
    }
}