package com.bankflow.analysis.result;

import com.bankflow.analysis.AnomalyDetector.AnomalyTransaction;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.analysis.TransactionCategoryAnalyzer;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.ConcernResult;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 按人分析快照：由 {@link PersonSnapshotBuilder} 用显式入参构建，构建完成后不再写入。
 * <p>
 * 浅不可变：集合一律用 {@code Collections.unmodifiable*} 包装，不做深拷贝（元素对象仍与调用方共享）。
 * 只读语义用于保证切换主体时不会再有人改到已缓存的结果。
 */
public final class PersonAnalysis {

    // 资金流向
    private final List<List<String>> fundFlowResult;
    private final List<FundPath> fundPaths;

    // 关联关系
    private final List<List<String>> relationshipResult;
    private final List<Relationship> relationships;
    private final TransactionCategoryAnalyzer.Summary categorySummary;
    /** 本主体的本方流水（分析时已按完整姓名/别名过滤），手工分类刷新直接复用 */
    private final List<TransactionRecord> subjectRecords;

    // 异常交易
    private final List<List<String>> anomalyResult;
    private final List<AnomalyTransaction> anomalyTransactions;
    /** 异常行号是否为全局行号（true=基于 TransactionRecord 检测，行号已是去重后全局索引） */
    private final boolean anomalyIndicesGlobal;
    private final Map<String, Integer> anomalyTypeCountMap;
    private final int highRiskTransactionCount;
    private final BigDecimal largeAmountTotal;
    private final BigDecimal cashAnomalyTotal;
    private final BigDecimal withdrawAnomalyTotal;

    // 收支分析
    private final BigDecimal totalIncome;
    private final BigDecimal totalExpense;
    private final BigDecimal totalTransactionAmount;
    private final int totalTransactionCount;
    private final Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
    private final Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap;

    // 风险关注点
    private final ConcernMetrics concernMetrics;
    private final ConcernResult concernResult;
    private final String analysisRunId;
    private final String rulesetVersion;
    private final String metricSchemaVersion;
    private final int originalTotalTransactionCount;
    private final double top1CounterpartyRate;

    // 收支来源（用于概览图表）
    private final Map<String, BigDecimal> expenseMap;

    // 账户画像
    private final List<Map<String, Object>> accountProfileDataList;

    // 统计指标
    private final int relatedAccountCount;
    private final double concentrationRate;
    private final int circularPathCount;

    /** 本人收支缺口结果 */
    private final IncomeGapAnalyzer.Result incomeGapResult;

    /** 异常检测是否成功（失败时异常类关注点按 UNKNOWN 处理） */
    private final boolean anomalyAnalysisSucceeded;

    /** 爆发期（分析阶段一次性计算，规则层只读） */
    private final List<BurstPeriod> burstPeriods;

    PersonAnalysis(PersonSnapshotBuilder b) {
        this.fundFlowResult = immutableList(b.fundFlowResult);
        this.fundPaths = immutableList(b.fundPaths);
        this.relationshipResult = immutableList(b.relationshipResult);
        this.relationships = immutableList(b.relationships);
        this.categorySummary = b.categorySummary;
        this.subjectRecords = immutableList(b.subjectRecords);
        this.anomalyResult = immutableList(b.anomalyResult);
        this.anomalyTransactions = immutableList(b.anomalyTransactions);
        this.anomalyIndicesGlobal = b.anomalyIndicesGlobal;
        this.anomalyTypeCountMap = immutableMap(b.anomalyTypeCountMap);
        this.highRiskTransactionCount = b.highRiskTransactionCount;
        this.largeAmountTotal = b.largeAmountTotal;
        this.cashAnomalyTotal = b.cashAnomalyTotal;
        this.withdrawAnomalyTotal = b.withdrawAnomalyTotal;
        this.totalIncome = b.totalIncome;
        this.totalExpense = b.totalExpense;
        this.totalTransactionAmount = b.totalTransactionAmount;
        this.totalTransactionCount = b.totalTransactionCount;
        this.incomeStatsMap = immutableMap(b.incomeStatsMap);
        this.expenseStatsMap = immutableMap(b.expenseStatsMap);
        this.concernMetrics = b.concernMetrics;
        this.concernResult = b.concernResult;
        this.analysisRunId = b.analysisRunId;
        this.rulesetVersion = b.rulesetVersion;
        this.metricSchemaVersion = b.metricSchemaVersion;
        this.originalTotalTransactionCount = b.originalTotalTransactionCount;
        this.top1CounterpartyRate = b.top1CounterpartyRate;
        this.expenseMap = immutableMap(b.expenseMap);
        this.accountProfileDataList = immutableList(b.accountProfileDataList);
        this.relatedAccountCount = b.relatedAccountCount;
        this.concentrationRate = b.concentrationRate;
        this.circularPathCount = b.circularPathCount;
        this.incomeGapResult = b.incomeGapResult;
        this.anomalyAnalysisSucceeded = b.anomalyAnalysisSucceeded;
        this.burstPeriods = immutableList(b.burstPeriods);
    }

