package com.tea.agent.module.approval;

import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "07 意见（三端共享）")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class OpinionController {

    private final OpinionService opinionService;

    @Operation(summary = "新建意见/回复")
    @PostMapping("/opinions")
    public Result<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        String bizType = String.valueOf(body.getOrDefault("bizType", "TRIP"));
        Long bizId = Long.valueOf(String.valueOf(body.get("bizId")));
        return Result.ok(opinionService.create(bizType, bizId, null, body));
    }

    @Operation(summary = "意见列表（按可见性过滤）")
    @GetMapping("/opinions")
    public Result<List<Map<String, Object>>> list(@RequestParam String bizType,
                                                  @RequestParam Long bizId,
                                                  @RequestParam(required = false) String visibility,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        return Result.ok(opinionService.list(bizType, bizId, visibility, page, Math.min(size, 100)));
    }

    @Operation(summary = "回复链")
    @GetMapping("/opinions/{id}/thread")
    public Result<Map<String, Object>> thread(@PathVariable Long id) {
        return Result.ok(opinionService.thread(id));
    }

    @Operation(summary = "编辑意见（作者 15 分钟内）")
    @PutMapping("/opinions/{id}")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(opinionService.update(id, String.valueOf(body.get("content"))));
    }

    @Operation(summary = "删除意见（软删）")
    @DeleteMapping("/opinions/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        opinionService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "标记已读")
    @PostMapping("/opinions/{id}/read")
    public Result<Void> read(@PathVariable Long id) {
        opinionService.markRead(id);
        return Result.ok();
    }

    @Operation(summary = "未读数")
    @GetMapping("/opinions/unread-count")
    public Result<Map<String, Object>> unread(@RequestParam(required = false) String bizType,
                                              @RequestParam(required = false) Long bizId) {
        return Result.ok(opinionService.unreadCount(bizType, bizId));
    }

    // ---------- 意见模板（管理端） ----------

    @Operation(summary = "意见模板列表")
    @GetMapping("/admin/opinion-templates")
    public Result<List<Map<String, Object>>> templates(@RequestParam(required = false) String scene,
                                                       @RequestParam(required = false) String category,
                                                       @RequestParam(required = false) Boolean enabled) {
        return Result.ok(opinionService.listTemplates(scene, category, enabled));
    }

    @Operation(summary = "新建意见模板")
    @PostMapping("/admin/opinion-templates")
    public Result<Map<String, Object>> createTemplate(@RequestBody Map<String, Object> body) {
        return Result.ok(opinionService.createTemplate(body));
    }

    @Operation(summary = "修改意见模板")
    @PutMapping("/admin/opinion-templates/{id}")
    public Result<Map<String, Object>> updateTemplate(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(opinionService.updateTemplate(id, body));
    }

    @Operation(summary = "停用意见模板")
    @DeleteMapping("/admin/opinion-templates/{id}")
    public Result<Void> deleteTemplate(@PathVariable Long id) {
        opinionService.deleteTemplate(id);
        return Result.ok();
    }

    @Operation(summary = "模板变量渲染预览")
    @PostMapping("/admin/opinion-templates/{id}/preview")
    public Result<Map<String, Object>> preview(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        Map<String, Object> ctx = body != null && body.get("context") instanceof Map
                ? (Map<String, Object>) body.get("context") : Map.of();
        return Result.ok(opinionService.previewTemplate(id, ctx));
    }
}