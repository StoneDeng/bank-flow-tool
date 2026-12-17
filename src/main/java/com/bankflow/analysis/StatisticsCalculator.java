package com.bankflow.analysis;

import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.concern.ConcernContext;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.ConcernResult;
import com.bankflow.risk.concern.ConcernRuleEngine;
import com.bankflow.risk.concern.DefaultConcernRules;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 统计计算器
 * 负责：基础统计、异常分类统计、风险评估、收支分析、账户画像、时间维度分析
 */
public class StatisticsCalculator {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(StatisticsCalculator.class);

    // 预编译年月格式器（避免逐行重复创建 DateTimeFormatter）
    private static final DateTimeFormatter YEAR_MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    private final AnalysisResultStore resultStore;
    private final AnalysisService analysisEngine;
    /** 分类阶段已算好的本人内部划转结果；非空时收支缺口直接复用，不再重算 */
    private InternalTransferAnalyzer.Result precomputedOwnTransfers;

    public StatisticsCalculator(AnalysisResultStore resultStore, AnalysisService analysisEngine) {
        this.resultStore = resultStore;
        this.analysisEngine = analysisEngine;
    }

    /**
     * 收支缺口每人只算一次并落入 store，关注规则侧只读结果，避免另起一套口径。
     * 工资/理财对手方判定与家庭资产页共用同一分类工具。
     */
    private void computeIncomeGapOnce(String targetPerson, List<TransactionRecord> personAll) {
        try {
            com.bankflow.util.FamilyFlowClassifier.Result classified =
                    com.bankflow.util.FamilyFlowClassifier.classify(personAll);
            // 分类阶段只算了"不排除工资对手方"的配对结果；收支缺口还要按其工资集合重算规则②，
            // 复用同一份规则①配对，避免完整 analyze 再跑一遍
            InternalTransferAnalyzer.Result gapTransfers = precomputedOwnTransfers != null
                    ? InternalTransferAnalyzer.withSalaryExclusion(
                            precomputedOwnTransfers, targetPerson, personAll, classified.salaryCpFlows.keySet())
                    : null;
            IncomeGapAnalyzer.Result gap = IncomeGapAnalyzer.analyze(
                    targetPerson, personAll,
                    classified.salaryCpFlows, classified.investCpFlows,
                    resultStore.getTaxIncomeRecords(),
                    resultStore.getPropertyRecords(),
                    resultStore.getVehicleRecords(),
                    resultStore.getCategorySummary(),
                    gapTransfers);
            resultStore.setIncomeGapResult(gap);
        } catch (Exception e) {
            log.warn("收支缺口计算失败，收入相关关注点按无法判断处理：" + e.getMessage());
            resultStore.setIncomeGapResult(null);
        }
    }

    /**
     * 执行统计计算与关注点装配（强类型记录入口，优先使用）。
     */
    public void calculateFromRecords(List<TransactionRecord> allRecords, String targetPerson,
                                     int incomeTopN, int expenseTopN) {
        if (allRecords == null || allRecords.isEmpty()) {
            return;
        }
        List<TransactionRecord> targetRelated = DataFilterUtil.filterTargetRelatedRecords(allRecords, targetPerson);
        List<TransactionRecord> personAll = DataFilterUtil.filterRecordsByName(allRecords, targetPerson);
        calculateFromPreFilteredRecords(targetPerson, targetRelated, personAll, incomeTopN, expenseTopN);
    }

    /**
     * 消费预过滤好的 records：targetRelated（自转账只保留"出"腿）+ personAll（保留自转账双腿）。
     * 用于 FullAnalysisTask 批量预过滤后直接调用，省掉每人扫一遍全量。
     */
    public void calculateFromPreFilteredRecords(String targetPerson,
                                                List<TransactionRecord> targetRelated,
                                                List<TransactionRecord> personAll,
                                                int incomeTopN, int expenseTopN) {
        calculateFromPreFilteredRecords(targetPerson, targetRelated, personAll,
                incomeTopN, expenseTopN, null);
    }

