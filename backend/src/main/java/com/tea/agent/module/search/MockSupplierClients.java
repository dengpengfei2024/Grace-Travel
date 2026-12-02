package com.tea.agent.module.search;

import com.tea.agent.common.Money;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 演示用三家供应商（无真实 GDS/OTA 合同，故 Mock）。
 * 刻意做出差异：含税/行李/退改/含早不同 → 用于演示归一化比价、超时降级、二次校验。
 */
@Configuration
public class MockSupplierClients {

    private static int hash(String s) {
        int h = 7;
        for (char c : s.toCharArray()) {
            h = h * 31 + c;
        }
        return Math.abs(h % 400);
    }

    private static Map<String, Object> option(String supplier, String productType, Map<String, Object> query,
                                              int price, boolean taxIncluded, String baggage, String refund,
                                              boolean breakfast, Integer extra) {
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("supplier", supplier);
        m.put("productType", productType);
        m.put("price", Money.str(Money.of(String.valueOf(price))));
        m.put("currency", "CNY");
        m.put("taxIncluded", taxIncluded);
        m.put("baggage", baggage);
        m.put("refundPolicy", refund);
        m.put("breakfast", breakfast);
        if (extra != null) {
            m.put("cancelFee", extra);
        }
        m.putAll(query);
        return m;
    }

    @Bean
    public SupplierClient supplierA() {
        return new SupplierClient() {
            public String code() {
                return "SUP_A";
            }

            public String name() {
                return "供应商A（航司直连）";
            }

            public List<Map<String, Object>> search(String productType, Map<String, Object> q) {
                int base = switch (productType) {
                    case "HOTEL" -> 520 + hash(String.valueOf(q.get("city")));
                    case "CAR" -> 260;
                    default -> 980 + hash(String.valueOf(q.get("from")) + q.get("to"));
                };
                return List.of(option(code(), productType, q, base, true, "20kg", "起飞前 2h 可退，手续费 200", true, null));
            }
        };
    }

    @Bean
    public SupplierClient supplierB() {
        return new SupplierClient() {
            public String code() {
                return "SUP_B";
            }

            public String name() {
                return "供应商B（聚合平台）";
            }

            public List<Map<String, Object>> search(String productType, Map<String, Object> q) {
                int base = switch (productType) {
                    case "HOTEL" -> 470 + hash(String.valueOf(q.get("city")));
                    case "CAR" -> 230;
                    default -> 860 + hash(String.valueOf(q.get("from")) + q.get("to"));
                };
                // 不含行李额、退改苛刻
                return List.of(option(code(), productType, q, base, true, null, "不可退改", false, 200));
            }
        };
    }

    @Bean
    public SupplierClient supplierC() {
        return new SupplierClient() {
            public String code() {
                return "SUP_C";
            }

            public String name() {
                return "供应商C（协议价）";
            }

            public List<Map<String, Object>> search(String productType, Map<String, Object> q) {
                int base = switch (productType) {
                    case "HOTEL" -> 610 + hash(String.valueOf(q.get("city")));
                    case "CAR" -> 320;
                    default -> 1180 + hash(String.valueOf(q.get("from")) + q.get("to"));
                };
                Map<String, Object> o = new LinkedHashMap<>(
                        option(code(), productType, q, base, true, "23kg", "免费退改", true, null));
                o.put("corporateRate", true);
                return List.of(o);
            }
        };
    }

    /* 供应商 Bean 由 Spring 自动收集为 List<SupplierClient> 注入编排层，无需额外声明 List Bean */
}