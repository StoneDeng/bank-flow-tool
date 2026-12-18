package com.bankflow.analysis.batch;

import com.bankflow.analysis.AnalysisResultHolder;
import com.bankflow.analysis.AnomalyDetectionService;
import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.analysis.FundFlowService;
import com.bankflow.analysis.RelationshipAnalyzer;
import com.bankflow.analysis.RelationshipService;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;

import java.math.BigDecimal;
import java.util.List;

/**
 * 每人分析批量单元。
 * <p>
 * 把原 {@code FullAnalysisTask} 里内联的「资金流向 → 关联关系 → 异常检测」三段并行计算收进分析层。
 * 每个线程复用一个 {@link FundFlowAnalyzer}（交易索引按数据引用缓存，全量数据只构建一次），
 * 其余分析器与服务按人新建，与改造前同一调用顺序、同一异常捕获口径。
 */
public class PersonAnalysisBatch {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(PersonAnalysisBatch.class);

    private final List<String> headers;
    private final int depth;
    private final BigDecimal fundFlowAnchorThreshold;
    private final BigDecimal largeAmountThreshold;
    private final BigDecimal cashTransactionThreshold;
    private final int splittingTimeThreshold;
    private final BigDecimal splittingAmountThreshold;
    private final int frequentTransactionThreshold;

    /** 每线程复用一个资金流向分析器：交易索引按数据引用缓存，同线程全量数据只构建一次 */
    private final ThreadLocal<FundFlowAnalyzer> fundFlowAnalyzer;

    public PersonAnalysisBatch(List<String> headers, int depth, BigDecimal fundFlowAnchorThreshold,
                               BigDecimal largeAmountThreshold, BigDecimal cashTransactionThreshold,
                               int splittingTimeThreshold, BigDecimal splittingAmountThreshold,
                               int frequentTransactionThreshold) {
        this.headers = headers;
        this.depth = depth;
        this.fundFlowAnchorThreshold = fundFlowAnchorThreshold;
        this.largeAmountThreshold = largeAmountThreshold;
        this.cashTransactionThreshold = cashTransactionThreshold;
        this.splittingTimeThreshold = splittingTimeThreshold;
        this.splittingAmountThreshold = splittingAmountThreshold;
        this.frequentTransactionThreshold = frequentTransactionThreshold;
        this.fundFlowAnalyzer = ThreadLocal.withInitial(() -> {
            FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
            analyzer.init(headers);
            return analyzer;
        });
    }

    /**
     * 计算单个人员的分析结果。
     *
     * @param person             目标人员
     * @param allRecords         全量流水（资金流向需要完整对手链做多级追踪）
     * @param preTargetRecords   该人员的预过滤流水（关联关系与异常检测共用）
     */
    public Result analyze(String person, List<TransactionRecord> allRecords,
                          List<TransactionRecord> preTargetRecords) {
        AnalysisResultHolder dummyHolder = new AnalysisResultHolder();
        FundFlowService ffService = new FundFlowService(fundFlowAnalyzer.get(), dummyHolder);

        RelationshipAnalyzer relAnalyzer = new RelationshipAnalyzer();
        relAnalyzer.init(headers);
        RelationshipService relService = new RelationshipService(relAnalyzer, dummyHolder);

        AnomalyDetector anomalyDetector = new AnomalyDetector();
        anomalyDetector.init(headers);
        AnomalyDetectionService anomalyService = new AnomalyDetectionService(anomalyDetector, dummyHolder);

        Result result = new Result(person);
        try {
            // FundFlowService 拿全量 allRecords，ThreadLocal 缓存 transactionMap，同线程只构建一次
            result.fundFlowResult =
                    ffService.analyzeFromRecords(allRecords, person, depth, fundFlowAnchorThreshold);

            result.relationshipResult =
                    relService.analyzeFromPreFilteredRecords(preTargetRecords, person);

            result.anomalyResult = anomalyService.analyzeFromPreFilteredRecords(
                    preTargetRecords, person, largeAmountThreshold, cashTransactionThreshold,
                    splittingTimeThreshold, splittingAmountThreshold, frequentTransactionThreshold
            );
            result.anomalyIndicesGlobal = true;
        } catch (Exception e) {
            result.error = e;
            log.warning(person + " 并行分析失败: " + e.getMessage());
        }
        return result;
    }

    /** 单人并行分析结果容器（原 FullAnalysisTask.PersonTaskResult） */
    public static class Result {
        public final String personName;
        public FundFlowService.FundFlowResult fundFlowResult;
        public RelationshipService.RelationshipResult relationshipResult;
        public AnomalyDetectionService.AnomalyResult anomalyResult;
        /** 异常行号是否为全局行号（基于 TransactionRecord 检测时为 true） */
        public boolean anomalyIndicesGlobal = false;
        public Exception error;

        public Result(String personName) {
            this.personName = personName;
        }
    }
}