    private static <T> List<T> immutableList(List<T> v) {
        return v == null ? null : Collections.unmodifiableList(v);
    }

    private static <K, V> Map<K, V> immutableMap(Map<K, V> v) {
        return v == null ? null : Collections.unmodifiableMap(v);
    }

    public List<List<String>> getFundFlowResult() { return fundFlowResult; }
    public List<FundPath> getFundPaths() { return fundPaths; }
    public List<List<String>> getRelationshipResult() { return relationshipResult; }
    public List<Relationship> getRelationships() { return relationships; }
    public TransactionCategoryAnalyzer.Summary getCategorySummary() { return categorySummary; }
    public List<TransactionRecord> getSubjectRecords() { return subjectRecords; }
    public List<List<String>> getAnomalyResult() { return anomalyResult; }
    public List<AnomalyTransaction> getAnomalyTransactions() { return anomalyTransactions; }
    public boolean isAnomalyIndicesGlobal() { return anomalyIndicesGlobal; }
    public Map<String, Integer> getAnomalyTypeCountMap() { return anomalyTypeCountMap; }
    public int getHighRiskTransactionCount() { return highRiskTransactionCount; }
    public BigDecimal getLargeAmountTotal() { return largeAmountTotal; }
    public BigDecimal getCashAnomalyTotal() { return cashAnomalyTotal; }
    public BigDecimal getWithdrawAnomalyTotal() { return withdrawAnomalyTotal; }
    public BigDecimal getTotalIncome() { return totalIncome; }
    public BigDecimal getTotalExpense() { return totalExpense; }
    public BigDecimal getTotalTransactionAmount() { return totalTransactionAmount; }
    public int getTotalTransactionCount() { return totalTransactionCount; }
    public Map<String, IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() { return incomeStatsMap; }
    public Map<String, IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() { return expenseStatsMap; }
    public ConcernMetrics getConcernMetrics() { return concernMetrics; }
    public ConcernResult getConcernResult() { return concernResult; }
    public String getAnalysisRunId() { return analysisRunId; }
    public String getRulesetVersion() { return rulesetVersion; }
    public String getMetricSchemaVersion() { return metricSchemaVersion; }
    public int getOriginalTotalTransactionCount() { return originalTotalTransactionCount; }
    public double getTop1CounterpartyRate() { return top1CounterpartyRate; }
    public Map<String, BigDecimal> getExpenseMap() { return expenseMap; }
    public List<Map<String, Object>> getAccountProfileDataList() { return accountProfileDataList; }
    public int getRelatedAccountCount() { return relatedAccountCount; }
    public double getConcentrationRate() { return concentrationRate; }
    public int getCircularPathCount() { return circularPathCount; }
    public IncomeGapAnalyzer.Result getIncomeGapResult() { return incomeGapResult; }
    public boolean isAnomalyAnalysisSucceeded() { return anomalyAnalysisSucceeded; }
    public List<BurstPeriod> getBurstPeriods() { return burstPeriods; }
}
