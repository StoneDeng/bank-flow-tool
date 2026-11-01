package com.bankflow.risk;

import java.util.ArrayList;
import java.util.List;

public class RiskEvaluationResult {
    private int totalScore;
    private RiskLevel riskLevel;
    private List<RiskFactorResult> factorResults = new ArrayList<>();

    public int getTotalScore() { return totalScore; }
    public void setTotalScore(int totalScore) { this.totalScore = totalScore; }

    public RiskLevel getRiskLevel() { return riskLevel; }
    public void setRiskLevel(RiskLevel riskLevel) { this.riskLevel = riskLevel; }

    public List<RiskFactorResult> getFactorResults() { return factorResults; }
    public void setFactorResults(List<RiskFactorResult> factorResults) { this.factorResults = factorResults; }

    public void addFactorResult(RiskFactorResult result) {
        factorResults.add(result);
    }

    public void addAllFactorResults(List<RiskFactorResult> results) {
        factorResults.addAll(results);
    }

    public int getHighRiskCount() {
        return (int) factorResults.stream()
                .filter(r -> r.getLevel() == RiskLevel.HIGH || r.getLevel() == RiskLevel.CRITICAL)
                .count();
    }
}