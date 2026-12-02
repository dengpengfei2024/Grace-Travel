package com.tea.agent.infra.data;

import com.fasterxml.jackson.core.type.TypeReference;
import com.tea.agent.common.Json;
import com.tea.agent.config.AppProps;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 录制回放存储：
 * - 回放：优先读 classpath:fixtures/{key}.json（随包发布），其次读 tea.data.fixture-dir
 * - 录制：写到 tea.data.fixture-dir/{key}.json
 * 用于把"真实 API 调用"变成可重复演示的资产，避免面试现场网络抖动/限流。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FixtureStore {

    private final AppProps props;
    private final ResourceLoader resourceLoader;

    private String sanitize(String key) {
        return key.replaceAll("[^a-zA-Z0-9/_-]", "_");
    }

    public <T> T load(String key, Class<T> type) {
        String k = sanitize(key);
        try {
            ClassPathResource cp = new ClassPathResource("fixtures/" + k + ".json");
            if (cp.exists()) {
                try (var in = cp.getInputStream()) {
                    return Json.read(new String(in.readAllBytes(), StandardCharsets.UTF_8), type);
                }
            }
            Path file = Paths.get(props.getData().getFixtureDir(), k + ".json");
            if (Files.exists(file)) {
                return Json.read(Files.readString(file), type);
            }
        } catch (Exception e) {
            log.warn("[fixture] 读取 {} 失败: {}", k, e.getMessage());
        }
        return null;
    }

    public void save(String key, Object value) {
        String k = sanitize(key);
        try {
            Path file = Paths.get(props.getData().getFixtureDir(), k + ".json");
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.write(value));
            log.info("[fixture] 已录制 {}", file.toAbsolutePath());
        } catch (Exception e) {
            log.warn("[fixture] 录制 {} 失败: {}", k, e.getMessage());
        }
    }

    public <T> T load(String key, TypeReference<T> type) {
        try {
            ClassPathResource cp = new ClassPathResource("fixtures/" + sanitize(key) + ".json");
            if (cp.exists()) {
                resourceLoader.getResource("classpath:fixtures/" + sanitize(key) + ".json");
                try (var in = cp.getInputStream()) {
                    return Json.MAPPER.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), type);
                }
            }
        } catch (Exception e) {
            log.warn("[fixture] 读取 {} 失败: {}", key, e.getMessage());
        }
        return null;
    }
}