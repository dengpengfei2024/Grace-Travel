package com.tea.agent.module.org;

import com.tea.agent.common.PageResult;
import com.tea.agent.common.Result;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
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

@Tag(name = "03.1 组织与预算")
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class OrgController {

    private final OrgService orgService;

    @Operation(summary = "员工列表")
    @GetMapping("/employees")
    public Result<PageResult<Map<String, Object>>> employees(@RequestParam(required = false) Long deptId,
                                                             @RequestParam(defaultValue = "1") int page,
                                                             @RequestParam(defaultValue = "20") int size) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(orgService.employees(deptId, page, Math.min(size, 100)));
    }

    @Operation(summary = "新增员工")
    @PostMapping("/employees")
    public Result<Map<String, Object>> createEmployee(@RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(orgService.createEmployee(body));
    }

    @Operation(summary = "更新员工")
    @PutMapping("/employees/{id}")
    public Result<Map<String, Object>> updateEmployee(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(orgService.updateEmployee(id, body));
    }

    @Operation(summary = "部门树")
    @GetMapping("/departments")
    public Result<List<Map<String, Object>>> departments() {
        return Result.ok(orgService.departments());
    }

    @Operation(summary = "新增部门")
    @PostMapping("/departments")
    public Result<Map<String, Object>> createDepartment(@RequestBody Map<String, Object> body) {
        UserContext.requireRole("TENANT_ADMIN");
        return Result.ok(orgService.createDepartment(body));
    }

    @Operation(summary = "预算列表")
    @GetMapping("/budgets")
    public Result<Map<String, Object>> budgets() {
        UserContext.requireRole("FINANCE", "TENANT_ADMIN");
        return Result.ok(orgService.budgets());
    }

    @Operation(summary = "设置预算")
    @PutMapping("/budgets/{id}")
    public Result<Map<String, Object>> updateBudget(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        UserContext.requireRole("FINANCE", "TENANT_ADMIN");
        return Result.ok(orgService.updateBudget(id, body));
    }
}