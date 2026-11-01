package com.bankflow.risk;

public enum RiskLevel {
    LOW("低风险", "#22C55E", 0),
    MEDIUM("中风险", "#3B82F6", 1),
    HIGH("高风险", "#F59E0B", 2),
    CRITICAL("严重风险", "#EF4444", 3);

    private final String description;
    private final String color;
    private final int level;

    RiskLevel(String description, String color, int level) {
        this.description = description;
        this.color = color;
        this.level = level;
    }

    public String getDescription() { return description; }
    public String getColor() { return color; }
    public int getLevel() { return level; }

    public static RiskLevel fromScore(int score) {
        if (score >= 80) return CRITICAL;
        if (score >= 60) return HIGH;
        if (score >= 40) return MEDIUM;
        return LOW;
    }
}