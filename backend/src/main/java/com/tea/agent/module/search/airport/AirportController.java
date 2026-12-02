package com.tea.agent.module.search.airport;

import com.tea.agent.common.D;
import com.tea.agent.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "04.1 城市与机场字典")
@RestController
@RequestMapping("/api/v1/common")
@RequiredArgsConstructor
public class AirportController {

    private final AirportDirectory airports;

    @Operation(summary = "机场/城市检索（真实静态数据集，支持城市名/三字码/机场名）")
    @GetMapping("/airports")
    public Result<Map<String, Object>> airports(@RequestParam(required = false) String keyword,
                                                @RequestParam(defaultValue = "20") int limit) {
        List<Map<String, Object>> list = airports.search(keyword, Math.min(limit, 50));
        return Result.ok(D.map("list", list, "total", list.size(), "datasetSize", airports.size()));
    }

    @Operation(summary = "城市等级与时区（差标判定用）")
    @GetMapping("/city-level")
    public Result<Map<String, Object>> cityLevel(@RequestParam String city) {
        return Result.ok(D.map("city", city,
                "iata", airports.iataOf(city),
                "cityLevel", airports.cityLevelOf(city),
                "timezone", airports.timezoneOf(city)));
    }
}