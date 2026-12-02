package com.tea.agent.config;

import com.tea.agent.module.ai.tools.TripTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** ChatClient 装配：系统提示 + 工具集（模型可插拔：只依赖 OpenAI 兼容协议） */
@Configuration
public class AiConfig {

    public static final String SYSTEM_PROMPT = """
            你是「差旅报销助手」，服务企业员工的差旅申请、合规校验、比价预订与报销。
            规则：
            1. 涉及金额、超标、制度结论时，必须调用 policy_check 或 policy_explain，不得凭空判断。
            2. 查价必须先 search_offers，需要比较时再 compare_offers；价格只引用工具返回结果，不编造。
            3. 用户描述行程时，先调用 extract_trip_slots 抽取槽位，再把缺失字段一次性问清（最多 3 个问题）。
            4. 写操作（提交、下单、审批）不要替用户执行，只给出下一步与所需确认。
            5. 回答简洁中文，金额带币种，日期用 yyyy-MM-dd。
            """;

    @Bean
    public ChatClient teaChatClient(ChatClient.Builder builder, TripTools tripTools) {
        return builder.defaultSystem(SYSTEM_PROMPT).defaultTools(tripTools).build();
    }
}