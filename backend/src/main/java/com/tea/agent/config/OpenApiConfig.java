package com.tea.agent.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Swagger UI 的 JWT 授权入口：
 * 页面右上角 Authorize 里粘贴登录返回的 accessToken，之后所有请求自动带 Authorization: Bearer。
 */
@Configuration
public class OpenApiConfig {

    private static final String SCHEME = "bearerAuth";

    @Bean
    public OpenAPI teaOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("tea-agent · 差旅审批 + 报销 + 企业比价 Agent")
                        .version("1.1.0")
                        .description("判定不进 LLM：制度判定走规则引擎；Agent 只做抽取与解释。"
                                + "先 POST /api/v1/auth/sms-code（mock 验证码 123456）再 /auth/login 拿 token。"))
                .components(new Components().addSecuritySchemes(SCHEME,
                        new SecurityScheme()
                                .name(SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME));
    }
}