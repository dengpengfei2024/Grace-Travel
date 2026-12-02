package com.tea.agent.module.search.airport;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 机场/城市目录：启动时加载 classpath:data/airports.csv（静态真实数据，来自公开机场数据集）。
 * 作用：城市名 ↔ IATA 三字码、城市等级（TIER_1/TIER_2/OTHER/INTL）、时区。
 * 替换掉了原先散落在 TripService/DraftService 里的硬编码城市列表。
 */
@Slf4j
@Component
public class AirportDirectory {

    public record Airport(String iata, String name, String city, String cityLevel,
                          String country, String timezone, double lat, double lon) {
    }

    private final Map<String, Airport> byIata = new ConcurrentHashMap<>();
    private final Map<String, Airport> byCity = new ConcurrentHashMap<>();

    @PostConstruct
    public void load() {
        ClassPathResource res = new ClassPathResource("data/airports.csv");
        if (!res.exists()) {
            log.warn("[airport] data/airports.csv 不存在，城市字典为空");
            return;
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(res.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null) {
                if (header) {
                    header = false;
                    continue;
                }
                String[] p = line.split(",", -1);
                if (p.length < 8 || p[0].isBlank()) {
                    continue;
                }
                try {
                    Airport a = new Airport(p[0].trim(), p[1].trim(), p[2].trim(), p[3].trim(),
                            p[4].trim(), p[5].trim(), Double.parseDouble(p[6].trim()), Double.parseDouble(p[7].trim()));
                    byIata.put(a.iata().toUpperCase(Locale.ROOT), a);
                    byCity.putIfAbsent(a.city(), a);
                } catch (NumberFormatException ignored) {
                    // 跳过异常行
                }
            }
            log.info("[airport] 已加载 {} 个机场 / {} 个城市", byIata.size(), byCity.size());
        } catch (Exception e) {
            log.warn("[airport] 加载失败: {}", e.getMessage());
        }
    }

    public Optional<Airport> iata(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(byIata.get(code.toUpperCase(Locale.ROOT)));
    }

    public Optional<Airport> city(String city) {
        if (city == null) {
            return Optional.empty();
        }
        Airport a = byCity.get(city);
        return a == null ? Optional.empty() : Optional.of(a);
    }

    /** 城市名或三字码 → IATA；未知返回原值（让上游给出可读错误） */
    public String iataOf(String cityOrIata) {
        if (cityOrIata == null) {
            return "";
        }
        Optional<Airport> a = iata(cityOrIata);
        if (a.isPresent()) {
            return a.get().iata();
        }
        return city(cityOrIata).map(Airport::iata).orElse(cityOrIata);
    }

    public String cityLevelOf(String cityOrIata) {
        Optional<Airport> a = iata(cityOrIata).or(() -> city(cityOrIata));
        return a.map(Airport::cityLevel).orElse("OTHER");
    }

    public String timezoneOf(String cityOrIata) {
        Optional<Airport> a = iata(cityOrIata).or(() -> city(cityOrIata));
        return a.map(Airport::timezone).orElse("Asia/Shanghai");
    }

    public List<Map<String, Object>> search(String keyword, int limit) {
        String kw = keyword == null ? "" : keyword.trim().toUpperCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Airport a : byIata.values()) {
            if (kw.isEmpty() || a.iata().contains(kw) || a.city().contains(keyword)
                    || a.name().toUpperCase(Locale.ROOT).contains(kw)) {
                out.add(view(a));
            }
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    public Map<String, Object> view(Airport a) {
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("iata", a.iata());
        m.put("name", a.name());
        m.put("city", a.city());
        m.put("cityLevel", a.cityLevel());
        m.put("country", a.country());
        m.put("timezone", a.timezone());
        return m;
    }

    public int size() {
        return byIata.size();
    }

    /** 全部城市名（用于自然语言城市识别，替代硬编码列表） */
    public java.util.Set<String> cities() {
        return byCity.keySet();
    }
}