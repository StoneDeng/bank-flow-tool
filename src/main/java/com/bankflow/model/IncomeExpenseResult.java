package com.bankflow.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 收支分析结果
 * 包含交易对方、交易类型、金额、笔数、平均金额、占比等多维度信息
 */
public class IncomeExpenseResult {

    // 按交易对方统计
    private Map<String, CounterpartyStats> counterpartyStatsMap = new LinkedHashMap<>();

    // 按交易类型统计
    private Map<String, TradeTypeStats> tradeTypeStatsMap = new LinkedHashMap<>();

    // 总金额
    private BigDecimal totalAmount = BigDecimal.ZERO;

    // 总笔数
    private int totalCount = 0;

    /**
     * 添加交易记录
     */
    public void addTransaction(TransactionRecord record) {
        if (record == null || record.getAmount() == null) {
            return;
        }

        BigDecimal amount = record.getAmount();
        String counterparty = record.getCounterparty();
        String tradeType = record.getTradeType();

        // 更新总计
        totalAmount = totalAmount.add(amount);
        totalCount++;

        // 更新交易对方统计（过滤空值，避免大量"未知"排在前面）
        if (counterparty != null && !counterparty.trim().isEmpty()) {
            counterpartyStatsMap.computeIfAbsent(counterparty, k -> new CounterpartyStats(counterparty))
                    .addTransaction(amount, record);
        }

        // 更新交易类型统计（过滤空值，不改变原有交易类型）
        if (tradeType != null && !tradeType.trim().isEmpty()) {
            tradeTypeStatsMap.computeIfAbsent(tradeType, k -> new TradeTypeStats(tradeType))
                    .addTransaction(amount);
        }
    }

    /**
     * 获取交易对方统计（按金额降序）
     */
    public Map<String, CounterpartyStats> getCounterpartyStatsByAmount() {
        return counterpartyStatsMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().getAmount().compareTo(a.getValue().getAmount()))
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (e1, e2) -> e1,
                        LinkedHashMap::new
                ));
    }

    /**
     * 获取交易类型统计（按金额降序）
     */
    public Map<String, TradeTypeStats> getTradeTypeStatsByAmount() {
        return tradeTypeStatsMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().getAmount().compareTo(a.getValue().getAmount()))
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (e1, e2) -> e1,
                        LinkedHashMap::new
                ));
    }

    /**
     * 获取TOP N交易对方
     */
    public Map<String, CounterpartyStats> getTopNCounterparties(int n) {
        return counterpartyStatsMap.entrySet().stream()
                .sorted((a, b) -> b.getValue().getAmount().compareTo(a.getValue().getAmount()))
                .limit(n)
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (e1, e2) -> e1,
                        LinkedHashMap::new
                ));
    }

    // ==================== Getters ====================

    public Map<String, CounterpartyStats> getCounterpartyStatsMap() {
        return counterpartyStatsMap;
    }

    public Map<String, TradeTypeStats> getTradeTypeStatsMap() {
        return tradeTypeStatsMap;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public int getTotalCount() {
        return totalCount;
    }

    // ==================== 内部统计类 ====================

    /**
     * 交易对方统计
     */
    public static class CounterpartyStats {
        private String counterparty;      // 交易对方
        private BigDecimal amount = BigDecimal.ZERO;  // 总金额
        private int count = 0;            // 交易笔数
        private BigDecimal avgAmount = BigDecimal.ZERO; // 平均金额
        private BigDecimal percentage = BigDecimal.ZERO; // 占比
        private List<com.bankflow.model.TransactionRecord> transactions = new java.util.ArrayList<>(); // 交易记录列表

        public CounterpartyStats(String counterparty) {
            this.counterparty = counterparty;
        }

        public void addTransaction(BigDecimal amount, com.bankflow.model.TransactionRecord record) {
            this.amount = this.amount.add(amount);
            this.count++;
            if (record != null) {
                this.transactions.add(record);
            }
            if (this.count > 0) {
                this.avgAmount = this.amount.divide(BigDecimal.valueOf(this.count), 2, RoundingMode.HALF_UP);
            }
        }

        public void calculatePercentage(BigDecimal totalAmount) {
            if (totalAmount.compareTo(BigDecimal.ZERO) > 0) {
                this.percentage = this.amount.divide(totalAmount, 4, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100));
            }
        }

        // Getters
        public String getCounterparty() { return counterparty; }
        public BigDecimal getAmount() { return amount; }
        public int getCount() { return count; }
        public BigDecimal getAvgAmount() { return avgAmount; }
        public BigDecimal getPercentage() { return percentage; }
        public List<com.bankflow.model.TransactionRecord> getTransactions() { return transactions; }
    }

    /**
     * 交易类型统计
     */
    public static class TradeTypeStats {
        private String tradeType;         // 交易类型
        private BigDecimal amount = BigDecimal.ZERO;  // 总金额
        private int count = 0;            // 交易笔数
        private BigDecimal avgAmount = BigDecimal.ZERO; // 平均金额
        private BigDecimal percentage = BigDecimal.ZERO; // 占比

        public TradeTypeStats(String tradeType) {
            this.tradeType = tradeType;
        }

        public void addTransaction(BigDecimal amount) {
            this.amount = this.amount.add(amount);
            this.count++;
            if (this.count > 0) {
                this.avgAmount = this.amount.divide(BigDecimal.valueOf(this.count), 2, RoundingMode.HALF_UP);
            }
        }

        public void calculatePercentage(BigDecimal totalAmount) {
            if (totalAmount.compareTo(BigDecimal.ZERO) > 0) {
                this.percentage = this.amount.divide(totalAmount, 4, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100));
            }
        }

        // Getters
        public String getTradeType() { return tradeType; }
        public BigDecimal getAmount() { return amount; }
        public int getCount() { return count; }
        public BigDecimal getAvgAmount() { return avgAmount; }
        public BigDecimal getPercentage() { return percentage; }
    }
}