    /**
     * @param ownTransfers 分类阶段已算好的本人内部划转结果；传入后收支缺口不再重算
     */
    public void calculateFromPreFilteredRecords(String targetPerson,
                                                List<TransactionRecord> targetRelated,
                                                List<TransactionRecord> personAll,
                                                int incomeTopN, int expenseTopN,
                                                InternalTransferAnalyzer.Result ownTransfers) {
        this.precomputedOwnTransfers = ownTransfers;
        if (targetRelated == null || targetRelated.isEmpty() || personAll == null) {
            return;
        }

        // 供关注规则取主体与本人流水：房产按本人套数统计、结论按本人流水计算
        resultStore.setTargetPerson(targetPerson);
        resultStore.setSubjectTransactions(personAll);

        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        BigDecimal totalAmount = BigDecimal.ZERO;
        int transactionCount = personAll.size();

        // 单一数据源、单次遍历统计人员收支
        for (TransactionRecord record : personAll) {
            if (record == null) continue;
            BigDecimal amount = record.amount != null ? record.amount.abs() : BigDecimal.ZERO;
            totalAmount = totalAmount.add(amount);

            if (TransactionClassifier.isInflow(record)) {
                totalIncome = totalIncome.add(amount);
            } else if (TransactionClassifier.isOutflow(record)) {
                totalExpense = totalExpense.add(amount);
            }
        }

        resultStore.setTotalIncome(totalIncome);
        resultStore.setTotalExpense(totalExpense);
        resultStore.setTotalTransactionAmount(totalAmount);
        resultStore.setTotalTransactionCount(transactionCount);
        log.info("[StatisticsCalculator] " + targetPerson + " 总收入=" + totalIncome + " 总支出=" + totalExpense + " 交易笔数=" + transactionCount);
        resultStore.setOriginalTotalTransactionAmount(totalAmount);
        resultStore.setOriginalTotalTransactionCount(transactionCount);

        // 先算画像/分类/集中度并写入 store，再算收支缺口和关注点，避免读取空值或上一人的数据
        calculateAccountProfileAndTimeDimension(targetPerson, personAll, incomeTopN, expenseTopN, targetRelated);
        computeIncomeGapOnce(targetPerson, personAll);
        calculateAnomalyStatisticsAndConcerns(targetPerson, personAll);
    }

    /**
     * 手工分类调整后就地刷新：分类变化只影响集中度、收支缺口与关注点；
     * 收支明细 / 账户画像 / 时间维度与分类无关，保留已有结果，避免重复构建。
     * 与完整统计复用同一批私有实现，口径不变。
     */
    public void recalculateClassificationDependent(String targetPerson,
                                                   List<TransactionRecord> personAll,
                                                   InternalTransferAnalyzer.Result ownTransfers) {
        this.precomputedOwnTransfers = ownTransfers;
        if (personAll == null || personAll.isEmpty()) return;
        resultStore.setTargetPerson(targetPerson);
        resultStore.setSubjectTransactions(personAll);

        AccountProfileService.SubjectConcentration concentration =
                analysisEngine.getAccountProfileService().calculateSubjectConcentration(
                        resultStore.getCategorySummary());
        resultStore.setConcentrationRate(concentration.top3Rate * 100);
        resultStore.setTop1CounterpartyRate(concentration.top1Rate * 100);
        resultStore.setSubjectConcentration(concentration);

        computeIncomeGapOnce(targetPerson, personAll);
        calculateAnomalyStatisticsAndConcerns(targetPerson, personAll);
    }

