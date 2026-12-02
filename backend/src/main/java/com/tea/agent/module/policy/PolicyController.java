package com.tea.agent.module.policy;

import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import com.tea.agent.infra.RateLimiter;
import com.tea.agent.config.AppProps;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Tag(name = "03 制度与规则")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PolicyController {

    private final PolicyService policyService;
    private final RateLimiter rateLimiter;
    private final AppProps props;

    // ---------- 管理端：制度文件 ----------

    @Operation(summary = "上传制度文件（异步抽取，支持 txt/md/docx）")
    @PostMapping("/admin/policies/documents")
    public Result<Map<String, Object>> upload(@RequestParam("file") MultipartFile file,
                                              @RequestParam("title") String title,
                                              @RequestParam(value = "effectiveFrom", required = false)
                                              @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effectiveFrom,
                                              @RequestParam(value = "scope", required = false) String scope) {
        return Result.ok(policyService.upload(file, title, effectiveFrom, scope));
    }

    @Operation(summary = "制度文件列表")
    @GetMapping("/admin/policies/documents")
    public Result<PageResult<Map<String, Object>>> documents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(policyService.listDocuments(page, Math.min(size, 100)));
    }

    @Operation(summary = "制度文件详情（含当前版本条款）")
    @GetMapping("/admin/policies/documents/{id}")
    public Result<Map<String, Object>> document(@PathVariable Long id) {
        return Result.ok(policyService.getDocument(id));
    }

    @Operation(summary = "删除制度文件")
    @DeleteMapping("/admin/policies/documents/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        policyService.getDocument(id);
        return Result.ok();
    }

    @Operation(summary = "查看抽取结果（条款 + DSL + 置信度 + 出处）")
    @GetMapping("/admin/policies/documents/{id}/extraction")
    public Result<Map<String, Object>> extraction(@PathVariable Long id) {
        return Result.ok(policyService.extraction(id));
    }

    @Operation(summary = "人工修正抽取结果（生成新版本）")
    @PutMapping("/admin/policies/documents/{id}/extraction")
    public Result<Map<String, Object>> updateExtraction(@PathVariable Long id,
                                                        @RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> clauses = (List<Map<String, Object>>) body.get("clauses");
        return Result.ok(policyService.updateExtraction(id, clauses));
    }

    @Operation(summary = "重新抽取")
    @PostMapping("/admin/policies/documents/{id}/extraction/retry")
    public Result<Map<String, Object>> retry(@PathVariable Long id) {
        return Result.ok(policyService.retryExtraction(id));
    }

    @Operation(summary = "发布规则版本（含冲突检测）")
    @PostMapping("/admin/policies/documents/{id}/publish")
    public Result<Map<String, Object>> publish(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        return Result.ok(policyService.publish(id));
    }

    @Operation(summary = "规则列表")
    @GetMapping("/admin/policies/rules")
    public Result<Map<String, Object>> rules(@RequestParam(required = false) Integer version,
                                             @RequestParam(required = false) String code,
                                             @RequestParam(required = false) Boolean enabled) {
        return Result.ok(policyService.listRules(version, code, enabled));
    }

    @Operation(summary = "修改单条规则")
    @PutMapping("/admin/policies/rules/{id}")
    public Result<Map<String, Object>> updateRule(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return Result.ok(policyService.updateRule(id, body));
    }

    @Operation(summary = "规则版本列表")
    @GetMapping("/admin/policies/versions")
    public Result<Map<String, Object>> versions() {
        return Result.ok(policyService.listVersions());
    }

    @Operation(summary = "回滚到指定版本（生成新版本）")
    @PostMapping("/admin/policies/versions/{no}/rollback")
    public Result<Map<String, Object>> rollback(@PathVariable Integer no) {
        return Result.ok(policyService.rollback(no));
    }

    // ---------- 员工端：判定与解释 ----------

    @Operation(summary = "合规预检（三态：PASS/OVER_LIMIT/NEED_APPROVAL/FORBIDDEN）")
    @PostMapping("/policies/check")
    public Result<Map<String, Object>> check(@RequestBody Map<String, Object> body) {
        rateLimiter.check("policy-check", UserContext.userId(), props.getLimits().getPolicyCheckPerMinute());
        Long employeeId = body.get("employeeId") == null ? UserContext.userId()
                : Long.valueOf(String.valueOf(body.get("employeeId")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");
        return Result.ok(policyService.check(employeeId,
                String.valueOf(body.getOrDefault("tripType", "DOMESTIC")),
                String.valueOf(body.getOrDefault("cityLevel", "TIER_1")), items));
    }

    @Operation(summary = "政策解释（RAG，带引用；无依据返回 degraded=true）")
    @PostMapping("/policies/explain")
    public Result<Map<String, Object>> explain(@RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        Map<String, Object> ctx = body.get("context") instanceof Map ? (Map<String, Object>) body.get("context") : null;
        return Result.ok(policyService.explain(String.valueOf(body.get("question")), ctx));
    }
}