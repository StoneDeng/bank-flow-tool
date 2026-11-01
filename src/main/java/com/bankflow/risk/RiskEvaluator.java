package com.bankflow.risk;

import com.bankflow.model.AnalysisResultStore;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 风险评估器（委托层）
 * 根据分析结果自动评估风险等级和风险点
 * 内部委托给 RiskAssessmentEngine 进行实际评估
 */
public class RiskEvaluator {
    
    private final RiskAssessmentEngine engine;
    
    public RiskEvaluator() {
        this.engine = new RiskAssessmentEngine();
        engine.registerEvaluator(new LargeAmountResultEvaluator());
        engine.registerEvaluator(new SplittingResultEvaluator());
        engine.registerEvaluator(new UnusualTimeResultEvaluator());
        engine.registerEvaluator(new CashAnomalyResultEvaluator());
        engine.registerEvaluator(new FrequentResultEvaluator());
        engine.registerEvaluator(new RelationshipResultEvaluator());
        engine.registerEvaluator(new FundFlowResultEvaluator());
        engine.registerEvaluator(new FamilyAssetEvaluator());
        engine.registerEvaluator(new MultiSourceEvaluator());
    }
    
    /**
     * 风险点
     */
    public static class RiskPoint {
        private String type;
        private String description;
        private int severity;
        private String suggestion;
        
        public RiskPoint(String type, String description, int severity, String suggestion) {
            this.type = type;
            this.description = description;
            this.severity = severity;
            this.suggestion = suggestion;
        }
        
        public String getType() {
            return type;
        }
        
        public String getDescription() {
            return description;
        }
        
        public int getSeverity() {
            return severity;
        }
        
        public String getSuggestion() {
            return suggestion;
        }
    }
    
    /**
     * 风险评估结果
     */
    public static class RiskAssessment {
        private RiskLevel level;
        private int score;
        private List<RiskPoint> riskPoints;
        private String summary;
        
        public RiskAssessment() {
            this.riskPoints = new ArrayList<>();
            this.level = RiskLevel.LOW;
            this.score = 0;
        }
        
        public RiskLevel getLevel() {
            return level;
        }
        
        public void setLevel(RiskLevel level) {
            this.level = level;
        }
        
        public int getScore() {
            return score;
        }
        
        public void setScore(int score) {
            this.score = score;
        }
        
        public List<RiskPoint> getRiskPoints() {
            return riskPoints;
        }
        
        public void addRiskPoint(RiskPoint point) {
            this.riskPoints.add(point);
        }
        
        public String getSummary() {
            return summary;
        }
        
        public void setSummary(String summary) {
            this.summary = summary;
        }
    }
    
    /**
     * 执行风险评估（从分析结果存储中直接取数）
     */
    public RiskAssessment evaluate(AnalysisResultStore store) {
        if (store == null) {
            RiskAssessment assessment = new RiskAssessment();
            assessment.setScore(0);
            assessment.setLevel(RiskLevel.LOW);
            assessment.setSummary("暂无分析数据");
            return assessment;
        }
        
        // 计算高可疑度关联人数和亲密交易关联人数
        int highSuspicionCount = 0;
        int intimateRelationCount = 0;
        if (store.getRelationships() != null) {
            for (com.bankflow.analysis.RelationshipAnalyzer.Relationship rel : store.getRelationships()) {
                String suspicion = rel.getSuspicionLevel();
                if ("高".equals(suspicion) || "极高".equals(suspicion)) {
                    highSuspicionCount++;
                }
                if (rel.getIntimateTransactionCount() > 0) {
                    intimateRelationCount++;
                }
            }
        }

        return evaluate(
                store.getLargeAmountCount(),
                store.getLargeAmountTotal() != null ? store.getLargeAmountTotal() : BigDecimal.ZERO,
                store.getSplittingCount(),
                store.getUnusualTimeCount(),
                store.getCashAnomalyCount(),
                store.getCashAnomalyTotal() != null ? store.getCashAnomalyTotal() : BigDecimal.ZERO,
                store.getFrequentCount(),
                store.getRelationships() != null ? store.getRelationships().size() : 0,
                highSuspicionCount,
                intimateRelationCount,
                store.getTotalTransactionCount(),
                store.getTotalTransactionAmount() != null ? store.getTotalTransactionAmount() : BigDecimal.ZERO,
                store.getOriginalTotalTransactionCount(),
                store.getOriginalTotalTransactionAmount() != null ? store.getOriginalTotalTransactionAmount() : BigDecimal.ZERO,
                store.getHighRiskPathCount(),
                store.getCriticalRiskPathCount(),
                store.getTotalPathCount(),
                store.getPropertyRecords() != null ? store.getPropertyRecords().size() : 0,
                store.getVehicleRecords() != null ? store.getVehicleRecords().size() : 0,
                store.getCollisionResult() != null && store.getCollisionResult().getChains() != null
                        ? store.getCollisionResult().getChains().size() : 0,
                store.getMultiSourceRelationships() != null ? store.getMultiSourceRelationships().size() : 0
        );
    }
    