    /** 异常分类统计 + 关注点结果（两种入口共用） */
    private void calculateAnomalyStatisticsAndConcerns(String targetPerson, List<TransactionRecord> personAll) {
        Map<String, Integer> anomalyTypeCountMap = new LinkedHashMap<>();

        // 统一消费强类型异常交易，避免再解析二维导出表造成重复统计
        List<AnomalyDetector.AnomalyTransaction> anomalyTransactions = resultStore.getAnomalyTransactions();
        if (anomalyTransactions == null) {
            anomalyTransactions = new ArrayList<>();
        }

        BigDecimal largeAmountTotal = BigDecimal.ZERO;
        BigDecimal cashAnomalyTotal = BigDecimal.ZERO;
        BigDecimal withdrawAnomalyTotal = BigDecimal.ZERO;
        int highRiskCount = 0;

        for (AnomalyDetector.AnomalyTransaction txn : anomalyTransactions) {
            if (txn == null) continue;
            String type = txn.getAnomalyType();
            if (type == null || type.isEmpty()) continue;
            anomalyTypeCountMap.merge(type, 1, Integer::sum);

            BigDecimal amount = txn.getAmount() != null ? txn.getAmount().abs() : BigDecimal.ZERO;
            String debitCredit = txn.getDebitCredit();
            boolean deposit = "现金交易".equals(type) && debitCredit != null && debitCredit.contains("进");
            boolean withdraw = "现金交易".equals(type) && debitCredit != null && debitCredit.contains("出");
            if (deposit) {
                anomalyTypeCountMap.merge("存现", 1, Integer::sum);
                cashAnomalyTotal = cashAnomalyTotal.add(amount);
            } else if (withdraw) {
                anomalyTypeCountMap.merge("取现", 1, Integer::sum);
                withdrawAnomalyTotal = withdrawAnomalyTotal.add(amount);
            }
            if ("大额交易".equals(type)) {
                largeAmountTotal = largeAmountTotal.add(amount);
            }

            String riskLevel = txn.getRiskLevel();
            if ("高".equals(riskLevel) || "极高".equals(riskLevel)) {
                highRiskCount++;
            }
        }
        resultStore.setAnomalyTypeCountMap(anomalyTypeCountMap);

        int largeAmountCount = anomalyTypeCountMap.getOrDefault("大额交易", 0);
        int splittingCount = anomalyTypeCountMap.getOrDefault("拆分交易", 0);
        int unusualTimeCount = anomalyTypeCountMap.getOrDefault("非常规时间交易", 0);
        int cashAnomalyCount = anomalyTypeCountMap.getOrDefault("现金交易", 0);
        int frequentCount = anomalyTypeCountMap.getOrDefault("高频交易", 0);

        resultStore.setLargeAmountCount(largeAmountCount);
        resultStore.setSplittingCount(splittingCount);
        resultStore.setUnusualTimeCount(unusualTimeCount);
        resultStore.setCashAnomalyCount(cashAnomalyCount);
        resultStore.setFrequentCount(frequentCount);

        resultStore.setLargeAmountTotal(largeAmountTotal);
        resultStore.setCashAnomalyTotal(cashAnomalyTotal);
        resultStore.setWithdrawAnomalyTotal(withdrawAnomalyTotal);
        resultStore.setHighRiskTransactionCount(highRiskCount);

        List<FundFlowAnalyzer.FundPath> fundPaths = analysisEngine.getFundPaths();
        int circularPathCount = (int) fundPaths.stream().filter(FundFlowAnalyzer.FundPath::isCircular).count();
        resultStore.setCircularPathCount(circularPathCount);
        resultStore.setFundPaths(fundPaths);

        int highRiskPathCount = (int) fundPaths.stream()
                .filter(fp -> fp.getRiskLevel() == com.bankflow.risk.RiskLevel.HIGH).count();
        int criticalRiskPathCount = (int) fundPaths.stream()
                .filter(fp -> fp.getRiskLevel() == com.bankflow.risk.RiskLevel.CRITICAL).count();
        resultStore.setHighRiskPathCount(highRiskPathCount);
        resultStore.setCriticalRiskPathCount(criticalRiskPathCount);
        resultStore.setTotalPathCount(fundPaths.size());
        // 只有检测成功才算“已采集”；失败必须保持 false，异常类关注点据此走 UNKNOWN
        resultStore.setAnomalyAnalysisComplete(resultStore.isAnomalyAnalysisSucceeded());

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(resultStore, personAll);
        ConcernContext context = new ConcernContext(targetPerson,
                metrics.coverageStartYear == null ? 0 : metrics.coverageStartYear,
                metrics.coverageEndYear == null ? 0 : metrics.coverageEndYear,
                metrics.dataSourceStatuses, metrics.analysisRunId,
                metrics.rulesetVersion, metrics.metricSchemaVersion);
        ConcernResult concernResult = new ConcernRuleEngine(DefaultConcernRules.defaults()).evaluate(metrics, context);
        resultStore.setConcernMetrics(metrics);
        resultStore.setConcernResult(concernResult);
        resultStore.setAnalysisRunId(metrics.analysisRunId);
        resultStore.setRulesetVersion(metrics.rulesetVersion);
        resultStore.setMetricSchemaVersion(metrics.metricSchemaVersion);
        log.info("[StatisticsCalculator] " + targetPerson + " 关注点：重点=" + concernResult.getKeyCount()
                + " 建议=" + concernResult.getSuggestedCount() + " 无法判断=" + concernResult.getUnknownCount());
    }

