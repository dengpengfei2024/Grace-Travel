package com.tea.agent.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** 金额工具：内部统一 BigDecimal(2)，对外字符串 */
public final class Money {

    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private Money() {
    }

    public static BigDecimal of(String v) {
        if (v == null || v.isBlank()) {
            return ZERO;
        }
        try {
            return new BigDecimal(v.trim()).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw BizException.param("金额格式不正确: " + v);
        }
    }

    public static BigDecimal of(BigDecimal v) {
        return v == null ? ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }

    public static String str(BigDecimal v) {
        return of(v).toPlainString();
    }

    public static BigDecimal add(BigDecimal a, BigDecimal b) {
        return of(of(a).add(of(b)));
    }

    public static BigDecimal sub(BigDecimal a, BigDecimal b) {
        return of(of(a).subtract(of(b)));
    }

    public static BigDecimal mul(BigDecimal a, BigDecimal b) {
        return of(of(a).multiply(of(b)));
    }

    public static boolean gt(BigDecimal a, BigDecimal b) {
        return of(a).compareTo(of(b)) > 0;
    }

    public static boolean gte(BigDecimal a, BigDecimal b) {
        return of(a).compareTo(of(b)) >= 0;
    }

    public static boolean isPositive(BigDecimal a) {
        return of(a).signum() > 0;
    }

    public static boolean eq(BigDecimal a, BigDecimal b) {
        return of(a).compareTo(of(b)) == 0;
    }

    public static String nvl(String v, String def) {
        return Objects.requireNonNullElse(v, def);
    }
}