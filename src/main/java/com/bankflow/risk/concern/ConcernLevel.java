package com.bankflow.risk.concern;

public enum ConcernLevel {
    KEY("重点关注"),
    SUGGESTED("建议关注"),
    NONE("未见关注点");

    private final String label;

    ConcernLevel(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
