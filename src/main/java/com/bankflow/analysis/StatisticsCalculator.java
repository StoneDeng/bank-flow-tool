package com.bankflow.analysis;

import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.ResultDrivenEvaluator;
import com.bankflow.risk.RiskEvaluator;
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

    public StatisticsCalculator(AnalysisResultStore resultStore, AnalysisService analysisEngine) {
        this.resultStore = resultStore;
        this.analysisEngine = analysisEngine;
    }

    /**
     * 收支缺口每人只算一次并落入 store，评分侧只读结果，避免另起一套口径。
     * 工资/理财对手方判定与家庭资产页共用同一分类工具。
     */
    private void computeIncomeGapOnce(String targetPerson, List<TransactionRecord> personAll) {
        try {
            com.bankflow.util.FamilyFlowClassifier.Result classified =
                    com.bankflow.util.FamilyFlowClassifier.classify(personAll);
            IncomeGapAnalyzer.Result gap = IncomeGapAnalyzer.analyze(
                    targetPerson, personAll,
                    classified.salaryCpFlows, classified.investCpFlows,
                    resultStore.getTaxIncomeRecords(),
                    resultStore.getPropertyRecords(),
                    resultStore.getVehicleRecords());
            resultStore.setIncomeGapResult(gap);
        } catch (Exception e) {
            log.warn("收支缺口计算失败，收入申报评分按无数据计 0 分：" + e.getMessage());
            resultStore.setIncomeGapResult(null);
        }
    }

    /**
     * 执行统计计算与风险评估（强类型记录入口，优先使用）。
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
        if (targetRelated == null || targetRelated.isEmpty() || personAll == null) {
            return;
        }

        // 供风险评估取主体与本人流水：房产按本人套数统计、结论按本人流水计算
        resultStore.setTargetPerson(targetPerson);
        resultStore.setSubjectTransactions(personAll);

        // 收支缺口只算一次并落入 store；收入申报评分直接读该结果，不再另算口径
        computeIncomeGapOnce(targetPerson, personAll);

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

        // 先算画像/收支/集中度并写入 store，再评分，避免评分读到空值或上一个人的数据
        calculateAccountProfileAndTimeDimension(targetPerson, personAll, incomeTopN, expenseTopN, targetRelated);
        calculateAnomalyStatisticsAndRisk();
    }

    /** 异常分类统计 + 风险评估（两种入口共用） */
    private void calculateAnomalyStatisticsAndRisk() {
        Map<String, Integer> anomalyTypeCountMap = new LinkedHashMap<>();

        // 新格式：[异常类型, 风险等级, 交易金额, 借贷标志, 交易时间, 关键信息, 描述]
        List<List<String>> anomalyResult = resultStore.getAnomalyResult();
        if (anomalyResult != null && anomalyResult.size() > 1) {
            for (int i = 1; i < anomalyResult.size(); i++) {
                List<String> row = anomalyResult.get(i);
                if (row.size() > 0) {
                    String type = row.get(0);
                    anomalyTypeCountMap.merge(type, 1, Integer::sum);
                    if ("现金交易".equals(type) && row.size() > 3 && row.get(3) != null) {
                        String dc = row.get(3);
                        if (dc.contains("进")) anomalyTypeCountMap.merge("存现", 1, Integer::sum);
                        else if (dc.contains("出")) anomalyTypeCountMap.merge("取现", 1, Integer::sum);
                    }
                }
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

        BigDecimal largeAmountTotal = BigDecimal.ZERO;
        BigDecimal cashAnomalyTotal = BigDecimal.ZERO;
        BigDecimal withdrawAnomalyTotal = BigDecimal.ZERO;
        int highRiskCount = 0;

        if (anomalyResult != null && anomalyResult.size() > 1) {
            for (int i = 1; i < anomalyResult.size(); i++) {
                List<String> row = anomalyResult.get(i);
                if (row.size() > 2) {
                    String anomalyType = row.get(0).trim();
                    try {
                        BigDecimal amount = new BigDecimal(row.get(2).replace(",", "").trim());
                        if ("大额交易".equals(anomalyType)) {
                            largeAmountTotal = largeAmountTotal.add(amount);
                        } else if ("现金交易".equals(anomalyType)) {
                            if (row.size() > 3 && row.get(3) != null) {
                                String dc = row.get(3);
                                if (dc.contains("进")) {
                                    cashAnomalyTotal = cashAnomalyTotal.add(amount);
                                } else if (dc.contains("出")) {
                                    withdrawAnomalyTotal = withdrawAnomalyTotal.add(amount);
                                }
                            }
                        }
                    } catch (NumberFormatException ignored) {
                    }

                    String riskLevel = row.get(1);
                    if (riskLevel != null && (riskLevel.equals("高") || riskLevel.equals("极高"))) {
                        highRiskCount++;
                    }
                }
            }
        }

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

        RiskEvaluator evaluator = new RiskEvaluator();
        ResultDrivenEvaluator.AnalysisStatistics statistics = evaluator.buildStatistics(resultStore);
        RiskEvaluator.RiskAssessment riskAssessment = evaluator.evaluate(statistics);
        evaluator.buildNarrative(resultStore, statistics.getPropertyCount(), riskAssessment);
        resultStore.setRiskAssessment(riskAssessment);
    }

    /** 收支明细 / 账户画像 / 时间维度（两种入口共用） */
    private void calculateAccountProfileAndTimeDimension(String targetPerson, List<TransactionRecord> personAll,
                                                         int incomeTopN, int expenseTopN,
                                                         List<TransactionRecord> targetRelated) {
        analysisEngine.analyzeIncomeExpense(targetRelated, targetPerson);
        resultStore.setIncomeSourceMap(analysisEngine.getIncomeSourceMapForChart(incomeTopN, targetPerson));
        resultStore.setExpenseMap(analysisEngine.getExpenseMapForChart(expenseTopN, targetPerson));
        resultStore.setIncomeStatsMap(analysisEngine.getIncomeStatsMap());
        resultStore.setExpenseStatsMap(analysisEngine.getExpenseStatsMap());

        // 账户画像分析（保留自转账进/出双腿）
        List<List<String>> accountProfileSheet = analysisEngine.getAccountProfileService()
                .analyzeFromRecords(targetPerson, personAll);
        resultStore.setAccountProfileCombinedSheet(accountProfileSheet);
        resultStore.setAccountProfileSheet(accountProfileSheet);
        log.info("账户画像分析完成，共 " + Math.max(0, accountProfileSheet.size() - 6) + " 个账户");

        // 主体口径集中度：一次算好写入 store，风险评分只读结果，不重复遍历流水
        IncomeGapAnalyzer.Result gapResult = resultStore.getIncomeGapResult();
        AccountProfileService.SubjectConcentration concentration =
                analysisEngine.getAccountProfileService().calculateSubjectConcentration(
                        targetPerson, personAll, gapResult != null ? gapResult.transfers : null);
        resultStore.setConcentrationRate(concentration.top3Rate);
        resultStore.setTop1CounterpartyRate(concentration.top1Rate);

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
