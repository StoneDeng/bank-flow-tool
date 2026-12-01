package com.bankflow.risk.concern;

public enum ConcernStatus {
    HIT("已触发"),
    NOT_HIT("未触发"),
    UNKNOWN("无法判断");

    private final String label;

    ConcernStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
