package com.bankflow.analysis;

import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.TransactionClassifier;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 收支分析器
 * 基于借贷标志和交易类型判断收支，提供多维度统计
 */
public class IncomeExpenseAnalyzer implements Analyzer {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(IncomeExpenseAnalyzer.class);

    private IncomeExpenseResult incomeResult;
    private IncomeExpenseResult expenseResult;

    public IncomeExpenseAnalyzer() {
        logger.info("IncomeExpenseAnalyzer 初始化完成");
    }
    
    @Override
    public void clear() {
        incomeResult = null;
        expenseResult = null;
    }

    /**
     * 分析收支（基于 TransactionRecord）
     * 使用借贷标志和交易类型判断收支
     */
    public void analyze(List<TransactionRecord> records) {
        logger.info("开始收支分析，记录数：" + (records != null ? records.size() : 0));

        incomeResult = new IncomeExpenseResult();
        expenseResult = new IncomeExpenseResult();

        if (records == null || records.isEmpty()) {
            logger.warn("收支分析数据为空");
            return;
        }

        int successCount = 0;
        int failCount = 0;

        for (TransactionRecord record : records) {
            try {
                if (record == null || record.getAmount() == null) {
                    continue;
                }

                // 过滤自转账：姓名和交易对方相同（去空白后）的交易不计入收支统计
                if (sameName(record.getName(), record.getCounterparty())) {
                    continue;
                }

                // 方向判定统一走 TransactionClassifier 关键词口径（进/收入/转入/贷/存 ↔ 出/支出/转出/借/取）
                if (TransactionClassifier.isInflow(record)) {
                    incomeResult.addTransaction(record);
                    successCount++;
                } else if (TransactionClassifier.isOutflow(record)) {
                    expenseResult.addTransaction(record);
                    successCount++;
                }
            } catch (Exception e) {
                failCount++;
                logger.debug("收支分析 - 单条记录处理失败: " + e.getMessage());
            }
        }

        calculatePercentages();

        logger.info("收支分析完成 - 成功：" + successCount + "笔，失败：" + failCount + "笔；" +
                   "收入：" + incomeResult.getTotalCount() + "笔，" + incomeResult.getTotalAmount() + "元；" +
                   "支出：" + expenseResult.getTotalCount() + "笔，" + expenseResult.getTotalAmount() + "元");
    }

    /**
     * 计算占比
     */
    private void calculatePercentages() {
        BigDecimal totalIncome = incomeResult.getTotalAmount();
        BigDecimal totalExpense = expenseResult.getTotalAmount();

        for (IncomeExpenseResult.CounterpartyStats stats : incomeResult.getCounterpartyStatsMap().values()) {
            stats.calculatePercentage(totalIncome);
        }

        for (IncomeExpenseResult.TradeTypeStats stats : incomeResult.getTradeTypeStatsMap().values()) {
            stats.calculatePercentage(totalIncome);
        }

        for (IncomeExpenseResult.CounterpartyStats stats : expenseResult.getCounterpartyStatsMap().values()) {
            stats.calculatePercentage(totalExpense);
        }

        for (IncomeExpenseResult.TradeTypeStats stats : expenseResult.getTradeTypeStatsMap().values()) {
            stats.calculatePercentage(totalExpense);
        }
    }

    /**
     * 获取收入来源TOP N（按交易对方）
     */
    public Map<String, IncomeExpenseResult.CounterpartyStats> getTopNIncomeSources(int n) {
        return incomeResult != null ? incomeResult.getTopNCounterparties(n) : null;
    }

    /**
     * 获取支出去向TOP N（按交易对方）
     */
    public Map<String, IncomeExpenseResult.CounterpartyStats> getTopNExpenseDestinations(int n) {
        return expenseResult != null ? expenseResult.getTopNCounterparties(n) : null;
    }

