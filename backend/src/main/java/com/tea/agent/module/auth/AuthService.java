package com.tea.agent.module.auth;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.config.AppProps;
import com.tea.agent.entity.Employee;
import com.tea.agent.infra.CacheOps;
import com.tea.agent.mapper.EmployeeMapper;
import com.tea.agent.security.JwtService;
import com.tea.agent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;

/**
 * 认证：短信验证码（Mock，不接真实通道）+ JWT。
 * 验证码存 Redis 5 分钟，同手机号 60 秒限频；dev 环境响应体回显验证码，方便面试演示。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final String SMS_KEY = "auth:sms:";
    private static final String SMS_LIMIT_KEY = "auth:sms:rate:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CacheOps cache;
    private final EmployeeMapper employeeMapper;
    private final JwtService jwtService;
    private final AppProps props;

    public LinkedHashMap<String, Object> sendCode(String phone) {
        if (phone == null || !phone.matches("^1\\d{10}$")) {
            throw BizException.param("手机号格式不正确");
        }
        if (!cache.setIfAbsent(SMS_LIMIT_KEY + phone, "1", Duration.ofSeconds(60))) {
            throw BizException.of(ErrorCode.TOO_FREQUENT, "60 秒内只能发送一次验证码");
        }
        String code = props.getSms().isMock()
                ? props.getSms().getFixedCode()
                : String.format("%06d", RANDOM.nextInt(1_000_000));
        cache.set(SMS_KEY + phone, code, Duration.ofMinutes(5));
        log.info("[sms][mock={}] phone={} code={}", props.getSms().isMock(), phone, code);

        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("expireIn", 300);
        data.put("retryAfter", 60);
        if (props.getSms().isMock()) {
            data.put("mockCode", code);
        }
        return data;
    }

    public LinkedHashMap<String, Object> login(String phone, String code, String device) {
        String expect = cache.get(SMS_KEY + phone);
        if (expect == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "验证码已过期，请重新获取");
        }
        if (!expect.equals(code)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "验证码错误");
        }
        cache.delete(SMS_KEY + phone);

        Employee emp = employeeMapper.selectOne(Wrappers.<Employee>lambdaQuery().eq(Employee::getPhone, phone));
        if (emp == null) {
            emp = new Employee();
            emp.setTenantId(1L);
            emp.setName("员工" + phone.substring(7));
            emp.setPhone(phone);
            emp.setRole("EMPLOYEE");
            emp.setLevel("P5");
            emp.setStatus(1);
            employeeMapper.insert(emp);
            log.info("[auth] 自动创建演示员工 id={} phone={}", emp.getId(), phone);
        }
        if (emp.getStatus() != null && emp.getStatus() == 0) {
            throw BizException.of(ErrorCode.FORBIDDEN, "账号已停用");
        }

        String access = jwtService.issue(emp.getId(), emp.getTenantId(), emp.getRole(), emp.getName(),
                emp.getDeptId() == null ? "" : String.valueOf(emp.getDeptId()));
        String refresh = jwtService.issueRefresh(emp.getId(), emp.getTenantId(), emp.getRole(), emp.getName(),
                emp.getDeptId() == null ? "" : String.valueOf(emp.getDeptId()));

        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        data.put("accessToken", access);
        data.put("refreshToken", refresh);
        data.put("expiresIn", props.getJwt().getAccessTtlMinutes() * 60);
        data.put("user", userView(emp));
        return data;
    }

    public void logout() {
        Long userId = UserContext.userId();
        cache.increment("auth:token:ver:" + userId, Duration.ofDays(7));
    }

    public LinkedHashMap<String, Object> me() {
        Employee emp = employeeMapper.selectById(UserContext.userId());
        if (emp == null) {
            throw BizException.of(ErrorCode.UNAUTHORIZED);
        }
        LinkedHashMap<String, Object> data = userView(emp);
        data.put("permissions", switch (emp.getRole()) {
            case "TENANT_ADMIN" -> java.util.List.of("*");
            case "FINANCE" -> java.util.List.of("expense:approve", "invoice:issue", "supplement:create", "policy:read");
            case "APPROVER" -> java.util.List.of("approval:act", "policy:read", "trip:read");
            default -> java.util.List.of("trip:create", "expense:create", "opinion:create");
        });
        return data;
    }

    private LinkedHashMap<String, Object> userView(Employee e) {
        LinkedHashMap<String, Object> u = new LinkedHashMap<>();
        u.put("id", e.getId());
        u.put("name", e.getName());
        u.put("phone", e.getPhone());
        u.put("role", e.getRole());
        u.put("level", e.getLevel());
        u.put("deptId", e.getDeptId());
        u.put("tenantId", e.getTenantId());
        return u;
    }

    public LocalDateTime now() {
        return LocalDateTime.now();
    }
}