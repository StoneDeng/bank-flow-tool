package com.bankflow.analysis.result;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单人异常统计口径：异常类别计数、金额合计、风险笔数与循环路径数。
 * 统计计算产出后同时用于 Store 回填与按人快照构建。
 */
public final class AnomalyStats {

    /** 异常类型 → 笔数（含存现/取现细分），只读 */
    public final Map<String, Integer> typeCountMap;
    public final int highRiskTransactionCount;
    public final BigDecimal largeAmountTotal;
    public final BigDecimal cashAnomalyTotal;
    public final BigDecimal withdrawAnomalyTotal;
    public final int circularPathCount;
    public final int highRiskPathCount;
    public final int criticalRiskPathCount;
    public final int totalPathCount;

    public AnomalyStats(Map<String, Integer> typeCountMap, int highRiskTransactionCount,
                        BigDecimal largeAmountTotal, BigDecimal cashAnomalyTotal,
                        BigDecimal withdrawAnomalyTotal, int circularPathCount,
                        int highRiskPathCount, int criticalRiskPathCount, int totalPathCount) {
        this.typeCountMap = typeCountMap == null ? Collections.<String, Integer>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(typeCountMap));
        this.highRiskTransactionCount = highRiskTransactionCount;
        this.largeAmountTotal = largeAmountTotal;
        this.cashAnomalyTotal = cashAnomalyTotal;
        this.withdrawAnomalyTotal = withdrawAnomalyTotal;
        this.circularPathCount = circularPathCount;
        this.highRiskPathCount = highRiskPathCount;
        this.criticalRiskPathCount = criticalRiskPathCount;
        this.totalPathCount = totalPathCount;
    }
}