    /**
     * 获取收入来源Sheet（多维度）
     */
    public List<List<String>> getIncomeSourceSheet() {
        List<List<String>> sheet = new ArrayList<>();

        if (incomeResult == null) {
            return sheet;
        }

        // 按交易对方统计
        sheet.add(List.of("【按交易对方统计】"));
        sheet.add(List.of("排名", "收入来源", "收入金额", "交易笔数", "平均金额", "占比"));

        Map<String, IncomeExpenseResult.CounterpartyStats> top10 = getTopNIncomeSources(10);
        int rank = 1;
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : top10.entrySet()) {
            IncomeExpenseResult.CounterpartyStats stats = entry.getValue();
            sheet.add(List.of(
                    String.valueOf(rank),
                    stats.getCounterparty(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
            ));
            rank++;
        }

        // 按交易类型统计
        sheet.add(List.of(""));
        sheet.add(List.of("【按交易类型统计】"));
        sheet.add(List.of("交易类型", "收入金额", "交易笔数", "平均金额", "占比"));

        Map<String, IncomeExpenseResult.TradeTypeStats> tradeTypeStats = incomeResult.getTradeTypeStatsByAmount();
        for (Map.Entry<String, IncomeExpenseResult.TradeTypeStats> entry : tradeTypeStats.entrySet()) {
            IncomeExpenseResult.TradeTypeStats stats = entry.getValue();
            sheet.add(List.of(
                    stats.getTradeType(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
            ));
        }

        return sheet;
    }

    /**
     * 获取支出去向Sheet（多维度）
     */
    public List<List<String>> getExpenseSheet() {
        List<List<String>> sheet = new ArrayList<>();

        if (expenseResult == null) {
            return sheet;
        }

        // 按交易对方统计
        sheet.add(List.of("【按交易对方统计】"));
        sheet.add(List.of("排名", "支出去向", "支出金额", "交易笔数", "平均金额", "占比"));

        Map<String, IncomeExpenseResult.CounterpartyStats> top10 = getTopNExpenseDestinations(10);
        int rank = 1;
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : top10.entrySet()) {
            IncomeExpenseResult.CounterpartyStats stats = entry.getValue();
            sheet.add(List.of(
                    String.valueOf(rank),
                    stats.getCounterparty(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
            ));
            rank++;
        }

        // 按交易类型统计
        sheet.add(List.of(""));
        sheet.add(List.of("【按交易类型统计】"));
        sheet.add(List.of("交易类型", "支出金额", "交易笔数", "平均金额", "占比"));

        Map<String, IncomeExpenseResult.TradeTypeStats> tradeTypeStats = expenseResult.getTradeTypeStatsByAmount();
        for (Map.Entry<String, IncomeExpenseResult.TradeTypeStats> entry : tradeTypeStats.entrySet()) {
            IncomeExpenseResult.TradeTypeStats stats = entry.getValue();
            sheet.add(List.of(
                    stats.getTradeType(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
            ));
        }

        return sheet;
    }
    
    /**
     * 获取合并的收支分析Sheet
     * 包含收入来源和支出去向的综合分析
     */
    public List<List<String>> getCombinedIncomeExpenseSheet() {
        List<List<String>> sheet = new ArrayList<>();
        
        sheet.add(List.of("收支分析"));
        sheet.add(List.of(""));
        
        // 收支汇总
        sheet.add(List.of("【收支汇总】"));
        BigDecimal totalIncome = incomeResult != null ? incomeResult.getTotalAmount() : BigDecimal.ZERO;
        BigDecimal totalExpense = expenseResult != null ? expenseResult.getTotalAmount() : BigDecimal.ZERO;
        BigDecimal netFlow = totalIncome.subtract(totalExpense);
        int incomeCount = incomeResult != null ? incomeResult.getTotalCount() : 0;
        int expenseCount = expenseResult != null ? expenseResult.getTotalCount() : 0;
        
        sheet.add(List.of("总收入", totalIncome.toPlainString() + "元", "收入笔数", incomeCount + "笔"));
        sheet.add(List.of("总支出", totalExpense.toPlainString() + "元", "支出笔数", expenseCount + "笔"));
        sheet.add(List.of("轧差", netFlow.toPlainString() + "元", "资金流向", 
            netFlow.compareTo(BigDecimal.ZERO) > 0 ? "净流入" : 
            (netFlow.compareTo(BigDecimal.ZERO) < 0 ? "净流出" : "平衡")));
        sheet.add(List.of(""));
        
        // 收入来源TOP10
        sheet.add(List.of("【收入来源TOP10（按交易对方）】"));
        sheet.add(List.of("排名", "收入来源", "收入金额", "交易笔数", "平均金额", "占比"));
        if (incomeResult != null) {
            Map<String, IncomeExpenseResult.CounterpartyStats> topIncome = getTopNIncomeSources(10);
            int rank = 1;
            for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topIncome.entrySet()) {
                IncomeExpenseResult.CounterpartyStats stats = entry.getValue();
                sheet.add(List.of(
                    String.valueOf(rank),
                    stats.getCounterparty(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
                ));
                rank++;
            }
        }
        sheet.add(List.of(""));
        
        // 支出去向TOP10
        sheet.add(List.of("【支出去向TOP10（按交易对方）】"));
        sheet.add(List.of("排名", "支出去向", "支出金额", "交易笔数", "平均金额", "占比"));
        if (expenseResult != null) {
            Map<String, IncomeExpenseResult.CounterpartyStats> topExpense = getTopNExpenseDestinations(10);
            int rank = 1;
            for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topExpense.entrySet()) {
                IncomeExpenseResult.CounterpartyStats stats = entry.getValue();
                sheet.add(List.of(
                    String.valueOf(rank),
                    stats.getCounterparty(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
                ));
                rank++;
            }
        }
        sheet.add(List.of(""));
        
        // 收入按交易类型统计
        sheet.add(List.of("【收入按交易类型统计】"));
        sheet.add(List.of("交易类型", "收入金额", "交易笔数", "平均金额", "占比"));
        if (incomeResult != null) {
            Map<String, IncomeExpenseResult.TradeTypeStats> tradeTypeStats = incomeResult.getTradeTypeStatsByAmount();
            for (Map.Entry<String, IncomeExpenseResult.TradeTypeStats> entry : tradeTypeStats.entrySet()) {
                IncomeExpenseResult.TradeTypeStats stats = entry.getValue();
                sheet.add(List.of(
                    stats.getTradeType(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
                ));
            }
        }
        sheet.add(List.of(""));
        
        // 支出按交易类型统计
        sheet.add(List.of("【支出按交易类型统计】"));
        sheet.add(List.of("交易类型", "支出金额", "交易笔数", "平均金额", "占比"));
        if (expenseResult != null) {
            Map<String, IncomeExpenseResult.TradeTypeStats> tradeTypeStats = expenseResult.getTradeTypeStatsByAmount();
            for (Map.Entry<String, IncomeExpenseResult.TradeTypeStats> entry : tradeTypeStats.entrySet()) {
                IncomeExpenseResult.TradeTypeStats stats = entry.getValue();
                sheet.add(List.of(
                    stats.getTradeType(),
                    stats.getAmount().toPlainString(),
                    String.valueOf(stats.getCount()),
                    stats.getAvgAmount().toPlainString(),
                    stats.getPercentage().setScale(2, RoundingMode.HALF_UP) + "%"
                ));
            }
        }
        
        return sheet;
    }

    /**
     * 获取收入来源TOP N（简化版，用于UI饼图）
     * @param n TOP数量
     * @param targetName 目标人员姓名，用于过滤掉目标人员本人
     */
    public Map<String, BigDecimal> getIncomeSourceMapForChart(int n, String targetName) {
        Map<String, BigDecimal> map = new java.util.LinkedHashMap<>();
        Map<String, IncomeExpenseResult.CounterpartyStats> topN = getTopNIncomeSources(n);
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topN.entrySet()) {
            String counterparty = entry.getKey();
            // 过滤掉目标人员本人
            if (sameName(targetName, counterparty)) {
                continue;
            }
            map.put(counterparty, entry.getValue().getAmount());
        }
        return map;
    }

    /**
     * 获取支出去向TOP N（简化版，用于UI饼图）
     * @param n TOP数量
     * @param targetName 目标人员姓名，用于过滤掉目标人员本人
     */
    public Map<String, BigDecimal> getExpenseMapForChart(int n, String targetName) {
        Map<String, BigDecimal> map = new java.util.LinkedHashMap<>();
        Map<String, IncomeExpenseResult.CounterpartyStats> topN = getTopNExpenseDestinations(n);
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topN.entrySet()) {
            String counterparty = entry.getKey();
            // 过滤掉目标人员本人
            if (sameName(targetName, counterparty)) {
                continue;
            }
            map.put(counterparty, entry.getValue().getAmount());
        }
        return map;
    }

    /**
     * 获取收入来源TOP N（包含完整统计信息，用于表格显示）
     * @param n TOP数量
     * @param targetName 目标人员姓名，用于过滤掉目标人员本人
     */
    public Map<String, IncomeExpenseResult.CounterpartyStats> getTopNIncomeSourcesWithStats(int n, String targetName) {
        Map<String, IncomeExpenseResult.CounterpartyStats> map = new java.util.LinkedHashMap<>();
        Map<String, IncomeExpenseResult.CounterpartyStats> topN = getTopNIncomeSources(n);
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topN.entrySet()) {
            String counterparty = entry.getKey();
            // 过滤掉目标人员本人
            if (targetName != null && targetName.equals(counterparty)) {
                continue;
            }
            map.put(counterparty, entry.getValue());
        }
        return map;
    }