    /**
     * 执行风险评估（委托给 RiskAssessmentEngine）
     */
    public RiskAssessment evaluate(int largeAmountCount, BigDecimal largeAmountTotal,
                                   int splittingCount, int unusualTimeCount,
                                   int cashAnomalyCount, BigDecimal cashAnomalyTotal,
                                   int frequentCount,
                                   int relationshipCount,
                                   int highSuspicionCount, int intimateRelationCount,
                                   long totalTransactionCount, BigDecimal totalAmount,
                                   long originalTotalTransactionCount, BigDecimal originalTotalAmount,
                                   int highRiskPathCount, int criticalRiskPathCount, int totalPathCount,
                                   int propertyCount, int vehicleCount,
                                   int collisionChainCount, int multiSourceEvidenceCount) {
        
        ResultDrivenEvaluator.AnalysisStatistics statistics = new ResultDrivenEvaluator.AnalysisStatistics();
        statistics.setLargeAmountCount(largeAmountCount);
        statistics.setLargeAmountTotal(largeAmountTotal);
        statistics.setSplittingCount(splittingCount);
        statistics.setUnusualTimeCount(unusualTimeCount);
        statistics.setCashAnomalyCount(cashAnomalyCount);
        statistics.setCashAnomalyTotal(cashAnomalyTotal);
        statistics.setFrequentCount(frequentCount);
        statistics.setRelationshipCount(relationshipCount);
        statistics.setHighSuspicionCount(highSuspicionCount);
        statistics.setIntimateRelationCount(intimateRelationCount);
        statistics.setTotalTransactionCount(totalTransactionCount);
        statistics.setTotalAmount(totalAmount);
        statistics.setOriginalTotalTransactionCount(originalTotalTransactionCount);
        statistics.setOriginalTotalAmount(originalTotalAmount);
        statistics.setHighRiskPathCount(highRiskPathCount);
        statistics.setCriticalRiskPathCount(criticalRiskPathCount);
        statistics.setTotalPathCount(totalPathCount);
        statistics.setPropertyCount(propertyCount);
        statistics.setVehicleCount(vehicleCount);
        statistics.setCollisionChainCount(collisionChainCount);
        statistics.setMultiSourceEvidenceCount(multiSourceEvidenceCount);
        
        RiskEvaluationResult engineResult = engine.evaluate(statistics);
        
        RiskAssessment assessment = new RiskAssessment();
        assessment.setScore(engineResult.getTotalScore());
        assessment.setLevel(engineResult.getRiskLevel());
        
        for (RiskFactorResult factorResult : engineResult.getFactorResults()) {
            if (factorResult.getScore() > 0) {
                int severity = factorResult.getScore() >= 15 ? 4 : 
                              factorResult.getScore() >= 8 ? 3 : 
                              factorResult.getScore() >= 4 ? 2 : 1;
                assessment.addRiskPoint(new RiskPoint(
                        factorResult.getFactorName(),
                        factorResult.getDescription(),
                        severity,
                        generateSuggestion(factorResult.getFactorName(), factorResult.getDescription())
                ));
            }
        }
        
        assessment.setSummary(generateSummary(assessment));
        
        return assessment;
    }
    
    private String generateSuggestion(String name, String description) {
        switch (name) {
            case "大额交易":
                return "重点关注大额交易的资金来源和去向";
            case "拆分交易":
                return "重点调查拆分交易的时间和金额规律，可能存在规避监管行为";
            case "非常规时间交易":
                return "调查非常规时间交易的原因，可能存在异常行为";
            case "现金交易异常":
                return "重点调查现金交易的资金来源和用途，可能存在规避监管风险";
            case "高频交易":
                return "调查高频交易的原因和资金流向";
            case "关系网络":
                return "绘制关联人关系网络图，分析资金流向";
            case "资金流向追踪":
                return "重点调查高风险资金路径，核实资金真实用途";
            case "家庭资产":
                return "核查房产和车辆资产来源，分析是否与收入匹配";
            case "多源关联":
                return "结合多源数据交叉验证，关注跨领域关联风险";
            default:
                return "建议关注相关交易情况";
        }
    }
    
    /**
     * 生成风险摘要
     */
    private String generateSummary(RiskAssessment assessment) {
        StringBuilder sb = new StringBuilder();
        sb.append("风险等级：").append(assessment.getLevel().name()).append("\n");
        sb.append("风险分数：").append(assessment.getScore()).append("分\n");
        sb.append("风险描述：").append(assessment.getLevel().getDescription()).append("\n");
        
        if (!assessment.getRiskPoints().isEmpty()) {
            sb.append("\n主要风险点：\n");
            for (int i = 0; i < assessment.getRiskPoints().size(); i++) {
                RiskPoint point = assessment.getRiskPoints().get(i);
                sb.append((i + 1)).append(". ").append(point.getDescription()).append("\n");
            }
            
            sb.append("\n建议措施：\n");
            for (int i = 0; i < assessment.getRiskPoints().size(); i++) {
                RiskPoint point = assessment.getRiskPoints().get(i);
                sb.append((i + 1)).append(". ").append(point.getSuggestion()).append("\n");
            }
        }
        
        return sb.toString();
    }
}
