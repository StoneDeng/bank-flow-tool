package com.bankflow.risk;

import com.bankflow.util.BankFlowLogger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RiskAssessmentEngine {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(RiskAssessmentEngine.class);

    private Map<String, RiskFactorEvaluator> evaluators = new HashMap<>();
    private int totalWeight = 0;

    public void registerEvaluator(RiskFactorEvaluator evaluator) {
        evaluators.put(evaluator.getName(), evaluator);
        totalWeight += evaluator.getWeight();
        log.info("注册风险评估器: " + evaluator.getName() + " (权重:" + evaluator.getWeight() + ")");
    }

    public void unregisterEvaluator(String name) {
        RiskFactorEvaluator removed = evaluators.remove(name);
        if (removed != null) {
            totalWeight -= removed.getWeight();
        }
    }

    public RiskEvaluationResult evaluate(List<List<String>> data, String targetPerson) {
        log.info("开始风险评估，共 " + evaluators.size() + " 个评估器");

        RiskEvaluationResult result = new RiskEvaluationResult();
        int totalScore = 0;

        for (RiskFactorEvaluator evaluator : evaluators.values()) {
            try {
                RiskFactorResult factorResult = evaluator.evaluate(data, targetPerson);
                result.addFactorResult(factorResult);

                int maxScore1 = evaluator.getMaxScore();
                // 用浮点除法+round避免整数截断（如 (7*100)/15=46 而非 47）
                int weightedScore = maxScore1 > 0
                        ? (int) Math.round((factorResult.getScore() * (double) evaluator.getWeight()) / maxScore1) : 0;
                totalScore += weightedScore;

                log.debug("评估器 [" + evaluator.getName() + "] 得分: " + factorResult.getScore() + 
                    " (加权: " + weightedScore + ")");
            } catch (Exception e) {
                log.error("评估器 [" + evaluator.getName() + "] 执行失败: " + e.getMessage(), e);
            }
        }

        // 归一化到 0-100，浮点除法+round避免整数截断（如 totalScore=7, totalWeight=15 时 46→47）
        int finalScore = totalWeight > 0 ? (int) Math.round((totalScore * 100.0) / totalWeight) : 0;
        finalScore = Math.min(finalScore, 100);
        result.setTotalScore(finalScore);
        result.setRiskLevel(RiskLevel.fromScore(finalScore));

        log.info("风险评估完成，综合得分: " + finalScore + ", 风险等级: " + result.getRiskLevel());
        return result;
    }

    public RiskEvaluationResult evaluate(ResultDrivenEvaluator.AnalysisStatistics statistics) {
        log.info("开始结果驱动风险评估，共 " + evaluators.size() + " 个评估器");

        RiskEvaluationResult result = new RiskEvaluationResult();
        int totalScore = 0;

        for (RiskFactorEvaluator evaluator : evaluators.values()) {
            try {
                RiskFactorResult factorResult;
                if (evaluator instanceof ResultDrivenEvaluator) {
                    factorResult = ((ResultDrivenEvaluator) evaluator).evaluate(statistics);
                } else {
                    factorResult = evaluator.evaluate(null, null);
                }
                result.addFactorResult(factorResult);

                // 按 得分 × 权重 ÷ 满分 折算，权重由配置驱动（默认权重=满分，合计 100）
                int maxScore = evaluator.getMaxScore();
                int weightedScore = maxScore > 0
                        ? (int) Math.round((factorResult.getScore() * (double) evaluator.getWeight()) / maxScore) : 0;
                totalScore += weightedScore;

                log.debug("评估器 [" + evaluator.getName() + "] 得分: " + factorResult.getScore()
                        + " (加权: " + weightedScore + ")");
            } catch (Exception e) {
                log.error("评估器 [" + evaluator.getName() + "] 执行失败: " + e.getMessage(), e);
            }
        }

        // 按总权重归一化到 0-100；默认权重合计 100 时结果与原始分一致
        int finalScore = totalWeight > 0 ? (int) Math.round((totalScore * 100.0) / totalWeight) : 0;
        finalScore = Math.min(finalScore, 100);
        result.setTotalScore(finalScore);
        result.setRiskLevel(RiskLevel.fromScore(finalScore));

        log.info("风险评估完成，综合得分: " + finalScore + ", 风险等级: " + result.getRiskLevel());
        return result;
    }

    public Map<String, RiskFactorEvaluator> getEvaluators() {
        return evaluators;
    }

    public int getTotalWeight() {
        return totalWeight;
    }
}