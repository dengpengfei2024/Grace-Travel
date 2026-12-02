package com.tea.agent.module.mcp;

import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP Server 工具注册：把 TeaMcpTools 暴露给 MCP 端点。
 * 依赖 spring-ai-starter-mcp-server-webmvc，端点为 /mcp（协议由 spring.ai.mcp.server.protocol 决定）。
 */
@Configuration
public class McpServerConfig {

    @Bean
    public ToolCallbackProvider teaMcpToolCallbacks(TeaMcpTools tools) {
        return MethodToolCallbackProvider.builder().toolObjects(tools).build();
    }
}