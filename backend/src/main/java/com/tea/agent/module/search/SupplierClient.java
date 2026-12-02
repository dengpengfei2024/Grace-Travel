package com.tea.agent.module.search;

import java.util.List;
import java.util.Map;

/** 供应商适配器：真实接入时换成 HTTP / MCP 实现，编排层不需要改 */
public interface SupplierClient {

    String code();

    String name();

    /** productType: FLIGHT / HOTEL / CAR */
    List<Map<String, Object>> search(String productType, Map<String, Object> query);
}