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
import java.util.List;
import java.util.Map;

/**
 * 按人快照构建器：所有数据通过显式入参传入，不读取 Store、不做隐式回填。
 * 由调用方（分析任务 / 统计计算）按分组装配，{@link #build()} 产出只读的 {@link PersonAnalysis}。
 */
public final class PersonSnapshotBuilder {

    List<List<String>> fundFlowResult;
    List<FundPath> fundPaths;
    List<List<String>> relationshipResult;
    List<Relationship> relationships;
    TransactionCategoryAnalyzer.Summary categorySummary;
    List<TransactionRecord> subjectRecords;
    List<List<String>> anomalyResult;
    List<AnomalyTransaction> anomalyTransactions;
    boolean anomalyIndicesGlobal;
    Map<String, Integer> anomalyTypeCountMap;
    int highRiskTransactionCount;
    BigDecimal largeAmountTotal;
    BigDecimal cashAnomalyTotal;
    BigDecimal withdrawAnomalyTotal;
    BigDecimal totalIncome;
    BigDecimal totalExpense;
    BigDecimal totalTransactionAmount;
    int totalTransactionCount;
    Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
    Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap;
    ConcernMetrics concernMetrics;
    ConcernResult concernResult;
    String analysisRunId;
    String rulesetVersion;
    String metricSchemaVersion;
    int originalTotalTransactionCount;
    double top1CounterpartyRate;
    Map<String, BigDecimal> expenseMap;
    List<Map<String, Object>> accountProfileDataList;
    int relatedAccountCount;
    double concentrationRate;
    int circularPathCount;
    IncomeGapAnalyzer.Result incomeGapResult;
    boolean anomalyAnalysisSucceeded;
    List<BurstPeriod> burstPeriods;

    /** 资金流向 */
    public PersonSnapshotBuilder fundFlow(List<List<String>> export, List<FundPath> paths) {
        this.fundFlowResult = export;
        this.fundPaths = paths;
        return this;
    }

    /** 关联关系 + 交易类型统计口径 */
    public PersonSnapshotBuilder relationship(List<List<String>> export, List<Relationship> rels,
                                              TransactionCategoryAnalyzer.Summary summary) {
        this.relationshipResult = export;
        this.relationships = rels;
        this.categorySummary = summary;
        return this;
    }

    /** 本主体本方流水（手工分类刷新复用） */
    public PersonSnapshotBuilder subjectRecords(List<TransactionRecord> records) {
        this.subjectRecords = records;
        return this;
    }

    /** 异常检测结果 + 类别计数 + 成功标志 + 爆发期 */
    public PersonSnapshotBuilder anomaly(List<List<String>> export, List<AnomalyTransaction> txns,
                                         boolean indicesGlobal, Map<String, Integer> typeCounts,
                                         boolean succeeded, List<BurstPeriod> bursts) {
        this.anomalyResult = export;
        this.anomalyTransactions = txns;
        this.anomalyIndicesGlobal = indicesGlobal;
        this.anomalyTypeCountMap = typeCounts;
        this.anomalyAnalysisSucceeded = succeeded;
        this.burstPeriods = bursts;
        return this;
    }

    /** 异常交易金额与高风险笔数、循环路径数（统计计算产出的异常口径） */
    public PersonSnapshotBuilder anomalyStats(AnomalyStats stats) {
        this.anomalyTypeCountMap = stats.typeCountMap;
        this.highRiskTransactionCount = stats.highRiskTransactionCount;
        this.largeAmountTotal = stats.largeAmountTotal;
        this.cashAnomalyTotal = stats.cashAnomalyTotal;
        this.withdrawAnomalyTotal = stats.withdrawAnomalyTotal;
        this.circularPathCount = stats.circularPathCount;
        return this;
    }

    /** 单人收支总量口径 */
    public PersonSnapshotBuilder totals(Totals totals) {
        this.totalIncome = totals.totalIncome;
        this.totalExpense = totals.totalExpense;
        this.totalTransactionAmount = totals.totalAmount;
        this.totalTransactionCount = totals.transactionCount;
        this.originalTotalTransactionCount = totals.originalTransactionCount;
        return this;
    }

