package com.tea.agent.module.trip;

import com.tea.agent.common.PageResult;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "05 差旅申请")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;

    @Operation(summary = "创建差旅申请")
    @PostMapping("/employee/trips")
    public Result<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return Result.ok(tripService.create(body));
    }

    @Operation(summary = "我的差旅")
    @GetMapping("/employee/trips")
    public Result<PageResult<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return Result.ok(tripService.list(status, page, Math.min(size, 100)));
    }

    @Operation(summary = "差旅详情")
    @GetMapping("/employee/trips/{id}")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(tripService.detail(id));
    }

    @Operation(summary = "修改差旅（仅 DRAFT）")
    @PutMapping("/employee/trips/{id}")
    public Result<Map<String, Object>> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(tripService.update(id, body));
    }

    @Operation(summary = "提交审批（自动跑合规校验）")
    @PostMapping("/employee/trips/{id}/submit")
    public Result<Map<String, Object>> submit(@PathVariable Long id,
                                              @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return Result.ok(tripService.submit(id, key));
    }

    @Operation(summary = "取消差旅")
    @PostMapping("/employee/trips/{id}/cancel")
    public Result<Map<String, Object>> cancel(@PathVariable Long id) {
        return Result.ok(tripService.cancel(id));
    }

    @Operation(summary = "行程卡片（聚合行程/报价/合规/预算/风险）")
    @GetMapping("/employee/trips/{id}/plan-card")
    public Result<Map<String, Object>> planCard(@PathVariable Long id) {
        return Result.ok(tripService.planCard(id));
    }

    @Operation(summary = "确认行程卡片（落快照，超标需理由）")
    @PostMapping("/employee/trips/{id}/plan-card/confirm")
    public Result<Map<String, Object>> confirm(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(tripService.confirmPlanCard(id, body));
    }

    // ---------- 常用模板 ----------

    @Operation(summary = "行程模板列表")
    @GetMapping("/employee/trip-templates")
    public Result<Map<String, Object>> templates(@RequestParam(defaultValue = "MINE") String scope,
                                                 @RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return Result.ok(tripService.listTemplates(scope, page, Math.min(size, 100)));
    }

    @Operation(summary = "新建行程模板")
    @PostMapping("/employee/trip-templates")
    public Result<Map<String, Object>> createTemplate(@RequestBody Map<String, Object> body) {
        return Result.ok(tripService.createTemplate(body));
    }

    @Operation(summary = "修改行程模板")
    @PutMapping("/employee/trip-templates/{id}")
    public Result<Map<String, Object>> updateTemplate(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(tripService.updateTemplate(id, body));
    }

    @Operation(summary = "删除行程模板")
    @DeleteMapping("/employee/trip-templates/{id}")
    public Result<Void> deleteTemplate(@PathVariable Long id) {
        tripService.deleteTemplate(id);
        return Result.ok();
    }

    @Operation(summary = "一键复用模板（返回预填槽位）")
    @PostMapping("/employee/trip-templates/{id}/apply")
    public Result<Map<String, Object>> apply(@PathVariable Long id) {
        return Result.ok(tripService.applyTemplate(id));
    }

    @Operation(summary = "由历史差旅生成模板（去敏）")
    @PostMapping("/employee/trip-templates/from-trip/{tripId}")
    public Result<Map<String, Object>> fromTrip(@PathVariable Long tripId) {
        return Result.ok(tripService.templateFromTrip(tripId));
    }
}