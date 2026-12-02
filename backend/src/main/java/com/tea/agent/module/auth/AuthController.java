package com.tea.agent.module.auth;

import com.tea.agent.common.D;
import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@Tag(name = "01 认证")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    public record SmsCodeReq(String phone, String scene) {
    }

    public record LoginReq(String phone, String code, String device) {
    }

    @Operation(summary = "发送验证码（Mock）")
    @PostMapping("/sms-code")
    public Result<Map<String, Object>> smsCode(@RequestBody SmsCodeReq req) {
        return Result.ok(authService.sendCode(req.phone()));
    }

    @Operation(summary = "手机号 + 验证码登录")
    @PostMapping("/login")
    public Result<Map<String, Object>> login(@RequestBody LoginReq req) {
        return Result.ok(authService.login(req.phone(), req.code(), req.device()));
    }

    @Operation(summary = "登出（token 版本失效）")
    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok();
    }

    @Operation(summary = "当前用户与权限")
    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        return Result.ok(authService.me());
    }

    @Operation(summary = "演示账号说明（无需登录）")
    @GetMapping("/demo-accounts")
    public Result<Object> demo() {
        return Result.ok(D.map(
                "login", "先 POST /api/v1/auth/sms-code 取验证码（mock 固定 123456）",
                "accounts", java.util.List.of(
                        D.map("phone", "13800000001", "role", "TENANT_ADMIN", "name", "王管理"),
                        D.map("phone", "13800000002", "role", "FINANCE", "name", "赵财务"),
                        D.map("phone", "13800000003", "role", "APPROVER", "name", "李经理"),
                        D.map("phone", "13800000004", "role", "EMPLOYEE", "name", "张三"))));
    }
}