    /**
     * 获取支出去向TOP N（包含完整统计信息，用于表格显示）
     * @param n TOP数量
     * @param targetName 目标人员姓名，用于过滤掉目标人员本人
     */
    public Map<String, IncomeExpenseResult.CounterpartyStats> getTopNExpenseDestinationsWithStats(int n, String targetName) {
        Map<String, IncomeExpenseResult.CounterpartyStats> map = new java.util.LinkedHashMap<>();
        Map<String, IncomeExpenseResult.CounterpartyStats> topN = getTopNExpenseDestinations(n);
        for (Map.Entry<String, IncomeExpenseResult.CounterpartyStats> entry : topN.entrySet()) {
            String counterparty = entry.getKey();
            // 过滤掉目标人员本人
            if (targetName != null && targetName.equals(counterparty)) {
                continue;
            }
            map.put(counterparty, entry.getValue());
        }
        return map;
    }

    /**
     * 获取收支对比数据（用于柱状图）
     * 返回一个包含收入、支出、差额的对比数据结构
     */
    public List<IncomeExpenseComparison> getIncomeExpenseComparison(int n) {
        List<IncomeExpenseComparison> comparisons = new ArrayList<>();
        
        if (incomeResult == null || expenseResult == null) {
            return comparisons;
        }
        
        // 合并收入和支出的交易对方
        Set<String> allCounterparties = new java.util.HashSet<>();
        allCounterparties.addAll(incomeResult.getCounterpartyStatsMap().keySet());
        allCounterparties.addAll(expenseResult.getCounterpartyStatsMap().keySet());
        
        // 计算每个交易对方的收支对比
        List<IncomeExpenseComparison> tempComparisons = new ArrayList<>();
        for (String counterparty : allCounterparties) {
            BigDecimal incomeAmount = BigDecimal.ZERO;
            int incomeCount = 0;
            BigDecimal expenseAmount = BigDecimal.ZERO;
            int expenseCount = 0;
            
            if (incomeResult.getCounterpartyStatsMap().containsKey(counterparty)) {
                IncomeExpenseResult.CounterpartyStats incomeStats = incomeResult.getCounterpartyStatsMap().get(counterparty);
                incomeAmount = incomeStats.getAmount();
                incomeCount = incomeStats.getCount();
            }
            
            if (expenseResult.getCounterpartyStatsMap().containsKey(counterparty)) {
                IncomeExpenseResult.CounterpartyStats expenseStats = expenseResult.getCounterpartyStatsMap().get(counterparty);
                expenseAmount = expenseStats.getAmount();
                expenseCount = expenseStats.getCount();
            }
            
            BigDecimal netFlow = incomeAmount.subtract(expenseAmount);
            
            tempComparisons.add(new IncomeExpenseComparison(
                counterparty, incomeAmount, incomeCount, expenseAmount, expenseCount, netFlow
            ));
        }
        
        // 按收支总额排序（收入+支出），取TOP N
        tempComparisons.sort((a, b) -> {
            BigDecimal totalA = a.incomeAmount.add(a.expenseAmount);
            BigDecimal totalB = b.incomeAmount.add(b.expenseAmount);
            return totalB.compareTo(totalA);
        });
        
        // 取TOP N
        for (int i = 0; i < Math.min(n, tempComparisons.size()); i++) {
            comparisons.add(tempComparisons.get(i));
        }
        
        return comparisons;
    }