    /** 收支明细与对手方统计口径 */
    public PersonSnapshotBuilder incomeExpenseBundle(IncomeExpenseBundle bundle) {
        this.expenseMap = bundle.expenseMap;
        this.incomeStatsMap = bundle.incomeStatsMap;
        this.expenseStatsMap = bundle.expenseStatsMap;
        return this;
    }

    /** 风险关注点结果与版本口径 */
    public PersonSnapshotBuilder concern(ConcernMetrics metrics, ConcernResult result, String runId,
                                         String rulesetVer, String schemaVer) {
        this.concernMetrics = metrics;
        this.concernResult = result;
        this.analysisRunId = runId;
        this.rulesetVersion = rulesetVer;
        this.metricSchemaVersion = schemaVer;
        return this;
    }

    /** 统计指标 */
    public PersonSnapshotBuilder metrics(int relatedAccounts, double concentration, double top1Rate,
                                         int circularPaths) {
        this.relatedAccountCount = relatedAccounts;
        this.concentrationRate = concentration;
        this.top1CounterpartyRate = top1Rate;
        this.circularPathCount = circularPaths;
        return this;
    }

    /** 账户画像 */
    public PersonSnapshotBuilder accountProfile(List<Map<String, Object>> dataList) {
        this.accountProfileDataList = dataList;
        return this;
    }

    /** 收支缺口 */
    public PersonSnapshotBuilder incomeGap(IncomeGapAnalyzer.Result gap) {
        this.incomeGapResult = gap;
        return this;
    }

    /** 以既有快照为基线复制全部字段，用于手工分类刷新后按人替换 Map 值 */
    public PersonSnapshotBuilder copyOf(PersonAnalysis src) {
        this.fundFlowResult = src.getFundFlowResult();
        this.fundPaths = src.getFundPaths();
        this.relationshipResult = src.getRelationshipResult();
        this.relationships = src.getRelationships();
        this.categorySummary = src.getCategorySummary();
        this.subjectRecords = src.getSubjectRecords();
        this.anomalyResult = src.getAnomalyResult();
        this.anomalyTransactions = src.getAnomalyTransactions();
        this.anomalyIndicesGlobal = src.isAnomalyIndicesGlobal();
        this.anomalyTypeCountMap = src.getAnomalyTypeCountMap();
        this.highRiskTransactionCount = src.getHighRiskTransactionCount();
        this.largeAmountTotal = src.getLargeAmountTotal();
        this.cashAnomalyTotal = src.getCashAnomalyTotal();
        this.withdrawAnomalyTotal = src.getWithdrawAnomalyTotal();
        this.totalIncome = src.getTotalIncome();
        this.totalExpense = src.getTotalExpense();
        this.totalTransactionAmount = src.getTotalTransactionAmount();
        this.totalTransactionCount = src.getTotalTransactionCount();
        this.incomeStatsMap = src.getIncomeStatsMap();
        this.expenseStatsMap = src.getExpenseStatsMap();
        this.concernMetrics = src.getConcernMetrics();
        this.concernResult = src.getConcernResult();
        this.analysisRunId = src.getAnalysisRunId();
        this.rulesetVersion = src.getRulesetVersion();
        this.metricSchemaVersion = src.getMetricSchemaVersion();
        this.originalTotalTransactionCount = src.getOriginalTotalTransactionCount();
        this.top1CounterpartyRate = src.getTop1CounterpartyRate();
        this.expenseMap = src.getExpenseMap();
        this.accountProfileDataList = src.getAccountProfileDataList();
        this.relatedAccountCount = src.getRelatedAccountCount();
        this.concentrationRate = src.getConcentrationRate();
        this.circularPathCount = src.getCircularPathCount();
        this.incomeGapResult = src.getIncomeGapResult();
        this.anomalyAnalysisSucceeded = src.isAnomalyAnalysisSucceeded();
        this.burstPeriods = src.getBurstPeriods();
        return this;
    }

    /** 手工分类刷新后单独覆盖分类口径 */
    public PersonSnapshotBuilder categorySummary(TransactionCategoryAnalyzer.Summary summary) {
        this.categorySummary = summary;
        return this;
    }

    public PersonAnalysis build() {
        return new PersonAnalysis(this);
    }
}
