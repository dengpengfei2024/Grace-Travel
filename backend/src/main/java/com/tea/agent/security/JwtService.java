package com.tea.agent.security;

import com.tea.agent.common.BizException;
import com.tea.agent.common.ErrorCode;
import com.tea.agent.config.AppProps;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/** JWT 签发 / 校验（payload: userId / tenantId / role / name / deptId） */
@Service
@RequiredArgsConstructor
public class JwtService {

    private final AppProps props;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(props.getJwt().getSecret().getBytes(StandardCharsets.UTF_8));
    }

    public String issue(Long userId, Long tenantId, String role, String name, String deptId) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(props.getJwt().getAccessTtlMinutes() * 60L);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claims(Map.of(
                        "tenantId", tenantId == null ? 0L : tenantId,
                        "role", role == null ? "EMPLOYEE" : role,
                        "name", name == null ? "" : name,
                        "deptId", deptId == null ? "" : deptId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key())
                .compact();
    }

    public String issueRefresh(Long userId, Long tenantId, String role, String name, String deptId) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(props.getJwt().getRefreshTtlMinutes() * 60L);
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claims(Map.of("tenantId", tenantId == null ? 0L : tenantId,
                        "role", role == null ? "EMPLOYEE" : role,
                        "name", name == null ? "" : name,
                        "deptId", deptId == null ? "" : deptId,
                        "refresh", true))
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key())
                .compact();
    }

    public UserContext.UserInfo parse(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
            return new UserContext.UserInfo(
                    Long.valueOf(c.getSubject()),
                    c.get("tenantId", Number.class) == null ? 0L : c.get("tenantId", Number.class).longValue(),
                    c.get("role", String.class),
                    c.get("name", String.class),
                    c.get("deptId", String.class));
        } catch (ExpiredJwtException e) {
            throw BizException.of(ErrorCode.TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            throw BizException.of(ErrorCode.UNAUTHORIZED, "token 无效");
        }
    }
}