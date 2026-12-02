package com.tea.agent.module.ops;

import com.tea.agent.common.D;
import com.tea.agent.common.Result;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.data.DataGateway;
import com.tea.agent.module.booking.duffel.DuffelClient;
import com.tea.agent.module.search.amadeus.AmadeusClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 供应商连通性自检：不跑全链路，只做一次最小请求，确认 token / 网络 / 数据模式是否就绪。
 * 面试演示前先调一次，避免"讲到一半发现 key 失效"。
 */
@Slf4j
@Tag(name = "11.2 供应商连通性自检")
@RestController
@RequestMapping("/api/v1/ops/providers")
@RequiredArgsConstructor
public class ProviderController {

    private final AppProps props;
    private final DataGateway dataGateway;
    private final DuffelClient duffelClient;
    private final AmadeusClient amadeusClient;

    @Operation(summary = "供应商配置总览（不含密钥明文）")
    @GetMapping
    public Result<Map<String, Object>> status() {
        return Result.ok(D.map(
                "dataMode", dataGateway.mode(),
                "duffel", D.map(
                        "enabled", props.getProviders().getDuffel().isEnabled(),
                        "configured", duffelClient.configured(),
                        "tokenPrefix", mask(props.getProviders().getDuffel().getToken()),
                        "baseUrl", props.getProviders().getDuffel().getBaseUrl()),
                "amadeus", D.map(
                        "enabled", props.getProviders().getAmadeus().isEnabled(),
                        "configured", amadeusClient.configured(),
                        "note", "Amadeus 已暂停自助注册，默认关闭"),
                "fx", D.map("enabled", props.getFx().isEnabled(), "endpoint", props.getFx().getEndpoint())));
    }

    @Operation(summary = "Duffel 连通性探测（一次最小 offer 请求）")
    @PostMapping("/duffel/probe")
    public Result<Map<String, Object>> probeDuffel(
            @RequestParam(defaultValue = "PEK") String from,
            @RequestParam(defaultValue = "HKG") String to) {
        if (!duffelClient.configured()) {
            return Result.ok(D.map("ok", false, "reason", "未配置 token（环境变量 Duffel_Test_Key）"));
        }
        String date = LocalDate.now().plusDays(30).toString();
        try {
            Map<String, Object> raw = duffelClient.requestOffers(from, to, date);
            int offers = 0;
            String sampleCurrency = null;
            if (raw != null && raw.get("data") instanceof Map<?, ?> data
                    && data.get("offers") instanceof java.util.List<?> list) {
                offers = list.size();
                if (!list.isEmpty() && list.get(0) instanceof Map<?, ?> o) {
                    sampleCurrency = String.valueOf(o.get("total_currency"));
                }
            }
            return Result.ok(D.map("ok", offers > 0, "offers", offers,
                    "currency", sampleCurrency, "route", from + "-" + to, "date", date,
                    "dataMode", dataGateway.mode()));
        } catch (Exception e) {
            log.warn("[probe] duffel 探测失败: {}", e.getMessage());
            return Result.ok(D.map("ok", false, "reason", e.getMessage(), "route", from + "-" + to, "date", date));
        }
    }

    @Operation(summary = "Amadeus 连通性探测（当前默认关闭）")
    @PostMapping("/amadeus/probe")
    public Result<Map<String, Object>> probeAmadeus() {
        if (!amadeusClient.configured()) {
            return Result.ok(D.map("ok", false,
                    "reason", "Amadeus 未启用（官方暂停自助注册，如已有生产凭证可开启 tea.providers.amadeus.enabled）"));
        }
        try {
            var options = amadeusClient.searchFlights("PEK", "NRT", LocalDate.now().plusDays(30).toString());
            return Result.ok(D.map("ok", !options.isEmpty(), "offers", options.size()));
        } catch (Exception e) {
            return Result.ok(D.map("ok", false, "reason", e.getMessage()));
        }
    }

    private String mask(String token) {
        if (token == null || token.isBlank()) {
            return "";
        }
        return token.length() <= 14 ? "***" : token.substring(0, 12) + "..." + token.substring(token.length() - 4);
    }
}