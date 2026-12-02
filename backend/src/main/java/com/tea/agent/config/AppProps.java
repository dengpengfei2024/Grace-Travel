package com.tea.agent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 项目自定义配置（tea.*） */
@Data
@Component
@ConfigurationProperties(prefix = "tea")
public class AppProps {

    private Jwt jwt = new Jwt();
    private Storage storage = new Storage();
    private Sms sms = new Sms();
    private Pay pay = new Pay();
    private Ai ai = new Ai();
    private Redis redis = new Redis();
    private Mq mq = new Mq();
    private Mongo mongo = new Mongo();
    private Limits limits = new Limits();
    private Suppliers suppliers = new Suppliers();
    private Fx fx = new Fx();
    /** 数据模式：live 真实调用 / record 录制 / replay 回放（面试演示默认 live，断网切 replay） */
    private DataConfig data = new DataConfig();
    private Providers providers = new Providers();

    @Data
    public static class Jwt {
        private String secret = "tea-agent-dev-secret-key-please-change-2026";
        private int accessTtlMinutes = 120;
        private int refreshTtlMinutes = 10080;
    }

    @Data
    public static class Storage {
        private String root = "./data";
        private String uploadDir = "./data/uploads";
    }

    @Data
    public static class Sms {
        private boolean mock = true;
        private String fixedCode = "123456";
    }

    @Data
    public static class Pay {
        private boolean mock = true;
        private String secret = "tea-pay-secret-2026";
        private int timeoutMinutes = 30;
    }

    @Data
    public static class Ai {
        private boolean enabled = true;
        private String defaultModel = "qwen-plus";
        private String extractionModel = "qwen-plus";
        private String visionModel = "qwen-vl-ocr";
        private String visionEndpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions";
        private int timeoutSeconds = 30;
    }

    @Data
    public static class Redis {
        private boolean enabled = true;
        private String keyPrefix = "tea:";
    }

    @Data
    public static class Mq {
        private boolean enabled = false;
    }

    @Data
    public static class Mongo {
        private boolean enabled = false;
    }

    @Data
    public static class Limits {
        private int agentPerMinute = 6;
        private int searchPerMinute = 60;
        private int policyCheckPerMinute = 30;
        private int extractPerMinute = 10;
    }

    @Data
    public static class Suppliers {
        private String mode = "mock";
        private int timeoutMs = 12000;
    }

    @Data
    public static class Fx {
        private boolean enabled = true;
        private String endpoint = "https://open.er-api.com/v6/latest/CNY";
    }

    @Data
    public static class DataConfig {
        /** live / record / replay */
        private String mode = "live";
        private String fixtureDir = "./data/fixtures";
    }

    @Data
    public static class Providers {
        private Amadeus amadeus = new Amadeus();
        private Duffel duffel = new Duffel();
    }

    @Data
    public static class Amadeus {
        private boolean enabled = false;
        private String apiKey = "";
        private String apiSecret = "";
        private String baseUrl = "https://test.api.amadeus.com";
        private int maxResults = 10;
    }

    @Data
    public static class Duffel {
        private boolean enabled = false;
        private String token = "";
        private String baseUrl = "https://api.duffel.com";
        private String version = "v2";
    }
}