    /** 收支明细 / 账户画像 / 时间维度（两种入口共用） */
    private void calculateAccountProfileAndTimeDimension(String targetPerson, List<TransactionRecord> personAll,
                                                         int incomeTopN, int expenseTopN,
                                                         List<TransactionRecord> targetRelated) {
        analysisEngine.analyzeIncomeExpense(targetRelated, targetPerson);
        resultStore.setExpenseMap(analysisEngine.getExpenseMapForChart(expenseTopN, targetPerson));
        resultStore.setIncomeStatsMap(analysisEngine.getIncomeStatsMap());
        resultStore.setExpenseStatsMap(analysisEngine.getExpenseStatsMap());

        // 账户画像分析（保留自转账进/出双腿）
        List<List<String>> accountProfileSheet = analysisEngine.getAccountProfileService()
                .analyzeFromRecords(targetPerson, personAll);
        resultStore.setAccountProfileCombinedSheet(accountProfileSheet);
        resultStore.setAccountProfileSheet(accountProfileSheet);
        log.info("账户画像分析完成，共 " + Math.max(0, accountProfileSheet.size() - 6) + " 个账户");

        // 主体口径集中度：一次算好写入 store，关注规则只读结果；取数只读分类落库的对手方汇总
        AccountProfileService.SubjectConcentration concentration =
                analysisEngine.getAccountProfileService().calculateSubjectConcentration(
                        resultStore.getCategorySummary());
        resultStore.setConcentrationRate(concentration.top3Rate * 100);
        resultStore.setTop1CounterpartyRate(concentration.top1Rate * 100);
        resultStore.setSubjectConcentration(concentration);

        // 时间维度分析（保留自转账进/出双腿）
        resultStore.setTimeDimensionSheet(generateTimeDimensionSheetFromRecords(targetPerson, personAll));
    }

    /** 时间维度分析（强类型记录版本，与 generateTimeDimensionSheet 口径一致） */
    private List<List<String>> generateTimeDimensionSheetFromRecords(String targetPerson,
                                                                     List<TransactionRecord> personRecords) {
        List<List<String>> timeSheet = new ArrayList<>();
        timeSheet.add(Arrays.asList("时间维度分析"));
        timeSheet.add(Arrays.asList(""));
        timeSheet.add(Arrays.asList("目标人员：" + targetPerson));
        timeSheet.add(Arrays.asList(""));

        if (personRecords == null || personRecords.isEmpty()) {
            timeSheet.add(Arrays.asList("无有效数据"));
            return timeSheet;
        }

        Map<String, Integer> monthCountMap = new LinkedHashMap<>();
        Map<Integer, Integer> hourCountMap = new LinkedHashMap<>();
        Map<Integer, Integer> weekdayCountMap = new LinkedHashMap<>();
        LocalDateTime firstTime = null;
        LocalDateTime lastTime = null;

        for (TransactionRecord record : personRecords) {
            if (record == null || record.time == null) continue;
            LocalDateTime time = record.time;
            if (firstTime == null || time.isBefore(firstTime)) firstTime = time;
            if (lastTime == null || time.isAfter(lastTime)) lastTime = time;

            monthCountMap.merge(time.format(YEAR_MONTH_FORMATTER), 1, Integer::sum);
            hourCountMap.merge(time.getHour(), 1, Integer::sum);
            weekdayCountMap.merge(time.getDayOfWeek().getValue(), 1, Integer::sum);
        }

        timeSheet.add(Arrays.asList("【时间模式分析】"));
        timeSheet.add(Arrays.asList(""));

        if (firstTime != null && lastTime != null) {
            timeSheet.add(Arrays.asList("交易时间范围",
                firstTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + " ~ " +
                lastTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))));
            long days = ChronoUnit.DAYS.between(firstTime, lastTime);
            timeSheet.add(Arrays.asList("时间跨度", days + "天"));
        }
        timeSheet.add(Arrays.asList(""));

        timeSheet.add(Arrays.asList("【交易月份分布】"));
        for (Map.Entry<String, Integer> entry : monthCountMap.entrySet()) {
            timeSheet.add(Arrays.asList(entry.getKey(), entry.getValue() + "笔"));
        }
        timeSheet.add(Arrays.asList(""));

        timeSheet.add(Arrays.asList("【工作日/周末对比】"));
        String[] weekdays = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        int weekdayTotal = 0;
        int weekendTotal = 0;
        for (int d = 1; d <= 7; d++) {
            Integer count = weekdayCountMap.get(d);
            if (count != null) {
                timeSheet.add(Arrays.asList(weekdays[d - 1], count + "笔"));
                if (d <= 5) weekdayTotal += count;
                else weekendTotal += count;
            }
        }
        timeSheet.add(Arrays.asList(""));
        timeSheet.add(Arrays.asList("工作日合计", weekdayTotal + "笔"));
        timeSheet.add(Arrays.asList("周末合计", weekendTotal + "笔"));
        timeSheet.add(Arrays.asList(""));

        timeSheet.add(Arrays.asList("【小时分布】"));
        for (Map.Entry<Integer, Integer> entry : hourCountMap.entrySet()) {
            String hourRange = String.format("%02d:00-%02d:00", entry.getKey(), entry.getKey() + 1);
            timeSheet.add(Arrays.asList(hourRange, entry.getValue() + "笔"));
        }

        return timeSheet;
    }

}