    /**
     * 获取净流入/流出
     */
    public BigDecimal getNetFlow() {
        if (incomeResult == null || expenseResult == null) {
            return BigDecimal.ZERO;
        }
        return incomeResult.getTotalAmount().subtract(expenseResult.getTotalAmount());
    }

    /**
     * 获取收支汇总统计
     */
    public IncomeExpenseSummary getSummary() {
        if (incomeResult == null || expenseResult == null) {
            return new IncomeExpenseSummary(BigDecimal.ZERO, 0, BigDecimal.ZERO, 0, BigDecimal.ZERO);
        }
        
        BigDecimal avgIncome = incomeResult.getTotalCount() > 0 ?
            incomeResult.getTotalAmount().divide(BigDecimal.valueOf(incomeResult.getTotalCount()), 2, RoundingMode.HALF_UP) :
            BigDecimal.ZERO;
        
        BigDecimal avgExpense = expenseResult.getTotalCount() > 0 ?
            expenseResult.getTotalAmount().divide(BigDecimal.valueOf(expenseResult.getTotalCount()), 2, RoundingMode.HALF_UP) :
            BigDecimal.ZERO;
        
        return new IncomeExpenseSummary(
            incomeResult.getTotalAmount(),
            incomeResult.getTotalCount(),
            expenseResult.getTotalAmount(),
            expenseResult.getTotalCount(),
            getNetFlow(),
            avgIncome,
            avgExpense
        );
    }

