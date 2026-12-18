package com.bankflow.analysis;

import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.analysis.result.AnomalyStats;
import com.bankflow.analysis.result.IncomeExpenseBundle;
import com.bankflow.analysis.result.Totals;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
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
 * 按人口径全部通过 {@link Input} 显式传入，计算结果只落在 {@link Output} 与 Store 的表格类结果上，
 * 不再回写 Store 的 per-subject 字段（那些字段已由按人快照承载）。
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
     * 单人统计入参：分析期由调用方显式提供，避免回读 Store 的按人字段（那些字段在 S4 后由快照承载）。
     */
    public static final class Input {
        public final String targetPerson;
        public final List<TransactionRecord> targetRelated;
        public final List<TransactionRecord> personAll;
        public final int incomeTopN;
        public final int expenseTopN;
        public final InternalTransferAnalyzer.Result ownTransfers;
        public final TransactionCategoryAnalyzer.Summary categorySummary;
        public final List<AnomalyDetector.AnomalyTransaction> anomalyTransactions;
        public final boolean anomalySucceeded;
        public final List<com.bankflow.model.BurstPeriod> burstPeriods;
        public final String analysisRunId;
        /** 手工分类刷新时沿用既有总量口径；完整统计传 null 由本次流水重新汇总 */
        public final Totals totals;

        public Input(String targetPerson, List<TransactionRecord> targetRelated, List<TransactionRecord> personAll,
                     int incomeTopN, int expenseTopN, InternalTransferAnalyzer.Result ownTransfers,
                     TransactionCategoryAnalyzer.Summary categorySummary,
                     List<AnomalyDetector.AnomalyTransaction> anomalyTransactions,
                     boolean anomalySucceeded, List<com.bankflow.model.BurstPeriod> burstPeriods,
                     String analysisRunId, Totals totals) {
            this.targetPerson = targetPerson;
            this.targetRelated = targetRelated;
            this.personAll = personAll;
            this.incomeTopN = incomeTopN;
            this.expenseTopN = expenseTopN;
            this.ownTransfers = ownTransfers;
            this.categorySummary = categorySummary;
            this.anomalyTransactions = anomalyTransactions;
            this.anomalySucceeded = anomalySucceeded;
            this.burstPeriods = burstPeriods;
            this.analysisRunId = analysisRunId;
            this.totals = totals;
        }
    }

    /**
     * 单人统计产出：Store 回填与按人快照共用同一份计算结果，避免两边各读一遍字段。
     */
    public static final class Output {
        public final Totals totals;
        public final AnomalyStats anomalyStats;
        public final IncomeExpenseBundle incomeExpense;
        public final IncomeGapAnalyzer.Result incomeGapResult;
        public final ConcernMetrics concernMetrics;
        public final ConcernResult concernResult;

        Output(Totals totals, AnomalyStats anomalyStats, IncomeExpenseBundle incomeExpense,
               IncomeGapAnalyzer.Result incomeGapResult, ConcernMetrics concernMetrics,
               ConcernResult concernResult) {
            this.totals = totals;
            this.anomalyStats = anomalyStats;
            this.incomeExpense = incomeExpense;
            this.incomeGapResult = incomeGapResult;
            this.concernMetrics = concernMetrics;
            this.concernResult = concernResult;
        }
    }

    /**
     * 收支缺口每人只算一次，关注规则侧只读结果，避免另起一套口径。
     * 工资/理财对手方判定与家庭资产页共用同一分类工具。
     */
    private IncomeGapAnalyzer.Result computeIncomeGapOnce(Input in) {
        try {
            com.bankflow.util.FamilyFlowClassifier.Result classified =
                    com.bankflow.util.FamilyFlowClassifier.classify(in.personAll);
            // 分类阶段只算了"不排除工资对手方"的配对结果；收支缺口还要按其工资集合重算规则②，
            // 复用同一份规则①配对，避免完整 analyze 再跑一遍
            InternalTransferAnalyzer.Result gapTransfers = in.ownTransfers != null
                    ? InternalTransferAnalyzer.withSalaryExclusion(
                            in.ownTransfers, in.targetPerson, in.personAll, classified.salaryCpFlows.keySet())
                    : null;
            return IncomeGapAnalyzer.analyze(
                    in.targetPerson, in.personAll,
                    classified.salaryCpFlows, classified.investCpFlows,
                    resultStore.getTaxIncomeRecords(),
                    resultStore.getPropertyRecords(),
                    resultStore.getVehicleRecords(),
                    in.categorySummary,
                    gapTransfers);
        } catch (Exception e) {
            log.warn("收支缺口计算失败，收入相关关注点按无法判断处理：" + e.getMessage());
            return null;
        }
    }

    /**
     * 完整统计：收支总量 → 收支明细/画像/集中度 → 收支缺口 → 异常统计与关注点。
     */
    public Output calculate(Input in) {
        this.precomputedOwnTransfers = in.ownTransfers;
        if (in.targetRelated == null || in.targetRelated.isEmpty() || in.personAll == null) {
            return null;
        }

        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        BigDecimal totalAmount = BigDecimal.ZERO;
        int transactionCount = in.personAll.size();

        // 单一数据源、单次遍历统计人员收支
        for (TransactionRecord record : in.personAll) {
            if (record == null) continue;
            BigDecimal amount = record.amount != null ? record.amount.abs() : BigDecimal.ZERO;
            totalAmount = totalAmount.add(amount);

            if (TransactionClassifier.isInflow(record)) {
                totalIncome = totalIncome.add(amount);
            } else if (TransactionClassifier.isOutflow(record)) {
                totalExpense = totalExpense.add(amount);
            }
        }
        log.info("[StatisticsCalculator] " + in.targetPerson + " 总收入=" + totalIncome
                + " 总支出=" + totalExpense + " 交易笔数=" + transactionCount);
        // 原始口径总交易额保持原样：始终写本次汇总值，不随人还原
        resultStore.setOriginalTotalTransactionAmount(totalAmount);
        Totals totals = new Totals(totalIncome, totalExpense, totalAmount, transactionCount,
                totalAmount, transactionCount);

        // 先算画像/分类/集中度，再算收支缺口和关注点，避免读取空值或上一人的数据
        IncomeExpenseBundle bundle = calculateAccountProfileAndTimeDimension(
                in.targetPerson, in.personAll, in.incomeTopN, in.expenseTopN, in.targetRelated,
                in.categorySummary);
        IncomeGapAnalyzer.Result gap = computeIncomeGapOnce(in);
        ConcernOutcome outcome = calculateAnomalyStatisticsAndConcerns(in, totals, gap,
                bundle == null ? null : bundle.concentration);
        return new Output(totals, outcome.stats, bundle, gap, outcome.metrics, outcome.result);
    }

    /**
     * 手工分类调整后就地刷新：分类变化只影响集中度、收支缺口与关注点；
     * 收支明细 / 账户画像 / 时间维度与分类无关，保留已有结果，避免重复构建。
     */
    public Output recalculate(Input in) {
        this.precomputedOwnTransfers = in.ownTransfers;
        if (in.personAll == null || in.personAll.isEmpty()) return null;

        AccountProfileService.SubjectConcentration concentration =
                analysisEngine.getAccountProfileService().calculateSubjectConcentration(in.categorySummary);
        resultStore.setSubjectConcentration(concentration);

        IncomeGapAnalyzer.Result gap = computeIncomeGapOnce(in);
        ConcernOutcome outcome = calculateAnomalyStatisticsAndConcerns(in, in.totals, gap, concentration);
        return new Output(in.totals, outcome.stats, null, gap, outcome.metrics, outcome.result);
    }

    /** 异常统计 + 关注点装配的产出 */
    private static final class ConcernOutcome {
        AnomalyStats stats;
        ConcernMetrics metrics;
        ConcernResult result;
    }

    /** 异常分类统计 + 关注点结果（两种入口共用） */
    private ConcernOutcome calculateAnomalyStatisticsAndConcerns(Input in, Totals totals,
                                                                 IncomeGapAnalyzer.Result gap,
                                                                 AccountProfileService.SubjectConcentration concentration) {
        Map<String, Integer> anomalyTypeCountMap = new LinkedHashMap<>();

        // 统一消费强类型异常交易，避免再解析二维导出表造成重复统计
        List<AnomalyDetector.AnomalyTransaction> anomalyTransactions = in.anomalyTransactions;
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

        List<FundFlowAnalyzer.FundPath> fundPaths = analysisEngine.getFundPaths();
        int circularPathCount = (int) fundPaths.stream().filter(FundFlowAnalyzer.FundPath::isCircular).count();

        int highRiskPathCount = (int) fundPaths.stream()
                .filter(fp -> fp.getRiskLevel() == com.bankflow.risk.RiskLevel.HIGH).count();
        int criticalRiskPathCount = (int) fundPaths.stream()
                .filter(fp -> fp.getRiskLevel() == com.bankflow.risk.RiskLevel.CRITICAL).count();
        // 路径计数属于案件级展示口径，仍写 Store；其余按人字段只进快照
        resultStore.setHighRiskPathCount(highRiskPathCount);
        resultStore.setCriticalRiskPathCount(criticalRiskPathCount);
        resultStore.setTotalPathCount(fundPaths.size());

        ConcernMetrics metrics = ConcernMetricsAssembler.assemble(buildConcernInput(in, totals, gap, concentration));
        ConcernContext context = new ConcernContext(in.targetPerson,
                metrics.coverageStartYear == null ? 0 : metrics.coverageStartYear,
                metrics.coverageEndYear == null ? 0 : metrics.coverageEndYear,
                metrics.dataSourceStatuses, metrics.analysisRunId,
                metrics.rulesetVersion, metrics.metricSchemaVersion);
        ConcernResult concernResult = new ConcernRuleEngine(DefaultConcernRules.defaults()).evaluate(metrics, context);
        log.info("[StatisticsCalculator] " + in.targetPerson + " 关注点：重点=" + concernResult.getKeyCount()
                + " 建议=" + concernResult.getSuggestedCount() + " 无法判断=" + concernResult.getUnknownCount());

        ConcernOutcome outcome = new ConcernOutcome();
        outcome.stats = new AnomalyStats(anomalyTypeCountMap, highRiskCount, largeAmountTotal,
                cashAnomalyTotal, withdrawAnomalyTotal, circularPathCount,
                highRiskPathCount, criticalRiskPathCount, fundPaths.size());
        outcome.metrics = metrics;
        outcome.result = concernResult;
        return outcome;
    }

    /** 关注点装配入参：房产/车辆口径只在对应数据源可判定时才取数 */
    private ConcernInput buildConcernInput(Input in, Totals totals, IncomeGapAnalyzer.Result gap,
                                           AccountProfileService.SubjectConcentration concentration) {
        DataSourceStatus propertySource = resultStore.getDataSourceStatusMap().get(DataSourceKey.PROPERTY);
        DataSourceStatus vehicleSource = resultStore.getDataSourceStatusMap().get(DataSourceKey.VEHICLE);
        boolean propertyReady = propertySource != null && propertySource.isJudgable();
        boolean vehicleReady = vehicleSource != null && vehicleSource.isJudgable();

        return ConcernInput.builder()
                .subject(in.targetPerson)
                .analysisRunId(in.analysisRunId)
                .dataSourceStatuses(resultStore.getDataSourceStatusMap())
                .originalTotalTransactionCount(totals == null ? 0 : totals.originalTransactionCount)
                .totals(totals == null ? BigDecimal.ZERO : totals.totalIncome,
                        totals == null ? BigDecimal.ZERO : totals.totalExpense)
                .incomeGap(gap)
                .categorySummary(in.categorySummary)
                .subjectConcentration(concentration)
                .propertyAssets(propertyReady ? resultStore.getPropertyUnitCount(in.targetPerson) : 0,
                        propertyReady ? resultStore.getRegisteredAssetValue(in.targetPerson) : BigDecimal.ZERO)
                .vehicleAssets(vehicleReady ? resultStore.getVehicleUnitCount(in.targetPerson) : 0,
                        vehicleReady && resultStore.isVehicleDedupComplete(in.targetPerson))
                .anomaly(in.anomalySucceeded, in.anomalyTransactions)
                .burstPeriods(in.burstPeriods)
                .personRecords(in.personAll)
                .build();
    }

    /** 收支明细 / 账户画像 / 时间维度（完整统计入口） */
    private IncomeExpenseBundle calculateAccountProfileAndTimeDimension(String targetPerson, List<TransactionRecord> personAll,
                                                                        int incomeTopN, int expenseTopN,
                                                                        List<TransactionRecord> targetRelated,
                                                                        TransactionCategoryAnalyzer.Summary categorySummary) {
        analysisEngine.analyzeIncomeExpense(targetRelated, targetPerson);
        Map<String, BigDecimal> expenseMap = analysisEngine.getExpenseMapForChart(expenseTopN, targetPerson);
        Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> incomeStatsMap =
                analysisEngine.getIncomeStatsMap();
        Map<String, com.bankflow.model.IncomeExpenseResult.CounterpartyStats> expenseStatsMap =
                analysisEngine.getExpenseStatsMap();

        // 账户画像分析（保留自转账进/出双腿）；表格类结果仍写 Store，供页签直接读取
        List<List<String>> accountProfileSheet = analysisEngine.getAccountProfileService()
                .analyzeFromRecords(targetPerson, personAll);
        resultStore.setAccountProfileCombinedSheet(accountProfileSheet);
        resultStore.setAccountProfileSheet(accountProfileSheet);
        log.info("账户画像分析完成，共 " + Math.max(0, accountProfileSheet.size() - 6) + " 个账户");

        // 主体口径集中度：一次算好，关注规则与快照共用
        AccountProfileService.SubjectConcentration concentration =
                analysisEngine.getAccountProfileService().calculateSubjectConcentration(categorySummary);
        resultStore.setSubjectConcentration(concentration);

        // 时间维度分析（保留自转账进/出双腿）
        resultStore.setTimeDimensionSheet(generateTimeDimensionSheetFromRecords(targetPerson, personAll));

        return new IncomeExpenseBundle(expenseMap, incomeStatsMap, expenseStatsMap,
                accountProfileSheet, concentration);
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
