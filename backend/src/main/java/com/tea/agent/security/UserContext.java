package com.tea.agent.security;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;

import java.util.Arrays;

/** 请求上下文（JWT → UserInfo），线程内传递 */
public final class UserContext {

    public record UserInfo(Long userId, Long tenantId, String role, String name, String deptId) {
        public boolean isAdmin() {
            return "TENANT_ADMIN".equals(role) || "PLATFORM_ADMIN".equals(role);
        }

        public boolean isFinance() {
            return "FINANCE".equals(role) || isAdmin();
        }

        public boolean isApprover() {
            return "APPROVER".equals(role) || isAdmin();
        }
    }

    private static final ThreadLocal<UserInfo> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(UserInfo u) {
        HOLDER.set(u);
    }

    public static void clear() {
        HOLDER.remove();
    }

    public static UserInfo get() {
        UserInfo u = HOLDER.get();
        if (u == null) {
            throw BizException.of(ErrorCode.UNAUTHORIZED);
        }
        return u;
    }

    public static UserInfo getOrNull() {
        return HOLDER.get();
    }

    public static Long userId() {
        return get().userId();
    }

    public static Long tenantId() {
        return get().tenantId();
    }

    public static String role() {
        return get().role();
    }

    public static void requireRole(String... roles) {
        String r = get().role();
        boolean ok = Arrays.asList(roles).contains(r) || "PLATFORM_ADMIN".equals(r);
        if (!ok) {
            throw BizException.of(ErrorCode.FORBIDDEN, "需要角色：" + String.join("/", roles));
        }
    }
}