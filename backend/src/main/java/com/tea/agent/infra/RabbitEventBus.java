package com.tea.agent.infra;

import com.tea.agent.common.Json;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Service;

import java.util.Map;

/** RabbitMQ 事件总线（tea.mq.enabled=true）：topic 交换机 + 单队列 + 死信 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "tea.mq.enabled", havingValue = "true")
class RabbitEventBus implements EventBus {

    private final RabbitTemplate rabbitTemplate;

    @Override
    public void publish(String type, Map<String, Object> payload) {
        rabbitTemplate.convertAndSend(MqConfig.EXCHANGE, type, Json.write(payload));
    }
}

@Slf4j
@Configuration
@ConditionalOnProperty(name = "tea.mq.enabled", havingValue = "true")
class MqConfig {

    public static final String EXCHANGE = "tea.events";
    public static final String QUEUE = "tea.events.queue";
    public static final String DLX = "tea.events.dlx";
    public static final String DLQ = "tea.events.dlq";

    @Bean
    public TopicExchange teaExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange teaDlx() {
        return new TopicExchange(DLX, true, false);
    }

    @Bean
    public Queue teaEventQueue() {
        return QueueBuilder.durable(QUEUE)
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("dead")
                .build();
    }

    @Bean
    public Queue teaDeadQueue() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public Binding teaBinding(Queue teaEventQueue, TopicExchange teaExchange) {
        return BindingBuilder.bind(teaEventQueue).to(teaExchange).with("#");
    }

    @Bean
    public Binding teaDlqBinding(Queue teaDeadQueue, TopicExchange teaDlx) {
        return BindingBuilder.bind(teaDeadQueue).to(teaDlx).with("dead");
    }
}