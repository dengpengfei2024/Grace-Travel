package com.tea.agent.module.ai.tools;

import com.tea.agent.common.D;
import com.tea.agent.common.Json;
import com.tea.agent.common.Money;
import com.tea.agent.module.ai.FxRateService;
import com.tea.agent.module.approval.ApprovalFlowService;
import com.tea.agent.module.draft.DraftService;
import com.tea.agent.module.policy.PolicyService;
import com.tea.agent.module.search.SearchService;
import com.tea.agent.module.trip.TripService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Agent 工具集：只暴露"读"能力给模型；写操作（下单/审批/提交）仍由确定性接口完成。
 * 工具返回 JSON 字符串，便于模型理解与前端展示工具调用轨迹。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TripTools {

    private final PolicyService policyService;
    private final SearchService searchService;
    private final TripService tripService;
    private final ApprovalFlowService approvalFlow;
    private final DraftService draftService;
    private final FxRateService fxRateService;

    @Tool(name = "policy_check", description = "校验某城市场景下的费用是否合规（返回 PASS/OVER_LIMIT/NEED_APPROVAL/FORBIDDEN + 超标明细 + 制度原文引用）")
    public String policyCheck(@ToolParam(description = "城市等级：TIER_1/TIER_2/OTHER") String cityLevel,
                              @ToolParam(description = "费用类别：HOTEL/AIRFARE/MEAL/TRANSPORT") String category,
                              @ToolParam(description = "金额，如 800.00") String amount) {
        Map<String, Object> result = policyService.check(null, "DOMESTIC",
                cityLevel == null ? "TIER_1" : cityLevel,
                List.of(D.map("category", category, "amount", amount, "currency", "CNY")));
        return Json.write(result);
    }

    @Tool(name = "policy_explain", description = "用自然语言解释公司差旅制度，答案带原文引用；找不到依据会返回 degraded=true")
    public String policyExplain(@ToolParam(description = "员工的问题，如：上海住宿标准是多少") String question) {
        return Json.write(policyService.explain(question, Map.of()));
    }

    @Tool(name = "search_offers", description = "搜索航班/酒店/用车报价（多供应商并行，可能个别供应商超时降级）")
    public String searchOffers(@ToolParam(description = "产品类型：FLIGHT/HOTEL/CAR") String productType,
                               @ToolParam(description = "出发城市或城市名") String from,
                               @ToolParam(description = "到达城市") String to,
                               @ToolParam(description = "日期 yyyy-MM-dd") String date) {
        Map<String, Object> query = D.map("from", from, "to", to, "date", date, "city", to);
        return Json.write(searchService.search(productType == null ? "FLIGHT" : productType, query));
    }

    @Tool(name = "compare_offers", description = "对一次搜索结果做多供应商归一化比价（含税/行李/退改折算），返回可比价与推荐项")
    public String compareOffers(@ToolParam(description = "search_offers 返回的 searchId") String searchId) {
        return Json.write(searchService.compare(searchId, Map.of()));
    }

    @Tool(name = "get_quote", description = "查询报价快照（下单前价格与退改规则）")
    public String getQuote(@ToolParam(description = "quoteId") String quoteId) {
        return Json.write(searchService.offerById(quoteId));
    }

    @Tool(name = "list_my_trips", description = "列出当前员工最近的差旅申请及状态")
    public String listMyTrips() {
        return Json.write(tripService.list(null, 1, 10));
    }

    @Tool(name = "my_pending_approvals", description = "列出我当前待处理的审批（审批人使用）")
    public String myPendingApprovals() {
        return Json.write(approvalFlow.pendingOf(com.tea.agent.security.UserContext.userId())
                .stream().map(approvalFlow::itemView).toList());
    }

    @Tool(name = "extract_trip_slots", description = "把一句话（如：下周去上海出差三天，预算3000）抽取为结构化差旅槽位，返回草稿与缺失字段")
    public String extractTripSlots(@ToolParam(description = "用户原话") String text) {
        return Json.write(draftService.quickCreate(text));
    }

    @Tool(name = "get_fx_rate", description = "查询人民币对美元/欧元/日元/港币的实时汇率（真实网络数据，失败回落内置值）")
    public String getFxRate(@ToolParam(description = "目标币种，如 USD") String currency) {
        Map<String, Object> rates = fxRateService.rates("CNY");
        Object all = rates.get("rates");
        Object value = all instanceof Map<?, ?> m ? m.get(currency) : null;
        return Json.write(D.map("base", "CNY", "currency", currency,
                "rate", value == null ? null : Money.str(new java.math.BigDecimal(String.valueOf(value))),
                "source", rates.get("source")));
    }
}