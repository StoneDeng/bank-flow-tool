package com.bankflow.risk.concern;

public enum MetricStatus {
    AVAILABLE("可判断"),
    COLLECTED_EMPTY("已采集，无记录"),
    MISSING("未采集或未落库"),
    INVALID("口径不成立");

    private final String label;

    MetricStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