    /**
     * 收支对比数据结构
     */
    public static class IncomeExpenseComparison {
        private final String counterparty;
        private final BigDecimal incomeAmount;
        private final int incomeCount;
        private final BigDecimal expenseAmount;
        private final int expenseCount;
        private final BigDecimal netFlow;

        public IncomeExpenseComparison(String counterparty, BigDecimal incomeAmount, int incomeCount,
                                        BigDecimal expenseAmount, int expenseCount, BigDecimal netFlow) {
            this.counterparty = counterparty;
            this.incomeAmount = incomeAmount;
            this.incomeCount = incomeCount;
            this.expenseAmount = expenseAmount;
            this.expenseCount = expenseCount;
            this.netFlow = netFlow;
        }

        public String getCounterparty() { return counterparty; }
        public BigDecimal getIncomeAmount() { return incomeAmount; }
        public int getIncomeCount() { return incomeCount; }
        public BigDecimal getExpenseAmount() { return expenseAmount; }
        public int getExpenseCount() { return expenseCount; }
        public BigDecimal getNetFlow() { return netFlow; }
        
        public boolean isNetInflow() { return netFlow.compareTo(BigDecimal.ZERO) > 0; }
        public boolean isNetOutflow() { return netFlow.compareTo(BigDecimal.ZERO) < 0; }
    }

    /**
     * 收支汇总数据结构
     */
    public static class IncomeExpenseSummary {
        private final BigDecimal totalIncome;
        private final int incomeCount;
        private final BigDecimal totalExpense;
        private final int expenseCount;
        private final BigDecimal netFlow;
        private final BigDecimal avgIncome;
        private final BigDecimal avgExpense;

        public IncomeExpenseSummary(BigDecimal totalIncome, int incomeCount, BigDecimal totalExpense,
                                    int expenseCount, BigDecimal netFlow) {
            this(totalIncome, incomeCount, totalExpense, expenseCount, netFlow, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        public IncomeExpenseSummary(BigDecimal totalIncome, int incomeCount, BigDecimal totalExpense,
                                    int expenseCount, BigDecimal netFlow, BigDecimal avgIncome, BigDecimal avgExpense) {
            this.totalIncome = totalIncome;
            this.incomeCount = incomeCount;
            this.totalExpense = totalExpense;
            this.expenseCount = expenseCount;
            this.netFlow = netFlow;
            this.avgIncome = avgIncome;
            this.avgExpense = avgExpense;
        }

        public BigDecimal getTotalIncome() { return totalIncome; }
        public int getIncomeCount() { return incomeCount; }
        public BigDecimal getTotalExpense() { return totalExpense; }
        public int getExpenseCount() { return expenseCount; }
        public BigDecimal getNetFlow() { return netFlow; }
        public BigDecimal getAvgIncome() { return avgIncome; }
        public BigDecimal getAvgExpense() { return avgExpense; }
        
        public boolean isNetInflow() { return netFlow.compareTo(BigDecimal.ZERO) > 0; }
    }

    // ==================== Getters ====================

    public IncomeExpenseResult getIncomeResult() {
        return incomeResult;
    }

    public IncomeExpenseResult getExpenseResult() {
        return expenseResult;
    }

    @Override
    public String getName() {
        return "收支分析";
    }

    @Override
    public AnalysisResult analyze(List<List<String>> data, AnalysisContext context) {
        AnalysisResult result = new AnalysisResult("收支分析");
        return result;
    }

    @Override
    public List<List<String>> getExportData() {
        return new ArrayList<>();
    }

    /** 姓名比对唯一出口：与全案姓名归一化同一口径（去空白/全角空格/零宽字符） */
    private static boolean sameName(String a, String b) {
        if (a == null || b == null) return false;
        return com.bankflow.util.DataFilterUtil.normalizePersonName(a)
                .equals(com.bankflow.util.DataFilterUtil.normalizePersonName(b));
    }
}