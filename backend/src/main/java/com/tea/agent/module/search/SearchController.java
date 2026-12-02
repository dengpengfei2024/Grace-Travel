package com.tea.agent.module.search;

import com.tea.agent.common.Result;
import com.tea.agent.config.AppProps;
import com.tea.agent.infra.IdempotencyService;
import com.tea.agent.infra.RateLimiter;
import com.tea.agent.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "04 搜索与比价")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;
    private final RateLimiter rateLimiter;
    private final IdempotencyService idem;
    private final AppProps props;

    private void limit() {
        rateLimiter.check("search", UserContext.tenantId(), props.getLimits().getSearchPerMinute());
    }

    @Operation(summary = "航班搜索（多供应商并行 + 超时降级）")
    @PostMapping("/search/flights")
    public Result<Map<String, Object>> flights(@RequestBody Map<String, Object> body) {
        limit();
        return Result.ok(searchService.search("FLIGHT", body));
    }

    @Operation(summary = "酒店搜索")
    @PostMapping("/search/hotels")
    public Result<Map<String, Object>> hotels(@RequestBody Map<String, Object> body) {
        limit();
        return Result.ok(searchService.search("HOTEL", body));
    }

    @Operation(summary = "用车搜索")
    @PostMapping("/search/cars")
    public Result<Map<String, Object>> cars(@RequestBody Map<String, Object> body) {
        limit();
        return Result.ok(searchService.search("CAR", body));
    }

    @Operation(summary = "搜索结果（含供应商超时状态）")
    @GetMapping("/search/{searchId}")
    public Result<Map<String, Object>> result(@PathVariable String searchId) {
        return Result.ok(searchService.getSearch(searchId));
    }

    @Operation(summary = "多供应商比价（归一化）")
    @PostMapping("/search/{searchId}/compare")
    public Result<Map<String, Object>> compare(@PathVariable String searchId,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return Result.ok(searchService.compare(searchId, body == null ? Map.of() : body));
    }

    @Operation(summary = "报价快照")
    @GetMapping("/quotes/{quoteId}")
    public Result<Map<String, Object>> quote(@PathVariable String quoteId) {
        return Result.ok(searchService.offerById(quoteId));
    }

    @Operation(summary = "二次校验（下单前必调，幂等）")
    @PostMapping("/quotes/{quoteId}/verify")
    public Result<Map<String, Object>> verify(@PathVariable String quoteId,
                                              @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Map<String, Object> result = idem.run("quote-verify:" + quoteId, key, Map.class,
                () -> searchService.verify(quoteId));
        return Result.ok(result);
    }
}