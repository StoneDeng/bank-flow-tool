package com.bankflow.risk;

import java.math.BigDecimal;
import java.util.List;

public abstract class ResultDrivenEvaluator extends RiskFactorEvaluator {

    /** 万元单位常量 */
    protected static final double WAN = 10000.0;

    public ResultDrivenEvaluator(String name, int maxScore, int weight) {
        super(name, maxScore, weight);
    }

    @Override
    public RiskFactorResult evaluate(List<List<String>> data, String targetPerson) {
        return new RiskFactorResult(name, 0, "结果驱动型评估器，不支持原始数据输入");
    }

    public abstract RiskFactorResult evaluate(AnalysisStatistics statistics);

    /**
     * 格式化金额显示（超过1万转换为万元）
     */
    protected String formatAmount(BigDecimal amount) {
        if (amount == null) return "0";
        double value = amount.abs().doubleValue();
        if (value >= WAN) {
            return String.format("%.2f万", value / WAN);
        }
        return amount.toPlainString();
    }

    public static class AnalysisStatistics {
        private int largeAmountCount;
        private BigDecimal largeAmountTotal;
        private int splittingCount;
        private int unusualTimeCount;
        private int cashAnomalyCount;
        private BigDecimal cashAnomalyTotal;
        private int frequentCount;
        private int relationshipCount;
        private int highSuspicionCount;
        private int intimateRelationCount;
        private long totalTransactionCount;
        private BigDecimal totalAmount;
        private long originalTotalTransactionCount;
        private BigDecimal originalTotalAmount;
        private int highRiskPathCount;
        private int criticalRiskPathCount;
        private int totalPathCount;
        private int propertyCount;
        private int vehicleCount;
        private int collisionChainCount;
        private int multiSourceEvidenceCount;

        public int getLargeAmountCount() { return largeAmountCount; }
        public void setLargeAmountCount(int largeAmountCount) { this.largeAmountCount = largeAmountCount; }

        public BigDecimal getLargeAmountTotal() { return largeAmountTotal; }
        public void setLargeAmountTotal(BigDecimal largeAmountTotal) { this.largeAmountTotal = largeAmountTotal; }

        public int getSplittingCount() { return splittingCount; }
        public void setSplittingCount(int splittingCount) { this.splittingCount = splittingCount; }

        public int getUnusualTimeCount() { return unusualTimeCount; }
        public void setUnusualTimeCount(int unusualTimeCount) { this.unusualTimeCount = unusualTimeCount; }

        public int getCashAnomalyCount() { return cashAnomalyCount; }
        public void setCashAnomalyCount(int cashAnomalyCount) { this.cashAnomalyCount = cashAnomalyCount; }

        public BigDecimal getCashAnomalyTotal() { return cashAnomalyTotal; }
        public void setCashAnomalyTotal(BigDecimal cashAnomalyTotal) { this.cashAnomalyTotal = cashAnomalyTotal; }

        public int getFrequentCount() { return frequentCount; }
        public void setFrequentCount(int frequentCount) { this.frequentCount = frequentCount; }

        public int getRelationshipCount() { return relationshipCount; }
        public void setRelationshipCount(int relationshipCount) { this.relationshipCount = relationshipCount; }

        public int getHighSuspicionCount() { return highSuspicionCount; }
        public void setHighSuspicionCount(int highSuspicionCount) { this.highSuspicionCount = highSuspicionCount; }

        public int getIntimateRelationCount() { return intimateRelationCount; }
        public void setIntimateRelationCount(int intimateRelationCount) { this.intimateRelationCount = intimateRelationCount; }

        public long getTotalTransactionCount() { return totalTransactionCount; }
        public void setTotalTransactionCount(long totalTransactionCount) { this.totalTransactionCount = totalTransactionCount; }

        public BigDecimal getTotalAmount() { return totalAmount; }
        public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }

        public long getOriginalTotalTransactionCount() { return originalTotalTransactionCount; }
        public void setOriginalTotalTransactionCount(long originalTotalTransactionCount) { this.originalTotalTransactionCount = originalTotalTransactionCount; }

        public BigDecimal getOriginalTotalAmount() { return originalTotalAmount; }
        public void setOriginalTotalAmount(BigDecimal originalTotalAmount) { this.originalTotalAmount = originalTotalAmount; }

        public int getHighRiskPathCount() { return highRiskPathCount; }
        public void setHighRiskPathCount(int highRiskPathCount) { this.highRiskPathCount = highRiskPathCount; }

        public int getCriticalRiskPathCount() { return criticalRiskPathCount; }
        public void setCriticalRiskPathCount(int criticalRiskPathCount) { this.criticalRiskPathCount = criticalRiskPathCount; }

        public int getTotalPathCount() { return totalPathCount; }
        public void setTotalPathCount(int totalPathCount) { this.totalPathCount = totalPathCount; }

        public int getPropertyCount() { return propertyCount; }
        public void setPropertyCount(int propertyCount) { this.propertyCount = propertyCount; }

        public int getVehicleCount() { return vehicleCount; }
        public void setVehicleCount(int vehicleCount) { this.vehicleCount = vehicleCount; }

        public int getCollisionChainCount() { return collisionChainCount; }
        public void setCollisionChainCount(int collisionChainCount) { this.collisionChainCount = collisionChainCount; }

        public int getMultiSourceEvidenceCount() { return multiSourceEvidenceCount; }
        public void setMultiSourceEvidenceCount(int multiSourceEvidenceCount) { this.multiSourceEvidenceCount = multiSourceEvidenceCount; }
    }
}
