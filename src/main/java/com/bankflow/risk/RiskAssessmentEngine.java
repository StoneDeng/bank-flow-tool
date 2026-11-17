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
                int maxScore1 = normalizeScore(evaluator, factorResult);
                result.addFactorResult(factorResult);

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

        // 满分=权重，加权分直接相加即为最终分，不再归一化
        int finalScore = Math.min(totalScore, 100);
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
                // 满分严格等于权重时，加权分即为原始分
                int maxScore = normalizeScore(evaluator, factorResult);
                result.addFactorResult(factorResult);
                int weightedScore = maxScore > 0
                        ? (int) Math.round((factorResult.getScore() * (double) evaluator.getWeight()) / maxScore) : 0;
                totalScore += weightedScore;

                log.debug("评估器 [" + evaluator.getName() + "] 得分: " + factorResult.getScore()
                        + " (加权: " + weightedScore + ")");
            } catch (Exception e) {
                log.error("评估器 [" + evaluator.getName() + "] 执行失败: " + e.getMessage(), e);
            }
        }

        // 满分=权重，加权分直接相加即为最终分，不再归一化
        if (totalWeight != 100) {
            log.error("风险评估器权重合计为 " + totalWeight + "，不等于 100：各项满分与总分口径失真，"
                    + "请修正 application.properties（启动日志有逐项明细）");
        }
        int finalScore = Math.min(totalScore, 100);
        if (totalScore > 100) {
            log.error("风险评分原始合计 " + totalScore + " 超过 100，已按 100 封顶（权重配置异常）");
        }
        result.setTotalScore(finalScore);
        result.setRiskLevel(RiskLevel.fromScore(finalScore));

        log.info("风险评估完成，综合得分: " + finalScore + ", 风险等级: " + result.getRiskLevel());
        return result;
    }

    /**
     * 满分唯一来源是评估器权重（getMaxScore() 即 getWeight()）。
     * 因子原始分一旦超过满分，说明内部档位常量与权重配置不一致：
     * 按满分截断并打日志，避免界面出现「得分 16 / 满分 13」这种矛盾。
     */
    private int normalizeScore(RiskFactorEvaluator evaluator, RiskFactorResult factorResult) {
        int maxScore = evaluator.getMaxScore();
        int rawScore = factorResult.getScore();
        if (rawScore > maxScore) {
            log.warn("评分超出满分已截断：因子[" + evaluator.getName() + "] 得分=" + rawScore
                    + "，满分=" + maxScore + "（满分取配置权重，请核对档位常量与权重是否匹配）");
            factorResult.setScore(maxScore);
        } else if (rawScore < 0) {
            factorResult.setScore(0);
        }
        factorResult.setMaxScore(maxScore);
        return maxScore;
    }

    public Map<String, RiskFactorEvaluator> getEvaluators() {
        return evaluators;
    }

    public int getTotalWeight() {
        return totalWeight;
    }
}