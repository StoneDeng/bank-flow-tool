package com.bankflow.analysis;

import com.bankflow.util.BankFlowLogger;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.TransactionClassifier;
import com.bankflow.util.DataFilterUtil;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;

/**
 * 异常交易检测服务 - 编排 AnomalyDetector 的调用和结果格式化
 */
public class AnomalyDetectionService {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AnomalyDetectionService.class);

    /** 异常交易导出表头（与页面表格列保持一致） */
    private static final List<String> ANOMALY_EXPORT_HEADER = Arrays.asList(
            "异常类型", "风险等级", "交易金额", "借贷标志", "交易时间", "关键信息", "描述");

    private final AnomalyDetector anomalyDetector;
    private final AnalysisResultHolder resultHolder;

    public AnomalyDetectionService(AnomalyDetector anomalyDetector, AnalysisResultHolder resultHolder) {
        this.anomalyDetector = anomalyDetector;
        this.resultHolder = resultHolder;
    }

    /**
     * 初始化异常检测器（设置表头列索引）
     */
    public void init(List<String> header) {
        anomalyDetector.init(header);
    }

    /**
     * 直接消费已解析的 TransactionRecord 列表（来自 store 的 deduplicatedTransactions）。
     * 优先于 analyze(rawData) 调用，避免重复解析。
     */
    public AnomalyResult analyzeFromRecords(List<TransactionRecord> records, String targetName,
                                  BigDecimal largeAmountThreshold, BigDecimal cashTransactionThreshold,
                                  int splittingTimeThreshold, BigDecimal splittingAmountThreshold,
                                  int frequentTransactionThreshold) {
        List<TransactionRecord> targetRecords = filterTargetRelatedRecords(records, targetName);
        return analyzeFromPreFilteredRecords(targetRecords, targetName,
                largeAmountThreshold, cashTransactionThreshold,
                splittingTimeThreshold, splittingAmountThreshold, frequentTransactionThreshold);
    }

    /**
     * 消费预过滤好的 targetRecords（自转账只保留"出"腿）。
     * 用于 FullAnalysisTask 批量预过滤后直接调用，省掉每人扫一遍全量。
     */
    public AnomalyResult analyzeFromPreFilteredRecords(List<TransactionRecord> targetRecords, String targetName,
                                  BigDecimal largeAmountThreshold, BigDecimal cashTransactionThreshold,
                                  int splittingTimeThreshold, BigDecimal splittingAmountThreshold,
                                  int frequentTransactionThreshold) {
        try {
            if (targetRecords == null || targetRecords.isEmpty()) {
                List<List<String>> emptyExportData = createEmptyExportData();
                resultHolder.setAnomalyResult(emptyExportData);
                return new AnomalyResult("", emptyExportData, 0, new ArrayList<>());
            }

            anomalyDetector.setLargeAmountThreshold(largeAmountThreshold);
            anomalyDetector.setSplittingThreshold(splittingTimeThreshold);
            anomalyDetector.setSplittingAmountThreshold(splittingAmountThreshold);
            anomalyDetector.setCashTransactionThreshold(cashTransactionThreshold);
            anomalyDetector.setFrequentTransactionThreshold(frequentTransactionThreshold);

            AnomalyDetector.AnomalyResult result = anomalyDetector.detectFromRecords(targetRecords);
            return formatResult(result, largeAmountThreshold, cashTransactionThreshold);
        } catch (Exception e) {
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            logger.error("异常检测（TransactionRecord）失败: " + message, e);
            List<List<String>> emptyExportData = createEmptyExportData();
            resultHolder.setAnomalyResult(emptyExportData);
            return AnomalyResult.failure(message);
        }
    }

    /** 按目标人员过滤 TransactionRecord（与 DataFilterUtil.filterTargetRelatedData 逻辑一致） */
    private List<TransactionRecord> filterTargetRelatedRecords(List<TransactionRecord> records, String targetName) {
        List<TransactionRecord> filtered = new ArrayList<>();
        if (records == null || records.isEmpty()) return filtered;

        String target = DataFilterUtil.normalizePersonName(targetName);
        for (TransactionRecord record : records) {
            if (record == null) continue;
            String name = DataFilterUtil.normalizePersonName(record.name);
            boolean isTargetRelated = name.contains(target);

            if (!isTargetRelated) continue;

            String counterparty = DataFilterUtil.normalizePersonName(record.counterparty);
            boolean isSelfTransfer = !counterparty.isEmpty() && counterparty.contains(target);

            if (isSelfTransfer) {
                // 方向判定唯一出口：TransactionClassifier
                if (TransactionClassifier.isOutflow(record)) {
                    filtered.add(record);
                }
            } else {
                filtered.add(record);
            }
        }
        return filtered;
    }

    /** 复用异常检测结果格式化逻辑 */
    private AnomalyResult formatResult(AnomalyDetector.AnomalyResult result,
                                       BigDecimal largeAmountThreshold, BigDecimal cashTransactionThreshold) {
        int total = result.getTotalAnomalyCount();

        if (total == 0) {
            List<List<String>> emptyExportData = createEmptyExportData();
            resultHolder.setAnomalyResult(emptyExportData);
            return new AnomalyResult("", emptyExportData, 0, new ArrayList<>());
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【异常交易检测】\n");
        sb.append("  发现异常：").append(total).append(" 条\n");

        // 按时间排序
        Comparator<AnomalyDetector.AnomalyTransaction> timeComparator = (a, b) -> {
            if (a.getTime() == null && b.getTime() == null) return 0;
            if (a.getTime() == null) return 1;
            if (b.getTime() == null) return -1;
            return a.getTime().compareTo(b.getTime());
        };
        result.getLargeAmountTransactions().sort(timeComparator);
        result.getSplittingTransactions().sort(timeComparator);
        result.getUnusualTimeTransactions().sort(timeComparator);
        result.getCashTransactionAnomalies().sort(timeComparator);
        result.getFrequentTransactions().sort(timeComparator);

        BigDecimal highRiskTransferThreshold = ConfigUtils.getHighRiskTransferThreshold();
        BigDecimal highRiskCashThreshold = BigDecimal.valueOf(ConfigUtils.getCashHighRiskThreshold());

        List<List<String>> exportData = new ArrayList<>();
        exportData.add(new ArrayList<>(ANOMALY_EXPORT_HEADER));

        Set<String> largeAndCashDedupSet = new HashSet<>();
        Set<String> splittingDedupSet = new HashSet<>();
        Set<String> unusualTimeDedupSet = new HashSet<>();
        Set<String> frequentDedupSet = new HashSet<>();

        int index = 1;
        int counterpartyIndex = anomalyDetector.getCounterpartyNameIndex();
        int debitCreditIndex = anomalyDetector.getDebitCreditIndex();
        int tradeSummaryIndex = anomalyDetector.getTradeTypeIndex();

        index = appendAnomaliesToResult(sb, exportData, index, "大额交易",
                result.getLargeAmountTransactions(), counterpartyIndex, debitCreditIndex, tradeSummaryIndex,
                largeAndCashDedupSet, a -> calculateRiskLevel(a.getAmount(), largeAmountThreshold, highRiskTransferThreshold));

        index = appendAnomaliesToResult(sb, exportData, index, "拆分交易", result.getSplittingTransactions(),
                counterpartyIndex, debitCreditIndex, tradeSummaryIndex, splittingDedupSet, a -> calculateRiskLevel(a.getAmount(), largeAmountThreshold, highRiskTransferThreshold));

        index = appendAnomaliesToResult(sb, exportData, index, "非常规时间交易",
                result.getUnusualTimeTransactions(), counterpartyIndex, debitCreditIndex, tradeSummaryIndex,
                unusualTimeDedupSet, a -> calculateRiskLevel(a.getAmount(), largeAmountThreshold, highRiskTransferThreshold));

        index = appendAnomaliesToResult(sb, exportData, index, "现金交易",
                result.getCashTransactionAnomalies(), counterpartyIndex, debitCreditIndex, tradeSummaryIndex,
                largeAndCashDedupSet, a -> {
                    String rowSummary = "";
                    String rowDebitCredit = "";
                    if (a.getOriginalRow() != null && !a.getOriginalRow().isEmpty()) {
                        List<String> row = a.getOriginalRow();
                        if (tradeSummaryIndex >= 0 && row.size() > tradeSummaryIndex) rowSummary = row.get(tradeSummaryIndex);
                        if (debitCreditIndex >= 0 && row.size() > debitCreditIndex) rowDebitCredit = row.get(debitCreditIndex);
                    }
                    boolean isDeposit = isDepositTransaction(rowSummary, rowDebitCredit);
                    BigDecimal riskAmount = a.getGroupTotalAmount() != null ? a.getGroupTotalAmount() : a.getAmount();
                    String baseRisk = calculateRiskLevel(riskAmount, cashTransactionThreshold, highRiskCashThreshold);
                    return isDeposit ? upgradeRiskLevel(baseRisk) : baseRisk;
                });

        index = appendAnomaliesToResult(sb, exportData, index, "高频交易", result.getFrequentTransactions(),
                counterpartyIndex, debitCreditIndex, tradeSummaryIndex, frequentDedupSet, a -> "低");

        resultHolder.setAnomalyResult(exportData);

        List<AnomalyDetector.AnomalyTransaction> allAnomalies = new ArrayList<>();
        allAnomalies.addAll(result.getLargeAmountTransactions());
        allAnomalies.addAll(result.getSplittingTransactions());
        allAnomalies.addAll(result.getUnusualTimeTransactions());
        allAnomalies.addAll(result.getCashTransactionAnomalies());
        allAnomalies.addAll(result.getFrequentTransactions());

        return new AnomalyResult(sb.toString(), exportData, total, allAnomalies);
    }

    // ======== 私有辅助方法 ========

    private List<List<String>> createEmptyExportData() {
        List<List<String>> emptyExportData = new ArrayList<>();
        emptyExportData.add(new ArrayList<>(ANOMALY_EXPORT_HEADER));
        return emptyExportData;
    }

    /**
     * 统一的异常交易结果追加方法
     */
    private int appendAnomaliesToResult(StringBuilder sb, List<List<String>> exportData, int startIndex,
                                        String type, List<AnomalyDetector.AnomalyTransaction> anomalies,
                                        int counterpartyIndex, int debitCreditIndex, int tradeSummaryIndex,
                                        Set<String> outputtedTransactions,
                                        Function<AnomalyDetector.AnomalyTransaction, String> riskCalculator) {
        if (anomalies.isEmpty()) return startIndex;

        sb.append("    • ").append(type).append("（").append(anomalies.size()).append("条）\n");
        int summaryCount = 0;
        int index = startIndex;

        for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
            // 先设置风险等级（确保即使被去重跳过，风险等级也已设置）
            String riskLevel = riskCalculator.apply(anomaly);
            anomaly.setRiskLevel(riskLevel);
            
            String uniqueKey = anomaly.getOriginalRow() != null
                    ? String.join("|", anomaly.getOriginalRow())
                    : anomaly.getName() + anomaly.getAmount();
            if (outputtedTransactions.contains(uniqueKey)) continue;
            outputtedTransactions.add(uniqueKey);

            String name = anomaly.getName() != null ? anomaly.getName() : "未知";
            BigDecimal amount = anomaly.getAmount();
            String amountStr = amount != null ? amount.toPlainString() : "未知";
            String time = anomaly.getTime() != null
                    ? anomaly.getTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) : "未知";
            String description = anomaly.getDescription() != null ? anomaly.getDescription() : "";

            String counterparty = "";
            String debitCredit = "";
            String tradeSummary = "";
            if (anomaly.getOriginalRow() != null && !anomaly.getOriginalRow().isEmpty()) {
                List<String> row = anomaly.getOriginalRow();
                if (counterpartyIndex >= 0 && row.size() > counterpartyIndex) counterparty = row.get(counterpartyIndex);
                if (debitCreditIndex >= 0 && row.size() > debitCreditIndex) debitCredit = row.get(debitCreditIndex);
                if (tradeSummaryIndex >= 0 && row.size() > tradeSummaryIndex) tradeSummary = row.get(tradeSummaryIndex);
            }

            anomaly.setCounterparty(counterparty);

            // 关键信息：与页面表格一致，根据异常类型动态展示
            String keyInfo = "";
            if ("大额交易".equals(type) || "拆分交易".equals(type)) {
                keyInfo = counterparty;
            } else if ("现金交易".equals(type)) {
                keyInfo = anomaly.getTradeBranch() != null ? anomaly.getTradeBranch() : "";
            }

            if (summaryCount++ < 5) {
                sb.append("      - ").append(name).append(" | ").append(amountStr)
                        .append("元 | ").append(riskLevel).append("风险\n");
            }

            exportData.add(Arrays.asList(
                    type, riskLevel, amountStr, debitCredit, time, keyInfo, description));
            index++;
        }

        if (anomalies.size() > 5) {
            sb.append("      ...（还有").append(anomalies.size() - 5).append("条）\n");
        }

        return index;
    }

    private String calculateRiskLevel(BigDecimal amount, BigDecimal mediumThreshold, BigDecimal highThreshold) {
        if (amount == null) return "未知";
        BigDecimal absAmount = amount.abs();
        if (absAmount.compareTo(highThreshold.multiply(ConfigUtils.getCriticalRiskMultiplier())) > 0) return "极高";
        if (absAmount.compareTo(highThreshold) > 0) return "高";
        if (absAmount.compareTo(mediumThreshold) > 0) return "中";
        return "低";
    }

    private boolean isDepositTransaction(String tradeSummary, String debitCredit) {
        Set<String> depositKeywords = ConfigUtils.getDepositCashKeywords();
        String keywordMatchMode = ConfigUtils.getKeywordMatchMode();

        if (tradeSummary != null && !tradeSummary.isEmpty()) {
            if (matchesKeywords(tradeSummary, depositKeywords, keywordMatchMode)) return true;
        }
        return "进".equals(debitCredit);
    }

    private boolean matchesKeywords(String text, Set<String> keywords, String matchMode) {
        if (text == null || text.isEmpty() || keywords == null || keywords.isEmpty()) return false;
        String lowerText = text.toLowerCase();
        for (String keyword : keywords) {
            String lowerKeyword = keyword.toLowerCase();
            if ("CONTAINS".equalsIgnoreCase(matchMode)) {
                if (lowerText.contains(lowerKeyword)) return true;
            } else {
                if (lowerText.equals(lowerKeyword)) return true;
            }
        }
        return false;
    }

    private String upgradeRiskLevel(String riskLevel) {
        switch (riskLevel) {
            case "低": return "中";
            case "中": return "高";
            case "高": return "极高";
            case "极高": return "极高";
            default: return riskLevel;
        }
    }

    // ======== 内部结果类 ========

    public static class AnomalyResult {
        private final String summary;
        private final List<List<String>> exportData;
        private final int totalCount;
        private final List<AnomalyDetector.AnomalyTransaction> anomalyTransactions;
        /** 是否成功完成检测（失败与“检测成功但无异常”必须区分，否则下游会把失败当成空结果） */
        private final boolean success;
        private final String errorMessage;

        public AnomalyResult(String summary, List<List<String>> exportData, int totalCount,
                             List<AnomalyDetector.AnomalyTransaction> anomalyTransactions) {
            this(summary, exportData, totalCount, anomalyTransactions, true, null);
        }

        public AnomalyResult(String summary, List<List<String>> exportData, int totalCount,
                             List<AnomalyDetector.AnomalyTransaction> anomalyTransactions,
                             boolean success, String errorMessage) {
            this.summary = summary;
            this.exportData = exportData;
            this.totalCount = totalCount;
            this.anomalyTransactions = anomalyTransactions;
            this.success = success;
            this.errorMessage = errorMessage;
        }

        /** 检测失败（异常抛出）的结果，供下游按 UNKNOWN 处理 */
        public static AnomalyResult failure(String errorMessage) {
            return new AnomalyResult("", new ArrayList<>(), 0, new ArrayList<>(), false, errorMessage);
        }

        public String getSummary() { return summary; }
        public List<List<String>> getExportData() { return exportData; }
        public int getTotalCount() { return totalCount; }
        public List<AnomalyDetector.AnomalyTransaction> getAnomalyTransactions() { return anomalyTransactions; }
        public boolean isSuccess() { return success; }
        public String getErrorMessage() { return errorMessage; }
    }
}
