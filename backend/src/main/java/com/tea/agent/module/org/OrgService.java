package com.tea.agent.module.org;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tea.agent.common.BizException;
import com.tea.agent.common.D;
import com.tea.agent.common.Money;
import com.tea.agent.common.PageResult;
import com.tea.agent.entity.Department;
import com.tea.agent.entity.Employee;
import com.tea.agent.mapper.DepartmentMapper;
import com.tea.agent.mapper.EmployeeMapper;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** 组织与预算（管理端） */
@Service
@RequiredArgsConstructor
public class OrgService {

    private final EmployeeMapper employeeMapper;
    private final DepartmentMapper departmentMapper;

    public PageResult<Map<String, Object>> employees(Long deptId, int page, int size) {
        var p = employeeMapper.selectPage(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size),
                Wrappers.<Employee>lambdaQuery()
                        .eq(deptId != null, Employee::getDeptId, deptId)
                        .orderByAsc(Employee::getId));
        return PageResult.of(p.getRecords().stream().map(this::view).toList(), p.getTotal(), page, size);
    }

    public Map<String, Object> createEmployee(Map<String, Object> body) {
        Employee e = new Employee();
        e.setTenantId(UserContext.tenantId());
        e.setName(String.valueOf(body.get("name")));
        e.setPhone(String.valueOf(body.get("phone")));
        e.setDeptId(body.get("deptId") == null ? null : Long.valueOf(String.valueOf(body.get("deptId"))));
        e.setLevel(String.valueOf(body.getOrDefault("level", "P5")));
        e.setRole(String.valueOf(body.getOrDefault("role", "EMPLOYEE")));
        e.setStatus(1);
        employeeMapper.insert(e);
        return view(e);
    }

    public Map<String, Object> updateEmployee(Long id, Map<String, Object> body) {
        Employee e = employeeMapper.selectById(id);
        if (e == null) {
            throw BizException.param("员工不存在");
        }
        if (body.get("deptId") != null) {
            e.setDeptId(Long.valueOf(String.valueOf(body.get("deptId"))));
        }
        if (body.get("level") != null) {
            e.setLevel(String.valueOf(body.get("level")));
        }
        if (body.get("role") != null) {
            e.setRole(String.valueOf(body.get("role")));
        }
        if (body.get("status") != null) {
            e.setStatus(Integer.parseInt(String.valueOf(body.get("status"))));
        }
        employeeMapper.updateById(e);
        return view(e);
    }

    public List<Map<String, Object>> departments() {
        return departmentMapper.selectList(Wrappers.<Department>lambdaQuery().orderByAsc(Department::getId))
                .stream().map(d -> D.map("deptId", d.getId(), "name", d.getName(),
                        "parentId", d.getParentId(),
                        "budgetAmount", d.getBudgetAmount(), "budgetUsed", d.getBudgetUsed(),
                        "period", d.getPeriod())).toList();
    }

    public Map<String, Object> createDepartment(Map<String, Object> body) {
        Department d = new Department();
        d.setTenantId(UserContext.tenantId());
        d.setName(String.valueOf(body.get("name")));
        d.setParentId(body.get("parentId") == null ? null : Long.valueOf(String.valueOf(body.get("parentId"))));
        d.setBudgetAmount(Money.of(String.valueOf(body.getOrDefault("budgetAmount", "0"))));
        d.setBudgetUsed(Money.ZERO);
        d.setPeriod(String.valueOf(body.getOrDefault("period", "2026")));
        departmentMapper.insert(d);
        return D.map("deptId", d.getId(), "name", d.getName());
    }

    public Map<String, Object> budgets() {
        return D.map("list", departments());
    }

    public Map<String, Object> updateBudget(Long id, Map<String, Object> body) {
        Department d = departmentMapper.selectById(id);
        if (d == null) {
            throw BizException.param("部门不存在");
        }
        if (body.get("budgetAmount") != null) {
            d.setBudgetAmount(Money.of(String.valueOf(body.get("budgetAmount"))));
        }
        if (body.get("period") != null) {
            d.setPeriod(String.valueOf(body.get("period")));
        }
        departmentMapper.updateById(d);
        return D.map("deptId", d.getId(), "budgetAmount", d.getBudgetAmount(), "period", d.getPeriod());
    }

    private Map<String, Object> view(Employee e) {
        return D.map("employeeId", e.getId(), "name", e.getName(), "phone", e.getPhone(),
                "deptId", e.getDeptId(), "level", e.getLevel(), "role", e.getRole(), "status", e.getStatus());
    }
}