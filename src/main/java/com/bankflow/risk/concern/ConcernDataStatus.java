package com.bankflow.risk.concern;

public enum ConcernDataStatus {
    COMPLETE("已判断"),
    PARTIAL("部分可判断"),
    MISSING("无法判断");

    private final String label;

    ConcernDataStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
