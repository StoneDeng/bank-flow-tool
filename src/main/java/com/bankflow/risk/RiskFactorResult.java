package com.bankflow.risk;

public class RiskFactorResult {
    private String factorName;
    private int score;
    private String description;
    private RiskLevel level;
    private int count;
    /** 该项满分（来自评估器 getMaxScore()），仅用于展示 */
    private int maxScore;

    public RiskFactorResult(String factorName, int score, String description) {
        this.factorName = factorName;
        this.score = score;
        this.description = description;
        this.level = RiskLevel.fromScore(score);
        this.count = 0;
    }

    public RiskFactorResult(String factorName, int score, String description, int count) {
        this(factorName, score, description);
        this.count = count;
    }

    public String getFactorName() { return factorName; }
    public void setFactorName(String factorName) { this.factorName = factorName; }

    public int getScore() { return score; }
    public void setScore(int score) { 
        this.score = score; 
        this.level = RiskLevel.fromScore(score);
    }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public RiskLevel getLevel() { return level; }

    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }

    public int getMaxScore() { return maxScore; }
    public void setMaxScore(int maxScore) { this.maxScore = maxScore; }
}