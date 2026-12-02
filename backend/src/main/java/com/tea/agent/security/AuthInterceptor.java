package com.tea.agent.security;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** 解析 Authorization: Bearer &lt;JWT&gt;，写入 UserContext */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final JwtService jwtService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw BizException.of(ErrorCode.UNAUTHORIZED, "缺少 Authorization: Bearer <JWT>");
        }
        String token = auth.substring(7).trim();
        if (token.isEmpty()) {
            throw BizException.of(ErrorCode.UNAUTHORIZED, "token 为空");
        }
        UserContext.set(jwtService.parse(token));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContext.clear();
    }
}