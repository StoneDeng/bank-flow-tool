package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 分析服务类 - 分析器调度器（瘦门面层）
 * 负责持有各专业分析器与子服务，并将业务编排委托给子服务。
 *
 * 子服务分工：
 * - FundFlowService        : 资金流向追踪
 * - RelationshipService    : 关联人分析
 * - AnomalyDetectionService: 异常交易检测
 * - AccountProfileService  : 账户画像
 *
 * 表格类结果缓存直接由本类持有，不再经过独立的结果缓存类：
 * 分析期按人结果由各服务的返回值（Result）传递，避免共享缓存被多人并行分析互相覆盖。
 */
public class AnalysisService implements BankFlowAnalyzer {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AnalysisService.class);

    // ======== 基础分析器 ========
    private final BasicFlowAnalyzer basicAnalyzer;
    private final FundFlowAnalyzer fundFlowAnalyzer;
    private final RelationshipAnalyzer relationshipAnalyzer;
    private final IncomeExpenseAnalyzer incomeExpenseAnalyzer;

    // ======== 表格类结果缓存 ========
    private Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
    private Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> expenseStatsMap;

    // ======== 子服务 ========
    private final FundFlowService fundFlowService;
    private final RelationshipService relationshipService;
    private final AnomalyDetectionService anomalyDetectionService;
    private final AccountProfileService accountProfileService;

    public AnalysisService() {
        this.basicAnalyzer = new BasicFlowAnalyzer();
        this.fundFlowAnalyzer = new FundFlowAnalyzer();
        this.relationshipAnalyzer = new RelationshipAnalyzer();
        this.incomeExpenseAnalyzer = new IncomeExpenseAnalyzer();
        AnomalyDetector anomalyDetector = new AnomalyDetector();

        // 初始化子服务
        this.fundFlowService = new FundFlowService(fundFlowAnalyzer);
        this.relationshipService = new RelationshipService(relationshipAnalyzer);
        this.anomalyDetectionService = new AnomalyDetectionService(anomalyDetector);
        this.accountProfileService = new AccountProfileService();

        logger.info("AnalysisService 初始化完成");
    }

    // ======== 子服务访问 ========

    public RelationshipService getRelationshipService() {
        return relationshipService;
    }

    public AccountProfileService getAccountProfileService() {
        return accountProfileService;
    }

    // ======== 初始化 / 清理 ========

    /**
     * 初始化各分析器的表头列索引
     */
    public void initAnalyzers(List<String> header) {
        fundFlowAnalyzer.init(header);
        relationshipAnalyzer.init(header);
        anomalyDetectionService.init(header);
        logger.debug("分析器初始化完成");
    }

    public void clearResults() {
        incomeStatsMap = null;
        expenseStatsMap = null;

        if (fundFlowAnalyzer != null) fundFlowAnalyzer.clear();
        if (relationshipAnalyzer != null) relationshipAnalyzer.clear();
        if (basicAnalyzer != null) basicAnalyzer.clear();
        if (incomeExpenseAnalyzer != null) incomeExpenseAnalyzer.clear();

        logger.info("分析结果已清除");
    }

    // ======== BankFlowAnalyzer 接口实现 ========

    @Override
    public void setAmountThreshold(double amountThreshold) {
        basicAnalyzer.setAmountThreshold(amountThreshold);
    }

    @Override
    public void setProgressUpdater(BiConsumer<Integer, String> updater) {
        basicAnalyzer.setProgressUpdater(updater);
    }

    @Override
    public void analyzeWithProgress(List<List<String>> mergedData) {
        basicAnalyzer.analyzeWithProgress(mergedData);
    }

    /**
     * 基础统计分析（TransactionRecord 版本）。
     * 直接消费 store 中已解析的强类型交易记录，避免重复解析 rawData。
     */
    public void analyzeFromRecords(List<TransactionRecord> records) {
        basicAnalyzer.analyzeFromRecords(records);
    }

    @Override
    public Map<String, Object> getAnalysisResult() {
        return basicAnalyzer.getAnalysisResult();
    }

    // ======== 收支分析（薄代理） ========

    public void analyzeIncomeExpense(List<TransactionRecord> records, String targetName) {
        incomeExpenseAnalyzer.analyze(records);
        incomeStatsMap = incomeExpenseAnalyzer.getTopNIncomeSourcesWithStats(10, targetName);
        expenseStatsMap = incomeExpenseAnalyzer.getTopNExpenseDestinationsWithStats(10, targetName);
    }

    public Map<String, BigDecimal> getExpenseMapForChart(int topN, String targetName) {
        return incomeExpenseAnalyzer.getExpenseMapForChart(topN, targetName);
    }

    public Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() {
        return incomeStatsMap;
    }

    public Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() {
        return expenseStatsMap;
    }

    /**
     * 筛选与目标人员相关的数据行（委托给 DataFilterUtil）
     */
    public static List<List<String>> filterTargetRelatedData(List<List<String>> data, String targetName) {
        return DataFilterUtil.filterTargetRelatedData(data, targetName);
    }
}
