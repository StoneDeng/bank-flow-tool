package com.bankflow.risk;

import com.bankflow.analysis.AnomalyDetector;
import com.bankflow.analysis.AnnualAlignmentAnalyzer;
import com.bankflow.analysis.FundBurstAnalyzer;
import com.bankflow.analysis.FundFlowAnalyzer;
import com.bankflow.analysis.IncomeGapAnalyzer;
import com.bankflow.analysis.InternalTransferAnalyzer;
import com.bankflow.analysis.TransactionCategoryAnalyzer;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.BurstPeriod;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.KeywordMatcher;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 风险评估器（委托层）
 * 根据分析结果自动评估风险等级和风险点
 * 内部委托给 RiskAssessmentEngine 进行实际评估
 */
public class RiskEvaluator {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(RiskEvaluator.class);

    /** 规模跃升判定：年转入 ≥ 前三年均值 × 该倍数 */
    private static final BigDecimal JUMP_MULTIPLE = new BigDecimal("2");
    /** 规模跃升判定：单年转入下限（元） */
    private static final BigDecimal JUMP_MIN_INFLOW = new BigDecimal("5000000");
    /** 收尾大额事件判定：同日单笔转入/转出下限（元） */
    private static final BigDecimal TAIL_EVENT_MIN_AMOUNT = new BigDecimal("1000000");
    /** 持续型大额对手方：阶段累计转入下限（元） */
    private static final BigDecimal PERSISTENT_COUNTERPARTY_MIN_INFLOW = new BigDecimal("1000000");

    /** 现金口径沿用基础分析：存现/取现关键词与匹配方式统一取自配置 */
    private static final Set<String> CASH_DEPOSIT_KEYWORDS = ConfigUtils.getDepositCashKeywords();
    private static final Set<String> CASH_WITHDRAW_KEYWORDS = ConfigUtils.getWithdrawCashKeywords();
    private static final String CASH_KEYWORD_MATCH_MODE = ConfigUtils.getKeywordMatchMode();

    private final RiskAssessmentEngine engine;
    
    public RiskEvaluator() {
        this.engine = new RiskAssessmentEngine();
        engine.registerEvaluator(new IncomeDeclarationEvaluator());
        engine.registerEvaluator(new CounterpartyConcentrationEvaluator());
        engine.registerEvaluator(new FundPatternEvaluator());
        engine.registerEvaluator(new CashAnomalyResultEvaluator());
        engine.registerEvaluator(new SplittingResultEvaluator());
        engine.registerEvaluator(new FundFlowResultEvaluator());
        engine.registerEvaluator(new UnusualTimeResultEvaluator());
        engine.registerEvaluator(new FamilyAssetEvaluator());
    }

    /**
     * 分期规则说明：阈值全部取自本类常量，界面直接展示，避免文案与判定逻辑各写一套。
     */
    public static String phaseRuleDescription() {
        return "分期依据：首笔交易年、年转入跃升点（≥ 前三年均值 " + JUMP_MULTIPLE.toPlainString()
                + " 倍且单年 ≥ " + wan(JUMP_MIN_INFLOW) + "）、首个申报年度；末段取最近一次同日 "
                + wan(TAIL_EVENT_MIN_AMOUNT) + "级一进一出。";
    }

    private static String wan(BigDecimal amount) {
        return amount.divide(new BigDecimal("10000"), 0, RoundingMode.HALF_UP).toPlainString() + " 万元";
    }

    /** 分类年度转入（已剔除本人互转）：风险按期陈述与跃升判定统一取此口径 */
    private static BigDecimal categoryYearInflow(TransactionCategoryAnalyzer.Summary category, int year) {
        if (category == null) return BigDecimal.ZERO;
        TransactionCategoryAnalyzer.PeriodStat stat = category.yearStat(year);
        return stat != null ? stat.totalIncome() : BigDecimal.ZERO;
    }
    
    /**
     * 风险点
     */
    public static class RiskPoint {
        private String type;
        private String description;
        private int severity;
        private String suggestion;
        /** 该因子的原始得分（来自 RiskFactorResult.getScore()，仅透传，不参与总分计算） */
        private int score;
        /** 是否命中（原始得分 > 0） */
        private boolean hit;
        /** 该项满分（配置权重），仅用于界面展示 */
        private int maxScore;

        public RiskPoint(String type, String description, int severity, String suggestion) {
            this(type, description, severity, suggestion, 0, false, 0);
        }

        public RiskPoint(String type, String description, int severity, String suggestion,
                         int score, boolean hit) {
            this(type, description, severity, suggestion, score, hit, 0);
        }

        public RiskPoint(String type, String description, int severity, String suggestion,
                         int score, boolean hit, int maxScore) {
            this.type = type;
            this.description = description;
            this.severity = severity;
            this.suggestion = suggestion;
            this.score = score;
            this.hit = hit;
            this.maxScore = maxScore;
        }
        
        public String getType() {
            return type;
        }
        
        public String getDescription() {
            return description;
        }
        
        public int getSeverity() {
            return severity;
        }
        
        public String getSuggestion() {
            return suggestion;
        }

        public int getScore() {
            return score;
        }

        public boolean isHit() {
            return hit;
        }

        public int getMaxScore() {
            return maxScore;
        }
    }
    
    /**
     * 资金叙事段落：一句主陈述 + 关键数字 + 口径说明。
     * 所有数字由已有分析接口计算后原值透传，界面只做格式展示。
     */
    public static class Narrative {
        private final String title;
        private final String statement;
        private final List<String> metrics;
        private final String caliber;

        public Narrative(String title, String statement, List<String> metrics, String caliber) {
            this.title = title;
            this.statement = statement;
            this.metrics = metrics != null ? metrics : new ArrayList<>();
            this.caliber = caliber;
        }

        public String getTitle() { return title; }
        public String getStatement() { return statement; }
        public List<String> getMetrics() { return metrics; }
        public String getCaliber() { return caliber; }
    }

    /** 支撑事实：可回溯到原始行号的一笔流水 */
    public static class FactRow {
        private final String time;
        private final String direction;
        private final BigDecimal amount;
        private final String counterparty;
        private final String accountTail;
        private final String phase;
        /** 明细标记：本人对划 / 理财申赎 / 保险 / — */
        private final String tag;
        private final int rowIndex;

        public FactRow(String time, String direction, BigDecimal amount, String counterparty,
                       String accountTail, String phase, String tag, int rowIndex) {
            this.time = time;
            this.direction = direction;
            this.amount = amount;
            this.counterparty = counterparty;
            this.accountTail = accountTail;
            this.phase = phase;
            this.tag = tag;
            this.rowIndex = rowIndex;
        }

        public String getTime() { return time; }
        public String getDirection() { return direction; }
        public BigDecimal getAmount() { return amount; }
        public String getCounterparty() { return counterparty; }
        public String getAccountTail() { return accountTail; }
        public String getPhase() { return phase; }
        public String getTag() { return tag; }
        public int getRowIndex() { return rowIndex; }
    }

    /**
     * 主要问题：固定维度（来源 / 去向 / 时间）+ 一句事实陈述 + 只支撑这一条的证据。
     */
    public static class MainIssue {
        private final String dimension;
        private final String statement;
        private final BigDecimal amount;
        private final List<FactRow> facts;

        public MainIssue(String dimension, String statement, BigDecimal amount, List<FactRow> facts) {
            this.dimension = dimension;
            this.statement = statement;
            this.amount = amount != null ? amount : BigDecimal.ZERO;
            this.facts = facts != null ? facts : new ArrayList<>();
        }

        public String getDimension() { return dimension; }
        public String getStatement() { return statement; }
        public BigDecimal getAmount() { return amount; }
        public List<FactRow> getFacts() { return facts; }
        public int getEvidenceCount() { return facts.size(); }
    }

    /**
     * 风险评估结果
     */
    public static class RiskAssessment {
        private RiskLevel level;
        private int score;
        private List<RiskPoint> riskPoints;
        private String summary;
        /** 首屏一句话判断（不参与打分） */
        private String headline;
        /** 资金叙事（自然语言陈述，不参与打分） */
        private List<Narrative> narratives;
        /** 主要问题（来源 / 去向 / 时间，证据可回溯，不参与打分） */
        private List<MainIssue> mainIssues;
        /** 顶部主问题：区间本人账户流入（申报覆盖期，无申报时全期；剔除口径） */
        private BigDecimal periodInflow = BigDecimal.ZERO;
        /** 顶部主问题：同期个税申报收入 */
        private BigDecimal periodTax = BigDecimal.ZERO;
        /** 顶部主问题：是否采集到个税申报 */
        private boolean hasTaxData;
        /** 按年流入 vs 申报结果，供概览「查看依据」时间结论直接取用 */
        private AnnualAlignmentAnalyzer.Result alignment;
        /** 爆发期原始结果，供概览总述引用，不参与打分 */
        private List<BurstPeriod> burstPeriods = new ArrayList<>();
        
        public RiskAssessment() {
            this.riskPoints = new ArrayList<>();
            this.narratives = new ArrayList<>();
            this.mainIssues = new ArrayList<>();
            this.level = RiskLevel.LOW;
            this.score = 0;
        }

        public String getHeadline() {
            return headline;
        }

        public void setHeadline(String headline) {
            this.headline = headline;
        }

        public List<Narrative> getNarratives() {
            return narratives;
        }

        public void addNarrative(Narrative narrative) {
            if (narrative != null) this.narratives.add(narrative);
        }

        public List<MainIssue> getMainIssues() {
            return mainIssues;
        }

        public void addMainIssue(MainIssue issue) {
            if (issue != null) this.mainIssues.add(issue);
        }

        public BigDecimal getPeriodInflow() {
            return periodInflow;
        }

        public void setPeriodInflow(BigDecimal periodInflow) {
            this.periodInflow = periodInflow != null ? periodInflow : BigDecimal.ZERO;
        }

        public BigDecimal getPeriodTax() {
            return periodTax;
        }

        public void setPeriodTax(BigDecimal periodTax) {
            this.periodTax = periodTax != null ? periodTax : BigDecimal.ZERO;
        }

        public boolean isHasTaxData() {
            return hasTaxData;
        }

        public void setHasTaxData(boolean hasTaxData) {
            this.hasTaxData = hasTaxData;
        }

        public AnnualAlignmentAnalyzer.Result getAlignment() {
            return alignment;
        }

        public void setAlignment(AnnualAlignmentAnalyzer.Result alignment) {
            this.alignment = alignment;
        }

        public List<BurstPeriod> getBurstPeriods() {
            return burstPeriods;
        }

        public void setBurstPeriods(List<BurstPeriod> burstPeriods) {
            this.burstPeriods = burstPeriods != null ? burstPeriods : new ArrayList<>();
        }
        
        public RiskLevel getLevel() {
            return level;
        }
        
        public void setLevel(RiskLevel level) {
            this.level = level;
        }
        
        public int getScore() {
            return score;
        }
        
        public void setScore(int score) {
            this.score = score;
        }
        
        public List<RiskPoint> getRiskPoints() {
            return riskPoints;
        }
        
        public void addRiskPoint(RiskPoint point) {
            this.riskPoints.add(point);
        }
        
        public String getSummary() {
            return summary;
        }
        
        public void setSummary(String summary) {
            this.summary = summary;
        }
    }
    
    /**
     * 从分析结果存储构建评分统计对象：只做取数与比例折算，不做判定。
     * 评分器只依赖该对象，避免 evaluate 方法签名随因子增加继续膨胀。
     */
    public ResultDrivenEvaluator.AnalysisStatistics buildStatistics(AnalysisResultStore store) {
        ResultDrivenEvaluator.AnalysisStatistics statistics = new ResultDrivenEvaluator.AnalysisStatistics();
        if (store == null) return statistics;

        statistics.setSplittingCount(store.getSplittingCount());
        fillUnusualTimeStatistics(store, statistics);
        statistics.setCashAnomalyCount(store.getCashAnomalyCount());
        statistics.setCashAnomalyTotal(nz(store.getCashAnomalyTotal()));
        statistics.setWithdrawAnomalyTotal(nz(store.getWithdrawAnomalyTotal()));
        fillCashDetail(store, statistics);
        statistics.setTotalInflow(nz(store.getTotalIncome()));
        statistics.setTotalOutflow(nz(store.getTotalExpense()));
        statistics.setTotalTransactionCount(store.getTotalTransactionCount());
        statistics.setTotalAmount(nz(store.getTotalTransactionAmount()));
        statistics.setOriginalTotalTransactionCount(store.getOriginalTotalTransactionCount());
        statistics.setOriginalTotalAmount(nz(store.getOriginalTotalTransactionAmount()));

        // 房产套数：按「权利人 + 单元」去重后的本人套数，而不是全案记录条数
        String propertyOwner = store.getTargetPerson();
        int propertyUnits = (propertyOwner != null && !propertyOwner.trim().isEmpty())
                ? store.getPropertyUnitCount(propertyOwner)
                : store.getUniquePropertyUnitCount();
        statistics.setPropertyCount(propertyUnits);
        statistics.setPropertyLocations(propertyLocations(store, propertyOwner));
        statistics.setVehicleCount(store.getVehicleRecords() != null ? store.getVehicleRecords().size() : 0);
        statistics.setCollisionChainCount(store.getCollisionResult() != null
                && store.getCollisionResult().getChains() != null
                ? store.getCollisionResult().getChains().size() : 0);

        fillSplittingStatistics(store, statistics);
        fillConcentrationStatistics(store, statistics);
        fillFundFlowStructure(store, statistics);
        fillIncomeDeclaration(store, statistics);
        fillFundPattern(store, statistics);

        statistics.setDataSourceStatuses(buildDataSourceStatuses(store));
        return statistics;
    }

    /** 本人房产坐落（去重、保持登记顺序），只用于家庭资产描述点名 */
    private static List<String> propertyLocations(AnalysisResultStore store, String owner) {
        List<String> locations = new ArrayList<>();
        List<PropertyRecord> records = store.getPropertyRecords();
        if (records == null || owner == null || owner.trim().isEmpty()) return locations;
        String key = owner.replaceAll("[\\s　​]", "");
        Set<String> seen = new LinkedHashSet<>();
        for (PropertyRecord record : records) {
            if (record == null || record.getOwnerName() == null) continue;
            if (!record.getOwnerName().replaceAll("[\\s　​]", "").equals(key)) continue;
            String location = record.getLocation() != null ? record.getLocation().trim() : "";
            if (!location.isEmpty()) seen.add(location);
        }
        locations.addAll(seen);
        return locations;
    }

    /** 拆分密度：拆分交易笔数与组均笔数，两者都来自拆分异常明细。 */
    private void fillSplittingStatistics(AnalysisResultStore store,
                                         ResultDrivenEvaluator.AnalysisStatistics statistics) {
        int groups = 0;
        long transactions = 0;
        boolean estimated = false;
        List<AnomalyDetector.AnomalyTransaction> anomalies = store.getAnomalyTransactions();
        if (anomalies != null) {
            for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
                if (anomaly == null || !"拆分交易".equals(anomaly.getAnomalyType())) continue;
                groups++;
                List<List<String>> related = anomaly.getRelatedTransactions();
                if (related != null && !related.isEmpty()) {
                    transactions += related.size();
                } else {
                    // 单组明细缺失：按拆分成立的最小笔数 2 笔保守估算
                    transactions += 2;
                    estimated = true;
                }
            }
        }
        if (groups == 0 && store.getSplittingCount() > 0) {
            // 取不到分组明细时不伪造「组数=笔数」：按每组最少 2 笔估算，并在依据中标注
            groups = store.getSplittingCount();
            transactions = (long) groups * 2;
            estimated = true;
        }
        statistics.setSplittingCount(groups);
        statistics.setSplittingTransactionCount(transactions);
        statistics.setAvgSplittingGroupSize(groups > 0 ? (double) transactions / groups : 0);
        statistics.setSplittingEstimated(estimated);
    }

    /** 对手方集中度：只读 AccountProfileService 在评分前算好并写入 store 的结果。 */
    private void fillConcentrationStatistics(AnalysisResultStore store,
                                              ResultDrivenEvaluator.AnalysisStatistics statistics) {
        statistics.setTop3ConcentrationRate(store.getConcentrationRate());
        statistics.setTop1CounterpartyRate(store.getTop1CounterpartyRate());

        // 点名前三对手方：与集中度评分同读分类落库的对手方汇总（Summary.partyStats），
        // 不再从流水或五桶拆分重建；分母、分子与 AccountProfileService 完全一致。
        TransactionCategoryAnalyzer.Summary category = store.getCategorySummary();
        if (category == null || category.partyStats.isEmpty()) return;

        BigDecimal totalOutflow = BigDecimal.ZERO;
        List<TransactionCategoryAnalyzer.PartyStat> named = new ArrayList<>();
        for (TransactionCategoryAnalyzer.PartyStat party : category.partyStats.values()) {
            // 对手方缺失不进分子也不进分母，与集中度评分口径一致
            if (party.missing()) continue;
            totalOutflow = totalOutflow.add(party.expense);
            if (party.receiverExpense().signum() > 0) named.add(party);
        }
        if (totalOutflow.signum() <= 0) return;

        named.sort((a, b) -> b.receiverExpense().compareTo(a.receiverExpense()));
        List<ResultDrivenEvaluator.AnalysisStatistics.CounterpartyBrief> top = new ArrayList<>();
        for (int i = 0; i < Math.min(3, named.size()); i++) {
            TransactionCategoryAnalyzer.PartyStat party = named.get(i);
            BigDecimal outflow = party.receiverExpense();
            double share = outflow
                    .multiply(BigDecimal.valueOf(100))
                    .divide(totalOutflow, 2, RoundingMode.HALF_UP)
                    .doubleValue();
            top.add(new ResultDrivenEvaluator.AnalysisStatistics.CounterpartyBrief(
                    party.displayName, outflow, party.income, share, false));
        }
        statistics.setTopCounterparties(top);
    }

    /** 现金明细：取异常结果中金额最大的一笔现金交易，仅用于描述点名。 */
    private void fillCashDetail(AnalysisResultStore store,
                                ResultDrivenEvaluator.AnalysisStatistics statistics) {
        List<AnomalyDetector.AnomalyTransaction> anomalies = store.getAnomalyTransactions();
        if (anomalies == null) return;
        AnomalyDetector.AnomalyTransaction largest = null;
        BigDecimal max = BigDecimal.ZERO;
        for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
            if (anomaly == null || !"现金交易".equals(anomaly.getAnomalyType())) continue;
            if (anomaly.getTime() == null || anomaly.getAmount() == null) continue;
            BigDecimal amount = anomaly.getAmount().abs();
            if (amount.signum() <= 0) continue;
            if (largest == null || amount.compareTo(max) > 0) {
                largest = anomaly;
                max = amount;
            }
        }
        if (largest == null) return;
        statistics.setLargestCashTime(largest.getTime()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        statistics.setLargestCashAmount(max);
        String dc = largest.getDebitCredit() != null ? largest.getDebitCredit() : "";
        statistics.setLargestCashDirection(dc.contains("进") || dc.contains("收入") ? "存现" : "取现");
    }

    /** 夜间交易：直接取异常检测结果中的「非常规时间交易」，保证笔数与金额同源 */
    private void fillUnusualTimeStatistics(AnalysisResultStore store,
                                           ResultDrivenEvaluator.AnalysisStatistics statistics) {
        List<AnomalyDetector.AnomalyTransaction> anomalies = store.getAnomalyTransactions();
        if (anomalies == null || anomalies.isEmpty()) {
            statistics.setUnusualTimeCount(store.getUnusualTimeCount());
            statistics.setUnusualTimeAmount(BigDecimal.ZERO);
            return;
        }
        int count = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (AnomalyDetector.AnomalyTransaction anomaly : anomalies) {
            if (anomaly == null || !"非常规时间交易".equals(anomaly.getAnomalyType())) continue;
            count++;
            if (anomaly.getAmount() != null) amount = amount.add(anomaly.getAmount().abs());
        }
        statistics.setUnusualTimeCount(count);
        statistics.setUnusualTimeAmount(amount);
    }

    /**
     * 资金归集：只统计「锚账户收到 ≥2 个不同非工资来源账户来账后转出」的汇聚路径；
     * 同一对手多笔只算 1 个来源，工资代发方不计入来源数。
     */
    private void fillFundFlowStructure(AnalysisResultStore store,
                                       ResultDrivenEvaluator.AnalysisStatistics statistics) {
        List<FundFlowAnalyzer.FundPath> paths = store.getFundPaths();
        if (paths == null) return;
        Set<String> salaryCounterparties = loadSalaryCounterparties(store);

        int pooled = 0;
        int depthSum = 0;
        int maxDepth = 0;
        BigDecimal pooledIn = BigDecimal.ZERO;
        BigDecimal pooledOut = BigDecimal.ZERO;
        Set<String> allSources = new LinkedHashSet<>();
        FundFlowAnalyzer.FundPath anchorPath = null;
        BigDecimal anchorMax = BigDecimal.ZERO;
        for (FundFlowAnalyzer.FundPath path : paths) {
            if (path == null) continue;
            if (path.isPooled()) {
                Set<String> sources = pooledSources(path, salaryCounterparties);
                if (sources.size() < 2) {
                    continue;
                }
                pooled++;
                allSources.addAll(sources);
                if (path.getAnchorAmount() != null) {
                    pooledIn = pooledIn.add(path.getAnchorAmount());
                    if (path.getAnchorAmount().compareTo(anchorMax) > 0) {
                        anchorMax = path.getAnchorAmount();
                        anchorPath = path;
                    }
                }
                if (path.getOutflowAmount() != null) pooledOut = pooledOut.add(path.getOutflowAmount());
                int depth = path.getSteps() != null ? path.getSteps().size() : 0;
                depthSum += depth;
                maxDepth = Math.max(maxDepth, depth);
            }
        }
        statistics.setTotalPathCount(paths.size());
        statistics.setPooledPathCount(pooled);
        statistics.setPooledSourceCount(allSources.size());
        statistics.setPooledTotalAmount(pooledIn);
        statistics.setPooledOutflowAmount(pooledOut);
        statistics.setPooledAnchorLabel(anchorLabel(anchorPath, store.getTargetPerson()));
        statistics.setLongPathCount(maxDepth >= 4 ? 1 : 0);
        statistics.setMaxPathDepth(maxDepth);
        statistics.setAvgPathDepth(pooled == 0 ? 0 : (double) depthSum / pooled);
    }

    /** 工资代发对手方：复用收支缺口同一套工资识别（FamilyFlowClassifier） */
    private Set<String> loadSalaryCounterparties(AnalysisResultStore store) {
        Set<String> salary = new LinkedHashSet<>();
        // 工资对手方由分析层判定一次并落 store，评分链路只读
        IncomeGapAnalyzer.Result gapResult = store.getIncomeGapResult();
        if (gapResult == null || gapResult.salaryCounterparties == null) return salary;
        for (String cp : gapResult.salaryCounterparties) {
            String key = normalizeName(cp);
            if (!key.isEmpty()) salary.add(key);
        }
        return salary;
    }

    /** 一条汇聚路径的来源账户：取进账步骤的不同对手方，剔除工资代发与未知对手方 */
    private static Set<String> pooledSources(FundFlowAnalyzer.FundPath path,
                                             Set<String> salaryCounterparties) {
        Set<String> sources = new LinkedHashSet<>();
        if (path.getSteps() == null) return sources;
        for (FundFlowAnalyzer.Transaction step : path.getSteps()) {
            if (step == null || !"进".equals(step.debitCredit)) continue;
            String cp = normalizeName(step.counterparty);
            if (cp.isEmpty() || "未知".equals(cp) || "-".equals(cp)) continue;
            if (salaryCounterparties.contains(cp)) continue;
            sources.add(cp);
        }
        return sources;
    }

    private static String normalizeName(String name) {
        if (name == null) return "";
        return NAME_WS.matcher(name).replaceAll("").trim();
    }

    /** 汇入金额最大的锚账户：户名 + 本方账号尾号；取不到账号时只写户名 */
    private static String anchorLabel(FundFlowAnalyzer.FundPath path, String person) {
        String name = person != null ? person.trim() : "";
        if (path == null || path.getSteps() == null) return name;
        String account = "";
        for (FundFlowAnalyzer.Transaction step : path.getSteps()) {
            if (step != null && step.account != null && !step.account.trim().isEmpty()) {
                account = step.account.trim();
                break;
            }
        }
        if (account.isEmpty()) return name;
        String tail = account.length() > 4 ? account.substring(account.length() - 4) : account;
        return name.isEmpty() ? "尾号" + tail : name + " 尾号" + tail;
    }

    private static final java.util.regex.Pattern NAME_WS =
            java.util.regex.Pattern.compile("[\\s　​]");

    /**
     * 收入申报倍数：分子取分类落库的「其他流入」（各子类转入扣除工资薪酬、信托理财、
     * 家庭保险、证券基金四项），分母为同期申报收入；年份跟随申报数据实际覆盖区间。
     * 分子只读 {@link com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodStat}，
     * 评分侧不再扫流水、不再保留旧聚合口径。
     */
    private void fillIncomeDeclaration(AnalysisResultStore store,
                                       ResultDrivenEvaluator.AnalysisStatistics statistics) {
        IncomeGapAnalyzer.Result gap = store.getIncomeGapResult();
        com.bankflow.analysis.TransactionCategoryAnalyzer.Summary category = store.getCategorySummary();
        if (gap == null || !gap.hasTaxData || category == null) {
            statistics.setHasTaxData(false);
            statistics.setPeriodOtherInflow(BigDecimal.ZERO);
            statistics.setPeriodTaxIncome(BigDecimal.ZERO);
            statistics.setIncomeYears(new ArrayList<>());
            statistics.setIncomeMultiple(-1);
            return;
        }

        // 申报覆盖年份：个税申报收入大于 0 的年份区间
        int startYear = Integer.MAX_VALUE;
        int endYear = Integer.MIN_VALUE;
        for (IncomeGapAnalyzer.GapRow row : gap.years) {
            if (row != null && row.taxIncome != null && row.taxIncome.signum() > 0) {
                startYear = Math.min(startYear, row.year);
                endYear = Math.max(endYear, row.year);
            }
        }
        if (startYear > endYear) {
            statistics.setHasTaxData(false);
            statistics.setPeriodOtherInflow(BigDecimal.ZERO);
            statistics.setPeriodTaxIncome(BigDecimal.ZERO);
            statistics.setIncomeYears(new ArrayList<>());
            statistics.setIncomeMultiple(-1);
            return;
        }

        BigDecimal otherInflow = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        List<ResultDrivenEvaluator.AnalysisStatistics.IncomeYear> years = new ArrayList<>();
        for (IncomeGapAnalyzer.GapRow row : gap.years) {
            if (row == null || row.year < startYear || row.year > endYear) continue;
            com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodStat stat = category.yearStat(row.year);
            BigDecimal other = stat != null ? stat.otherInflow() : BigDecimal.ZERO;
            BigDecimal taxIncome = row.taxIncome != null ? row.taxIncome : BigDecimal.ZERO;
            otherInflow = otherInflow.add(other);
            tax = tax.add(taxIncome);
            years.add(new ResultDrivenEvaluator.AnalysisStatistics.IncomeYear(
                    row.year, other, taxIncome));
        }

        statistics.setHasTaxData(true);
        statistics.setPeriodOtherInflow(otherInflow);
        statistics.setPeriodTaxIncome(tax);
        statistics.setIncomeYears(years);
        statistics.setIncomeMultiple(tax.signum() > 0
                ? otherInflow.divide(tax, 2, RoundingMode.HALF_UP).doubleValue() : -1);
    }

    /** 资金形态：取各资金爆发期的比例最大值，避开绝对金额。 */
    private void fillFundPattern(AnalysisResultStore store,
                                 ResultDrivenEvaluator.AnalysisStatistics statistics) {
        String subject = store.getTargetPerson();
        if (subject == null || subject.trim().isEmpty()) return;

        List<TransactionRecord> records = store.getSubjectTransactions();
        if (records == null || records.isEmpty()) {
            records = DataFilterUtil.filterRecordsByName(store.getDeduplicatedTransactions(), subject);
        }
        if (records == null || records.isEmpty()) return;

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(records);
        statistics.setBurstPeriodCount(periods != null ? periods.size() : 0);
        statistics.setBurstPeriods(periods);
        if (periods == null) return;

        double fastOutSameDay = 0;
        double fastOut3Day = 0;
        double matchedFastOut = 0;
        double roundAmount = 0;
        double backflow = 0;
        double hhi = 0;
        double riskScore = 0;
        for (BurstPeriod period : periods) {
            fastOutSameDay = Math.max(fastOutSameDay, period.getFastOutSameDayRatio());
            fastOut3Day = Math.max(fastOut3Day, period.getFastOut3DayRatio());
            matchedFastOut = Math.max(matchedFastOut, period.getMatchedFastOutRatio());
            roundAmount = Math.max(roundAmount, period.getRoundAmountRatio());
            backflow = Math.max(backflow, period.getBackflowRatio());
            hhi = Math.max(hhi, period.getTopInflowHhi());
            riskScore = Math.max(riskScore, period.getRiskScore());
        }
        statistics.setBurstFastOutSameDayRatio(fastOutSameDay);
        statistics.setBurstFastOut3DayRatio(fastOut3Day);
        statistics.setBurstMatchedFastOutRatio(matchedFastOut);
        statistics.setBurstRoundAmountRatio(roundAmount);
        statistics.setBurstBackflowRatio(backflow);
        statistics.setBurstTopInflowHhi(hhi);
        statistics.setBurstRiskScore(riskScore);
    }

    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /**
     * 生成「看依据」里的四层内容：
     * 首屏一句话判断 + 资金叙事（按时间分期的阶段陈述、收尾大额腾挪、资金落点）
     * + 支撑事实（可回溯原始行号，本人对划/理财申赎只在标记列与口径行出现，不单独成段）。
     * 数字全部来自 AnalysisResultStore 已有结果与现有分析接口，只陈述事实与口径，不做定性、不参与评分。
     */
    public void buildNarrative(AnalysisResultStore store, int propertyUnits, RiskAssessment assessment) {
        String subject = store.getTargetPerson();
        if (subject == null || subject.trim().isEmpty()) return;

        List<TransactionRecord> records = store.getSubjectTransactions();
        if (records == null || records.isEmpty()) {
            records = DataFilterUtil.filterRecordsByName(store.getDeduplicatedTransactions(), subject);
        }
        if (records == null || records.isEmpty()) return;

        // 对划/理财申赎取分析层唯一结果，不在评分链路重算
        IncomeGapAnalyzer.Result gapResult = store.getIncomeGapResult();
        InternalTransferAnalyzer.Result transfer = gapResult != null && gapResult.transfers != null
                ? gapResult.transfers
                : null;
        AnnualAlignmentAnalyzer.Result alignment =
                AnnualAlignmentAnalyzer.analyze(subject, records, store.getTaxIncomeRecords());
        assessment.setAlignment(alignment);
        // 分析层无对划结果时不产出叙事，评分链路不再自行配对
        if (transfer == null) return;

        // 剔除本人账户对划与理财申赎后的按年流入：判断性表述统一使用此口径
        Map<Integer, BigDecimal> netInByYear = new HashMap<>();
        Map<Integer, Integer> netInCountByYear = new HashMap<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (!TransactionClassifier.isInflow(r)) continue;
            if (isDeductedInflow(r, transfer)) continue;
            int year = r.time.getYear();
            netInByYear.merge(year, amountOf(r), BigDecimal::add);
            netInCountByYear.merge(year, 1, Integer::sum);
        }

        List<AnnualAlignmentAnalyzer.YearRow> allYears = new ArrayList<>(alignment.years);
        allYears.sort(Comparator.comparingInt(row -> row.year));
        if (allYears.isEmpty()) return;

        // 申报覆盖期与申报收入统一取收支缺口结果：与收入申报评分、概览「待核实」倍数同源
        int taxStartYear = -1;
        int taxEndYear = -1;
        BigDecimal periodTax = BigDecimal.ZERO;
        BigDecimal periodOtherInflow = BigDecimal.ZERO;
        int taxYearCount = 0;
        if (gapResult != null && gapResult.years != null) {
            for (IncomeGapAnalyzer.GapRow row : gapResult.years) {
                if (row == null || row.taxIncome == null || row.taxIncome.signum() <= 0) continue;
                taxYearCount++;
                if (taxStartYear < 0 || row.year < taxStartYear) taxStartYear = row.year;
                if (row.year > taxEndYear) taxEndYear = row.year;
                periodTax = periodTax.add(row.taxIncome);
            }
        }
        boolean hasTaxRange = taxStartYear > 0;
        int periodStartYear = hasTaxRange ? taxStartYear : 0;
        int periodEndYear = hasTaxRange ? taxEndYear : Integer.MAX_VALUE;

        // 区间转入读分类落库（totalIncome 已剔除本人互转）
        TransactionCategoryAnalyzer.Summary category = store.getCategorySummary();
        BigDecimal periodInflow = BigDecimal.ZERO;
        int periodYearCount = 0;
        for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
            if (row.year < periodStartYear || row.year > periodEndYear) continue;
            periodYearCount++;
            periodInflow = periodInflow.add(categoryYearInflow(category, row.year));
        }
        if (periodYearCount == 0) return;

        // 其他转入同样按申报年份区间汇总分类「其他转入」，保证三处倍数完全一致
        if (hasTaxRange) {
            for (IncomeGapAnalyzer.GapRow row : gapResult.years) {
                if (row == null || row.year < periodStartYear || row.year > periodEndYear) continue;
                if (row.taxIncome == null || row.taxIncome.signum() <= 0) continue;
                TransactionCategoryAnalyzer.PeriodStat stat = category != null ? category.yearStat(row.year) : null;
                periodOtherInflow = periodOtherInflow.add(stat != null ? stat.otherInflow() : BigDecimal.ZERO);
            }
        }
        boolean hasTaxData = taxYearCount > 0;

        BigDecimal diff = periodInflow.subtract(periodTax);
        assessment.setPeriodInflow(periodInflow);
        assessment.setPeriodTax(periodTax);
        assessment.setHasTaxData(hasTaxData);
        // 收入倍数统一口径：分子=分类「其他转入」（已扣除工资/理财/保险/证券），分母=同期个税申报收入
        BigDecimal multiple = hasTaxData && periodTax.signum() > 0
                ? periodOtherInflow.divide(periodTax, 2, RoundingMode.HALF_UP) : null;

        // ---------- 首屏一句话判断：只留申报对比结论，不写起算年份 ----------
        if (hasTaxData && multiple != null) {
            assessment.setHeadline("同期个税申报收入 " + yuan(periodTax) + " 元，申报之外的其他转入为其 "
                    + multiple.toPlainString() + " 倍，差额 " + yuan(diff) + " 元。");
        } else if (hasTaxData) {
            assessment.setHeadline("同期个税申报收入 " + yuan(periodTax) + " 元，差额 " + yuan(diff) + " 元。");
        } else {
            assessment.setHeadline("同期未采集到个人所得税申报收入，差额与倍数暂不计算。");
        }

        // ---------- 按时间分期：规则全部由数据触发 ----------
        int firstDataYear = allYears.get(0).year;
        int lastDataYear = allYears.get(allYears.size() - 1).year;

        LocalDate firstDate = null;
        LocalDate lastDate = null;
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            LocalDate d = r.time.toLocalDate();
            if (firstDate == null || d.isBefore(firstDate)) firstDate = d;
            if (lastDate == null || d.isAfter(lastDate)) lastDate = d;
        }
        if (firstDate == null) return;

        // 规模跃升点：年转入 ≥ 前三年均值 2 倍且 ≥ 500 万元（首个满足的年份；年转入读分类年度转入）
        int jumpYear = -1;
        BigDecimal jumpRatio = null;
        List<AnnualAlignmentAnalyzer.YearRow> priorActive = new ArrayList<>();
        for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
            BigDecimal curIn = categoryYearInflow(category, row.year);
            if (curIn.signum() <= 0) continue;
            if (priorActive.size() >= 2) {
                int n = Math.min(3, priorActive.size());
                BigDecimal sum = BigDecimal.ZERO;
                for (int i = priorActive.size() - n; i < priorActive.size(); i++) {
                    sum = sum.add(categoryYearInflow(category, priorActive.get(i).year));
                }
                BigDecimal avg = sum.divide(new BigDecimal(n), 2, RoundingMode.HALF_UP);
                if (avg.signum() > 0
                        && curIn.compareTo(avg.multiply(JUMP_MULTIPLE)) >= 0
                        && curIn.compareTo(JUMP_MIN_INFLOW) >= 0) {
                    jumpYear = row.year;
                    jumpRatio = curIn.divide(avg, 2, RoundingMode.HALF_UP);
                    break;
                }
            }
            priorActive.add(row);
        }

        List<Integer> cuts = new ArrayList<>();
        cuts.add(firstDataYear);
        if (jumpYear > firstDataYear && jumpYear <= lastDataYear) cuts.add(jumpYear);
        if (taxStartYear > firstDataYear && taxStartYear <= lastDataYear && !cuts.contains(taxStartYear)) {
            cuts.add(taxStartYear);
        }
        cuts.sort(Integer::compareTo);

        List<Phase> phases = new ArrayList<>();
        for (int i = 0; i < cuts.size(); i++) {
            int startYear = cuts.get(i);
            int endYear = (i + 1 < cuts.size()) ? cuts.get(i + 1) - 1 : lastDataYear;
            if (endYear < startYear) continue;

            String name;
            String reason;
            if (cuts.size() == 1) {
                name = "全期";
                reason = "数据覆盖 " + dateStr(firstDate) + " 至 " + dateStr(lastDate) + "，期间未触发跃升或申报分界";
            } else if (startYear == taxStartYear) {
                name = "有申报数据可比期";
                reason = "自 " + startYear + " 年起有个税申报记录，可与流水逐年比对";
            } else if (startYear == jumpYear) {
                name = "规模跃升期";
                reason = startYear + " 年转入达到前三年均值的 " + jumpRatio.toPlainString()
                        + " 倍，且单年转入不少于 " + wan(JUMP_MIN_INFLOW);
            } else if (i == 0) {
                name = "起步期";
                reason = "首笔交易起至下一分界年前一年；期间未出现「年转入 ≥ 前三年均值 "
                        + JUMP_MULTIPLE.toPlainString() + " 倍且单年 ≥ " + wan(JUMP_MIN_INFLOW) + "」的跃升点";
            } else {
                name = "数据覆盖期";
                reason = "按相邻分期边界衔接";
            }

            LocalDate start = (i == 0) ? firstDate : LocalDate.of(startYear, 1, 1);
            LocalDate end = (i + 1 == cuts.size()) ? lastDate : LocalDate.of(endYear, 12, 31);
            Phase phase = new Phase(name, reason, start, end);
            for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
                if (row.year >= startYear && row.year <= endYear) phase.years.add(row);
            }
            for (TransactionRecord r : records) {
                if (r == null || r.time == null) continue;
                LocalDate d = r.time.toLocalDate();
                if (!d.isBefore(start) && !d.isAfter(end)) phase.records.add(r);
            }
            phases.add(phase);
        }

        for (int pi = 0; pi < phases.size(); pi++) {
            Phase phase = phases.get(pi);
            BigDecimal inflow = BigDecimal.ZERO;
            BigDecimal outflow = BigDecimal.ZERO;
            int inflowCount = 0;
            int outflowCount = 0;
            // 阶段内按年归集：与「区间内转入」同一遍循环、同一剔除口径，
            // 避免年度序列/峰值改用全局按年数据后出现「峰值大于整期流入」的口径混用
            TreeMap<Integer, BigDecimal> phaseInByYear = new TreeMap<>();
            TreeMap<Integer, Integer> phaseInCountByYear = new TreeMap<>();
            for (TransactionRecord r : phase.records) {
                if (r == null) continue;
                if (TransactionClassifier.isInflow(r)) {
                    if (isDeductedInflow(r, transfer)) continue;
                    BigDecimal amount = amountOf(r);
                    inflow = inflow.add(amount);
                    inflowCount++;
                    if (r.time != null) {
                        phaseInByYear.merge(r.time.getYear(), amount, BigDecimal::add);
                        phaseInCountByYear.merge(r.time.getYear(), 1, Integer::sum);
                    }
                } else if (TransactionClassifier.isOutflow(r)) {
                    if (isDeductedOutflow(r, transfer)) continue;
                    outflow = outflow.add(amountOf(r));
                    outflowCount++;
                }
            }

            StringBuilder statement = new StringBuilder();
            statement.append("这一期从 ").append(dateStr(phase.start)).append(" 至 ").append(dateStr(phase.end))
                    .append("，").append(phase.reason).append("。");
            statement.append("区间内转入 ").append(yuan(inflow)).append(" 元（").append(inflowCount)
                    .append(" 笔），区间内转出 ").append(yuan(outflow)).append(" 元（").append(outflowCount).append(" 笔）");
            Integer peakYear = null;
            BigDecimal peakInflow = BigDecimal.ZERO;
            for (Map.Entry<Integer, BigDecimal> e : phaseInByYear.entrySet()) {
                if (e.getValue().signum() <= 0) continue;
                if (peakYear == null || e.getValue().compareTo(peakInflow) > 0) {
                    peakYear = e.getKey();
                    peakInflow = e.getValue();
                }
            }
            if (peakYear != null && phaseInByYear.size() > 1) {
                statement.append("；峰值在 ").append(peakYear).append(" 年，")
                        .append(yuan(peakInflow)).append(" 元（")
                        .append(phaseInCountByYear.getOrDefault(peakYear, 0)).append(" 笔）");
            }
            statement.append("。");

            List<String> metrics = new ArrayList<>();
            if (phaseInByYear.size() <= 8) {
                for (Map.Entry<Integer, BigDecimal> e : phaseInByYear.entrySet()) {
                    metrics.add(e.getKey() + " 年 " + yuan(e.getValue())
                            + " 元 / " + phaseInCountByYear.getOrDefault(e.getKey(), 0) + " 笔");
                }
            } else {
                Map.Entry<Integer, BigDecimal> firstEntry = phaseInByYear.firstEntry();
                Map.Entry<Integer, BigDecimal> lastEntry = phaseInByYear.lastEntry();
                metrics.add("首年 " + firstEntry.getKey() + "：" + yuan(firstEntry.getValue()) + " 元 / "
                        + phaseInCountByYear.getOrDefault(firstEntry.getKey(), 0) + " 笔");
                if (peakYear != null) {
                    metrics.add("峰值 " + peakYear + "：" + yuan(peakInflow) + " 元 / "
                            + phaseInCountByYear.getOrDefault(peakYear, 0) + " 笔");
                }
                if (peakYear == null || !peakYear.equals(lastEntry.getKey())) {
                    metrics.add("末年 " + lastEntry.getKey() + "：" + yuan(lastEntry.getValue()) + " 元 / "
                            + phaseInCountByYear.getOrDefault(lastEntry.getKey(), 0) + " 笔");
                }
                metrics.add("阶段合计 " + yuan(inflow) + " 元 / " + inflowCount + " 笔");
            }
            if (phaseInByYear.size() <= 8) {
                metrics.add("阶段合计 " + yuan(inflow) + " 元 / " + inflowCount + " 笔");
            }

            for (CpStat stat : topCounterparties(subject, phase.records, transfer)) {
                String cpType = counterpartyType(stat.name);
                statement.append(stat.name).append("（").append(cpType)
                        .append("）累计转入 ").append(yuan(stat.inflow)).append(" 元（").append(stat.inCount)
                        .append(" 笔），首笔 ").append(dateStr(stat.first.toLocalDate())).append("、末笔 ")
                        .append(dateStr(stat.last.toLocalDate()));
                if (stat.outflow.signum() == 0) {
                    if ("代发户".equals(cpType)) {
                        statement.append("；该户为代发/代付通道，转入为工资等代发入账，本人对其无转出。");
                    } else {
                        statement.append("；本人对其转出 0.00 元，资金单向转入。");
                    }
                } else {
                    statement.append("；本人对其转出 ").append(yuan(stat.outflow)).append(" 元，方向为净")
                            .append(stat.inflow.compareTo(stat.outflow) >= 0 ? "转入" : "转出").append("。");
                }
                metrics.add(stat.name + " 转入 " + yuan(stat.inflow) + " 元 / " + stat.inCount + " 笔");
            }

            String caliber = "阶段合计、年度序列与峰值均按剔除口径：已剔除本人账户间划转（含同卡对倒）与理财申赎"
                    + "（流出侧同步剔除）；保险往来不并入剔除。持续型大额对手方口径："
                    + "阶段内累计转入 ≥ " + wan(PERSISTENT_COUNTERPARTY_MIN_INFLOW)
                    + "、≥2 笔且跨自然年；企业/机构/个人按对手方名称判定，代付/代发专户（含批量代付、过渡户）单列为代发户。";
            if (pi == phases.size() - 1) caliber += " 末年为数据截止当年，可能不完整。";
            assessment.addNarrative(new Narrative(
                    phase.name + "（" + phase.start.getYear() + "–" + phase.end.getYear() + "）",
                    statement.toString(), metrics, caliber));
        }

        // ---------- 收尾：最近一次同日大额一进一出 ----------
        buildTailNarrative(subject, records, allYears, lastDataYear, lastDate, transfer,
                netInByYear, netInCountByYear, assessment);

        // ---------- 资金落点 ----------
        BigDecimal propertyPrice = propertyPrice(store, subject);
        String assetStatement = buildAssetConclusion(store, subject, propertyUnits);
        String assetPrefix = "资产登记：";
        if (assetStatement.startsWith(assetPrefix)) {
            assetStatement = assetStatement.substring(assetPrefix.length());
        }
        if (propertyPrice.signum() > 0 && diff.signum() > 0) {
            assetStatement += " 该登记交易价相当于同期差额的 "
                    + percent(propertyPrice, diff) + "。";
        }
        assessment.addNarrative(new Narrative("资金落点：不动产与车辆", assetStatement,
                assetMetrics(store, propertyUnits),
                "不动产按权利人 + 不动产单元号去重；登记交易价取自权属登记，非评估价。"));

        // ---------- 主要问题：来源 / 去向 / 时间（固定三条，互不重叠） ----------
        buildMainIssues(subject, records, transfer, store, assessment, periodInflow,
                periodStartYear, periodEndYear, lastDate);
    }

    /**
     * 主要问题：固定「来源 / 去向 / 时间」三个维度，每条只陈述事实与数字，
     * 证据只挂在该条自己的流水或资产记录上（最多 10 笔）。
     * 口径：申报覆盖期（无申报数据时按全期）、已剔除本人账户间划转（含同卡对倒）与理财申赎，与收支卡片同源。
     */
    private void buildMainIssues(String subject, List<TransactionRecord> records,
                                 InternalTransferAnalyzer.Result transfer,
                                 AnalysisResultStore store, RiskAssessment assessment,
                                 BigDecimal periodInflow, int periodStartYear, int periodEndYear,
                                 LocalDate lastDate) {
        List<TransactionRecord> inflows = new ArrayList<>();
        List<TransactionRecord> outflows = new ArrayList<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (r.time.getYear() < periodStartYear || r.time.getYear() > periodEndYear) continue;
            if (amountOf(r).signum() <= 0) continue;
            if (TransactionClassifier.isInflow(r)) {
                if (!isDeductedInflow(r, transfer)) inflows.add(r);
            } else if (TransactionClassifier.isOutflow(r)) {
                if (!isDeductedOutflow(r, transfer)) outflows.add(r);
            }
        }
        addSourceIssue(inflows, outflows, transfer, periodInflow, assessment);
        addDestinationIssue(subject, store, outflows, transfer, periodInflow,
                periodStartYear, periodEndYear, assessment);
        addTimeIssue(subject, records, inflows, transfer, periodInflow, lastDate, assessment);
    }

    /** 来源：非自然人对手方的数量、累计转入、占区间流入比例，以及具名例证 */
    private void addSourceIssue(List<TransactionRecord> inflows, List<TransactionRecord> outflows,
                                InternalTransferAnalyzer.Result transfer,
                                BigDecimal periodInflow, RiskAssessment assessment) {
        Map<String, CpStat> stats = new LinkedHashMap<>();
        for (TransactionRecord r : inflows) {
            String display = r.counterparty != null ? r.counterparty.trim() : "";
            if (display.isEmpty()) continue;
            String key = DataFilterUtil.normalizeName(display);
            if (key.isEmpty()) continue;
            CpStat stat = stats.get(key);
            if (stat == null) {
                stat = new CpStat(display);
                stat.key = key;
                stats.put(key, stat);
            }
            stat.inflow = stat.inflow.add(amountOf(r));
            stat.inCount++;
            if (stat.first == null || r.time.isBefore(stat.first)) stat.first = r.time;
            if (stat.last == null || r.time.isAfter(stat.last)) stat.last = r.time;
            stat.rows.add(r);
        }

        Map<String, BigDecimal> outByCp = new HashMap<>();
        for (TransactionRecord r : outflows) {
            String key = DataFilterUtil.normalizeName(r.counterparty != null ? r.counterparty : "");
            if (key.isEmpty()) continue;
            outByCp.merge(key, amountOf(r), BigDecimal::add);
        }

        List<CpStat> nonNatural = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int oneWay = 0;
        for (CpStat stat : stats.values()) {
            if ("个人".equals(counterpartyType(stat.name))) continue;
            nonNatural.add(stat);
            total = total.add(stat.inflow);
            if (outByCp.getOrDefault(stat.key, BigDecimal.ZERO).signum() == 0) oneWay++;
        }
        if (nonNatural.isEmpty()) {
            assessment.addMainIssue(new MainIssue("来源",
                    "本人账户转入中非自然人对手方 0 个。",
                    BigDecimal.ZERO, Collections.emptyList()));
            return;
        }

        nonNatural.sort((a, b) -> b.inflow.compareTo(a.inflow));
        int shown = Math.min(3, nonNatural.size());
        StringBuilder sb = new StringBuilder();
        sb.append("非自然人对手方 ").append(nonNatural.size())
                .append(" 个，累计转入 ").append(yuan(total)).append(" 元，占区间内转入 ")
                .append(percent(total, periodInflow))
                .append("；其中本人对其无转出的 ").append(oneWay).append(" 个。例证：");
        List<TransactionRecord> rows = new ArrayList<>();
        for (int i = 0; i < shown; i++) {
            CpStat stat = nonNatural.get(i);
            if (i > 0) sb.append("；");
            sb.append(stat.name).append("，累计转入 ").append(yuan(stat.inflow)).append(" 元（")
                    .append(stat.inCount).append(" 笔），首笔 ").append(stat.first.toLocalDate())
                    .append("、末笔 ").append(stat.last.toLocalDate()).append("，");
            BigDecimal out = outByCp.getOrDefault(stat.key, BigDecimal.ZERO);
            if (out.signum() == 0) {
                sb.append("单向");
            } else {
                sb.append("双向（本人转出 ").append(yuan(out)).append(" 元）");
            }
            rows.addAll(stat.rows);
        }
        sb.append("。");
        assessment.addMainIssue(new MainIssue("来源", sb.toString(), total, evidenceOf(rows, transfer)));
    }

    /** 去向：区间流入与名下不动产登记价的比例，以及同期转出结构 */
    private void addDestinationIssue(String subject, AnalysisResultStore store,
                                     List<TransactionRecord> outflows,
                                     InternalTransferAnalyzer.Result transfer,
                                     BigDecimal periodInflow, int periodStartYear, int periodEndYear,
                                     RiskAssessment assessment) {
        String ownerKey = subject.replaceAll("\\s+", "").trim();
        Map<String, PropertyRecord> unique = new LinkedHashMap<>();
        for (PropertyRecord p : store.getPropertyRecords()) {
            if (p == null || !ownerKey.equals(p.ownerKey())) continue;
            PropertyRecord existing = unique.get(p.dedupKey());
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                unique.put(p.dedupKey(), p);
            }
        }

        BigDecimal assetTotal = BigDecimal.ZERO;
        List<FactRow> assetFacts = new ArrayList<>();
        for (PropertyRecord p : unique.values()) {
            BigDecimal price = p.getTransactionAmount() != null
                    ? p.getTransactionAmount() : BigDecimal.ZERO;
            assetTotal = assetTotal.add(price);
            if (assetFacts.size() < 10) {
                String date = p.getRegisterDate() != null && !p.getRegisterDate().trim().isEmpty()
                        ? p.getRegisterDate().trim() : "—";
                String location = p.getLocation() != null && !p.getLocation().trim().isEmpty()
                        ? p.getLocation().trim() : "坐落未登记";
                assetFacts.add(new FactRow(date, "不动产", price, location, "—", "—", "登记", 0));
            }
        }

        int vehicleCount = 0;
        List<VehicleRecord> vehicles = store.getVehicleRecords() != null
                ? store.getVehicleRecords() : Collections.emptyList();
        for (VehicleRecord v : vehicles) {
            if (v == null || v.getOwnerName() == null) continue;
            if (!ownerKey.equals(v.getOwnerName().replaceAll("\\s+", "").trim())) continue;
            vehicleCount++;
            if (assetFacts.size() < 10) {
                String label = v.getBrand() != null ? v.getBrand().trim() : "";
                if (v.getPlateNumber() != null && !v.getPlateNumber().trim().isEmpty()) {
                    label = label.isEmpty() ? v.getPlateNumber().trim()
                            : label + " " + v.getPlateNumber().trim();
                }
                if (label.isEmpty()) label = "车辆登记";
                String date = v.getRegisterDate() != null && !v.getRegisterDate().trim().isEmpty()
                        ? v.getRegisterDate().trim() : "—";
                assetFacts.add(new FactRow(date, "车辆", null, label, "—", "—", "登记", 0));
            }
        }

        String subjectName = DataFilterUtil.normalizeName(subject);
        BigDecimal naturalTotal = BigDecimal.ZERO;
        int naturalCount = 0;
        BigDecimal cashTotal = BigDecimal.ZERO;
        int cashCount = 0;
        for (TransactionRecord r : outflows) {
            String name = r.counterparty != null ? r.counterparty.trim() : "";
            if (!name.isEmpty()
                    && !"个人".equals(counterpartyType(name))
                    && !subjectName.equals(DataFilterUtil.normalizeName(name))) {
                // 非自然人，不计入「转至自然人」
            } else if (!name.isEmpty() && !subjectName.equals(DataFilterUtil.normalizeName(name))) {
                naturalTotal = naturalTotal.add(amountOf(r));
                naturalCount++;
            }
            if (isCashTransaction(r)) {
                cashTotal = cashTotal.add(amountOf(r));
                cashCount++;
            }
        }

        BigDecimal wealthInsuranceTotal = BigDecimal.ZERO;
        int wealthInsuranceCount = 0;
        // 理财与保险转出取分类落库的年度子类单元格，与交易类型统计、收支缺口同一个数；
        // 分类缺失时保持 0，不再退回 InternalTransferAnalyzer 的关键词识别集合
        com.bankflow.analysis.TransactionCategoryAnalyzer.Summary category = store.getCategorySummary();
        if (category != null) {
            for (com.bankflow.analysis.TransactionCategoryAnalyzer.PeriodStat stat : category.yearStats) {
                if (stat.year < periodStartYear || stat.year > periodEndYear) continue;
                for (String sub : new String[]{com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_FINANCE,
                        com.bankflow.analysis.TransactionCategoryAnalyzer.SUB_INSURANCE}) {
                    com.bankflow.analysis.TransactionCategoryAnalyzer.CellStat cell = stat.subCells.get(sub);
                    if (cell == null) continue;
                    wealthInsuranceTotal = wealthInsuranceTotal.add(cell.expense);
                    wealthInsuranceCount += cell.expenseCount;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("本人账户转入 ").append(yuan(periodInflow)).append(" 元");
        if (assetTotal.signum() > 0) {
            sb.append("；名下不动产登记价合计 ").append(yuan(assetTotal)).append(" 元，占区间内转入 ")
                    .append(percent(assetTotal, periodInflow));
        }
        if (vehicleCount > 0) {
            sb.append("；车辆登记 ").append(vehicleCount).append(" 条（登记信息无成交价）");
        }
        sb.append("。");

        List<String> structure = new ArrayList<>();
        if (naturalTotal.signum() > 0) {
            structure.add("转至自然人 " + yuan(naturalTotal) + " 元（" + naturalCount + " 笔）");
        }
        if (wealthInsuranceTotal.signum() > 0) {
            structure.add("理财与保险 " + yuan(wealthInsuranceTotal) + " 元（" + wealthInsuranceCount + " 笔）");
        }
        if (cashTotal.signum() > 0) {
            structure.add("取现 " + yuan(cashTotal) + " 元（" + cashCount + " 笔）");
        }
        if (!structure.isEmpty()) {
            sb.append("同期转出：").append(String.join("、", structure)).append("。");
        }

        assessment.addMainIssue(new MainIssue("去向", sb.toString(), assetTotal, assetFacts));
    }

    /** 时间：逐年流入、峰值年、连续三年集中度，以及事件后月均与事件前 12 个月月均 */
    private void addTimeIssue(String subject, List<TransactionRecord> records,
                              List<TransactionRecord> inflows,
                              InternalTransferAnalyzer.Result transfer,
                              BigDecimal periodInflow, LocalDate lastDate,
                              RiskAssessment assessment) {
        TreeMap<Integer, BigDecimal> byYear = new TreeMap<>();
        TreeMap<Integer, Integer> countByYear = new TreeMap<>();
        TreeMap<Integer, List<TransactionRecord>> rowsByYear = new TreeMap<>();
        for (TransactionRecord r : inflows) {
            int year = r.time.getYear();
            byYear.merge(year, amountOf(r), BigDecimal::add);
            countByYear.merge(year, 1, Integer::sum);
            rowsByYear.computeIfAbsent(year, k -> new ArrayList<>()).add(r);
        }
        if (byYear.isEmpty()) {
            assessment.addMainIssue(new MainIssue("时间",
                    "未发现本人账户转入记录。",
                    BigDecimal.ZERO, Collections.emptyList()));
            return;
        }

        int lastYear = byYear.lastKey();
        boolean lastIncomplete = lastYear == LocalDate.now().getYear();
        StringBuilder sb = new StringBuilder("逐年转入：");
        boolean first = true;
        for (Map.Entry<Integer, BigDecimal> e : byYear.entrySet()) {
            if (!first) sb.append("；");
            first = false;
            sb.append(e.getKey()).append(" 年 ").append(yuan(e.getValue())).append(" 元（")
                    .append(countByYear.getOrDefault(e.getKey(), 0)).append(" 笔）");
            if (lastIncomplete && e.getKey() == lastYear) {
                sb.append("，截至 ").append(dateStr(lastDate)).append("，当年不完整");
            }
        }
        sb.append("。");

        Integer peakYear = null;
        BigDecimal peak = BigDecimal.ZERO;
        for (Map.Entry<Integer, BigDecimal> e : byYear.entrySet()) {
            if (lastIncomplete && e.getKey() == lastYear) continue;
            if (peakYear == null || e.getValue().compareTo(peak) > 0) {
                peakYear = e.getKey();
                peak = e.getValue();
            }
        }
        if (peakYear == null) {
            peakYear = lastYear;
            peak = byYear.get(lastYear);
        }
        sb.append("峰值年 ").append(peakYear).append("：").append(yuan(peak)).append(" 元（")
                .append(countByYear.getOrDefault(peakYear, 0)).append(" 笔）");

        List<Integer> completeYears = new ArrayList<>();
        for (Integer year : byYear.keySet()) {
            if (lastIncomplete && year == lastYear) continue;
            completeYears.add(year);
        }
        int bestStart = -1;
        BigDecimal bestSum = BigDecimal.ZERO;
        for (int i = 0; i + 2 < completeYears.size(); i++) {
            int y0 = completeYears.get(i);
            int y1 = completeYears.get(i + 1);
            int y2 = completeYears.get(i + 2);
            if (y1 != y0 + 1 || y2 != y1 + 1) continue;
            BigDecimal sum = byYear.get(y0).add(byYear.get(y1)).add(byYear.get(y2));
            if (bestStart < 0 || sum.compareTo(bestSum) > 0) {
                bestStart = y0;
                bestSum = sum;
            }
        }
        if (bestStart > 0) {
            sb.append("；连续 3 年合计最高的一组为 ").append(bestStart).append("–")
                    .append(bestStart + 2).append(" 年，合计 ").append(yuan(bestSum))
                    .append(" 元，占区间内转入 ").append(percent(bestSum, periodInflow));
        }
        sb.append("。");

        Drop drop = findDrop(subject, records, transfer, lastDate);
        if (drop != null) {
            sb.append("事件日 ").append(dateStr(drop.eventDate)).append("，事件后月均 ")
                    .append(yuan(drop.postMonthly)).append(" 元，事件前 12 个月月均 ")
                    .append(yuan(drop.preMonthly)).append(" 元。");
        }

        assessment.addMainIssue(new MainIssue("时间", sb.toString(), peak,
                evidenceOf(rowsByYear.getOrDefault(peakYear, Collections.emptyList()), transfer)));
    }

    /** 事件后断崖：最近一次同日 ≥100 万的一进一出，事件后月均低于事件前 12 个月月均时返回 */
    private Drop findDrop(String subject, List<TransactionRecord> records,
                          InternalTransferAnalyzer.Result transfer, LocalDate lastDate) {
        if (lastDate == null) return null;
        String subjectName = DataFilterUtil.normalizeName(subject);
        TreeMap<LocalDate, List<TransactionRecord>> byDate = new TreeMap<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (transfer.internalInflowSet().contains(r) || transfer.internalOutflowSet().contains(r)) continue;
            if (r.counterparty != null && subjectName.equals(DataFilterUtil.normalizeName(r.counterparty))) continue;
            if (amountOf(r).signum() <= 0) continue;
            byDate.computeIfAbsent(r.time.toLocalDate(), k -> new ArrayList<>()).add(r);
        }

        LocalDate eventDate = null;
        for (LocalDate date : byDate.descendingKeySet()) {
            boolean hasIn = false;
            boolean hasOut = false;
            for (TransactionRecord r : byDate.get(date)) {
                if (amountOf(r).compareTo(TAIL_EVENT_MIN_AMOUNT) < 0) continue;
                if (TransactionClassifier.isInflow(r)) hasIn = true;
                else if (TransactionClassifier.isOutflow(r)) hasOut = true;
            }
            if (hasIn && hasOut) {
                eventDate = date;
                break;
            }
        }
        if (eventDate == null) return null;

        BigDecimal postIn = BigDecimal.ZERO;
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (!r.time.toLocalDate().isAfter(eventDate)) continue;
            if (TransactionClassifier.isInflow(r) && !isDeductedInflow(r, transfer)) {
                postIn = postIn.add(amountOf(r));
            }
        }
        long postDays = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(eventDate, lastDate) + 1);
        BigDecimal postMonthly = postIn.multiply(new BigDecimal("30"))
                .divide(new BigDecimal(postDays), 2, RoundingMode.HALF_UP);

        LocalDate preStart = eventDate.minusDays(365);
        BigDecimal preIn = BigDecimal.ZERO;
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            LocalDate date = r.time.toLocalDate();
            if (date.isBefore(preStart) || !date.isBefore(eventDate)) continue;
            if (TransactionClassifier.isInflow(r) && !isDeductedInflow(r, transfer)) {
                preIn = preIn.add(amountOf(r));
            }
        }
        BigDecimal preMonthly = preIn.divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP);
        if (postMonthly.compareTo(preMonthly) >= 0) return null;

        Drop drop = new Drop();
        drop.eventDate = eventDate;
        drop.postMonthly = postMonthly;
        drop.preMonthly = preMonthly;
        return drop;
    }

    /** 证据流水：按金额从大到小取前 10 笔，带标记列 */
    private List<RiskEvaluator.FactRow> evidenceOf(List<TransactionRecord> rows,
                                                   InternalTransferAnalyzer.Result transfer) {
        List<TransactionRecord> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing((TransactionRecord r) -> amountOf(r)).reversed());
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
        List<FactRow> facts = new ArrayList<>();
        for (TransactionRecord r : sorted) {
            if (facts.size() >= 10) break;
            if (r == null || r.time == null) continue;
            BigDecimal amount = amountOf(r);
            if (amount.signum() <= 0) continue;
            String account = r.counterpartyAccountClean != null ? r.counterpartyAccountClean : "";
            String tail = account.isEmpty() ? "—" : account.substring(Math.max(0, account.length() - 4));
            facts.add(new FactRow(fmt.format(r.time), TransactionClassifier.isInflow(r) ? "进" : "出",
                    amount, counterpartyOf(r), tail, "—", factTag(r, transfer), r.sourceRowIndex));
        }
        return facts;
    }

    /** 收尾段：最近一次同日大额一进一出，并给出事件后与事件前的月均对比 */
    private LocalDate buildTailNarrative(String subject, List<TransactionRecord> records,
                                         List<AnnualAlignmentAnalyzer.YearRow> allYears,
                                         int lastDataYear, LocalDate lastDate,
                                         InternalTransferAnalyzer.Result transfer,
                                         Map<Integer, BigDecimal> netInByYear,
                                         Map<Integer, Integer> netInCountByYear,
                                         RiskAssessment assessment) {
        final BigDecimal eventThreshold = TAIL_EVENT_MIN_AMOUNT;
        final String subjectName = DataFilterUtil.normalizeName(subject);
        TreeMap<LocalDate, List<TransactionRecord>> byDate = new TreeMap<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (transfer.internalInflowSet().contains(r) || transfer.internalOutflowSet().contains(r)) continue;
            // 账号匹配不到的本人对倒（如同一账号内一进一出、对手账号缺失）按对手方姓名再排一次
            if (r.counterparty != null && subjectName.equals(DataFilterUtil.normalizeName(r.counterparty))) continue;
            if (amountOf(r).signum() <= 0) continue;
            LocalDate d = r.time.toLocalDate();
            List<TransactionRecord> list = byDate.get(d);
            if (list == null) {
                list = new ArrayList<>();
                byDate.put(d, list);
            }
            list.add(r);
        }

        LocalDate eventDate = null;
        TransactionRecord eventIn = null;
        TransactionRecord eventOut = null;
        for (Map.Entry<LocalDate, List<TransactionRecord>> entry : byDate.descendingMap().entrySet()) {
            TransactionRecord in = null;
            TransactionRecord out = null;
            for (TransactionRecord r : entry.getValue()) {
                BigDecimal amount = amountOf(r);
                if (amount.compareTo(eventThreshold) < 0) continue;
                if (TransactionClassifier.isInflow(r) && (in == null || amount.compareTo(amountOf(in)) > 0)) {
                    in = r;
                } else if (TransactionClassifier.isOutflow(r) && (out == null || amount.compareTo(amountOf(out)) > 0)) {
                    out = r;
                }
            }
            if (in != null && out != null) {
                eventDate = entry.getKey();
                eventIn = in;
                eventOut = out;
                break;
            }
        }
        if (eventDate == null) return null;

        long minutes = Math.abs(java.time.Duration.between(eventIn.time, eventOut.time).toMinutes());
        BigDecimal postIn = BigDecimal.ZERO;
        int postCount = 0;
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (!r.time.toLocalDate().isAfter(eventDate)) continue;
            if (TransactionClassifier.isInflow(r) && !isDeductedInflow(r, transfer)) {
                postIn = postIn.add(amountOf(r));
                postCount++;
            }
        }
        long postDays = Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(eventDate, lastDate) + 1);
        BigDecimal postMonthly = postIn.multiply(new BigDecimal("30"))
                .divide(new BigDecimal(postDays), 2, RoundingMode.HALF_UP);

        LocalDate preStart = eventDate.minusDays(365);
        BigDecimal preIn = BigDecimal.ZERO;
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            LocalDate d = r.time.toLocalDate();
            if (d.isBefore(preStart) || !d.isBefore(eventDate)) continue;
            if (TransactionClassifier.isInflow(r) && !isDeductedInflow(r, transfer)) {
                preIn = preIn.add(amountOf(r));
            }
        }
        BigDecimal preMonthly = preIn.divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP);

        StringBuilder statement = new StringBuilder();
        statement.append("最近一次同日大额一进一出发生在 ").append(dateStr(eventDate)).append("：")
                .append(counterpartyOf(eventIn)).append(" 转入 ").append(yuan(amountOf(eventIn)))
                .append(" 元（").append(eventIn.time.format(DateTimeFormatter.ofPattern("HH:mm"))).append("），")
                .append(counterpartyOf(eventOut)).append(" 转出 ").append(yuan(amountOf(eventOut)))
                .append(" 元（").append(eventOut.time.format(DateTimeFormatter.ofPattern("HH:mm"))).append("），")
                .append("间隔 ").append(minutes / 60).append(" 小时 ").append(minutes % 60).append(" 分。");
        statement.append("此后至 ").append(dateStr(lastDate)).append("，转入 ").append(yuan(postIn))
                .append(" 元（").append(postCount).append(" 笔），按覆盖 ").append(postDays)
                .append(" 天折算月均 ").append(yuan(postMonthly)).append(" 元，")
                .append(postMonthly.compareTo(preMonthly) < 0 ? "低于" : "高于")
                .append("事件前 12 个月月均 ").append(yuan(preMonthly)).append(" 元。");

        AnnualAlignmentAnalyzer.YearRow lastRow = null;
        AnnualAlignmentAnalyzer.YearRow prevRow = null;
        for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
            if (row.year == lastDataYear) lastRow = row;
            if (row.year == lastDataYear - 1) prevRow = row;
        }
        if (lastRow != null) {
            statement.append(lastDataYear).append(" 年（截至 ").append(dateStr(lastDate)).append("）转入 ")
                    .append(yuan(netInByYear.getOrDefault(lastDataYear, BigDecimal.ZERO)))
                    .append(" 元（").append(netInCountByYear.getOrDefault(lastDataYear, 0)).append(" 笔）");
            if (prevRow != null) {
                statement.append("，").append(lastDataYear - 1).append(" 年全年 ")
                        .append(yuan(netInByYear.getOrDefault(lastDataYear - 1, BigDecimal.ZERO)))
                        .append(" 元（").append(netInCountByYear.getOrDefault(lastDataYear - 1, 0)).append(" 笔）");
            }
            statement.append("。");
        }

        List<String> metrics = new ArrayList<>();
        metrics.add("事件日 " + dateStr(eventDate));
        metrics.add("一进一出间隔 " + minutes / 60 + " 小时 " + minutes % 60 + " 分");
        metrics.add("事件后月均 " + yuan(postMonthly) + " 元");
        metrics.add("事件前 12 个月月均 " + yuan(preMonthly) + " 元");
        assessment.addNarrative(new Narrative("收尾：最近一次大额腾挪", statement.toString(), metrics,
                "大额事件口径：同日单笔转入与转出均 ≥ " + wan(TAIL_EVENT_MIN_AMOUNT)
                        + "，且双方均非本人账户间划转（对手方为本人姓名的流水按本人对倒排除）；"
                        + "事件金额为原始单笔（可能为理财赎回或保险支出）。"
                        + "事件后/事件前月均已剔除本人账户间划转与理财申赎，按实际覆盖天数折算，不是预测。"));

        return eventDate;
    }

    /**
     * 阶段内持续型大额对手方：累计转入 ≥ 100 万、≥2 笔且跨自然年，按流入降序取前 2。
     * 必须与「区间内转入」同一剔除口径：本人账户间划转、理财申赎均不计入，
     * 否则对手方累计转入会大于整期转入（理财赎回尤其明显）；对手方为本人时也不作为对手方陈述。
     */
    private List<CpStat> topCounterparties(String subject, List<TransactionRecord> records,
                                           InternalTransferAnalyzer.Result transfer) {
        String subjectName = DataFilterUtil.normalizeName(subject);
        Map<String, CpStat> stats = new LinkedHashMap<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (isDeductedInflow(r, transfer) || isDeductedOutflow(r, transfer)) continue;
            String name = r.counterparty != null ? r.counterparty.trim() : "";
            if (name.isEmpty()) continue;
            if (subjectName.equals(DataFilterUtil.normalizeName(name))) continue;
            CpStat stat = stats.get(name);
            if (stat == null) {
                stat = new CpStat(name);
                stats.put(name, stat);
            }
            BigDecimal amount = amountOf(r);
            if (TransactionClassifier.isInflow(r)) {
                stat.inflow = stat.inflow.add(amount);
                stat.inCount++;
                if (stat.first == null || r.time.isBefore(stat.first)) stat.first = r.time;
                if (stat.last == null || r.time.isAfter(stat.last)) stat.last = r.time;
            } else if (TransactionClassifier.isOutflow(r)) {
                stat.outflow = stat.outflow.add(amount);
                stat.outCount++;
            }
        }

        List<CpStat> result = new ArrayList<>();
        for (CpStat stat : stats.values()) {
            if (stat.inCount < 2 || stat.inflow.compareTo(PERSISTENT_COUNTERPARTY_MIN_INFLOW) < 0) continue;
            if (stat.first == null || stat.last == null) continue;
            if (stat.first.toLocalDate().getYear() == stat.last.toLocalDate().getYear()) continue;
            result.add(stat);
        }
        result.sort((a, b) -> b.inflow.compareTo(a.inflow));
        return result.size() > 2 ? result.subList(0, 2) : result;
    }

    /** 流入侧剔除口径：本人账户对划 + 理财申赎（保险单列，不剔除） */
    private static boolean isDeductedInflow(TransactionRecord r, InternalTransferAnalyzer.Result transfer) {
        return transfer.internalInflowSet().contains(r) || transfer.wealthInflowSet().contains(r);
    }

    /** 流出侧剔除口径：本人账户对划 + 理财申赎（保险单列，不剔除） */
    private static boolean isDeductedOutflow(TransactionRecord r, InternalTransferAnalyzer.Result transfer) {
        return transfer.internalOutflowSet().contains(r) || transfer.wealthOutflowSet().contains(r);
    }

    /** 支撑事实的明细标记：让读者不必自行猜测该行是否已被剔除口径 */
    private static String factTag(TransactionRecord r, InternalTransferAnalyzer.Result transfer) {
        if (transfer.internalInflowSet().contains(r) || transfer.internalOutflowSet().contains(r)) return "本人对划";
        if (transfer.wealthInflowSet().contains(r) || transfer.wealthOutflowSet().contains(r)) return "理财申赎";
        if (transfer.insuranceInflowSet().contains(r) || transfer.insuranceOutflowSet().contains(r)) return "保险";
        return "—";
    }

    private static String counterpartyOf(TransactionRecord r) {
        return r.counterparty != null && !r.counterparty.trim().isEmpty() ? r.counterparty.trim() : "对手方";
    }

    /** 企业/机构/个人/代发户：代付、代发、过渡户为银行代发通道；企业沿用现有机构关键词；其余为个人 */
    private static String counterpartyType(String name) {
        if (name.contains("代付") || name.contains("代发") || name.contains("过渡户")) return "代发户";
        if (InternalTransferAnalyzer.isOrganizationName(name)) return "企业";
        if (name.contains("户") || name.contains("产品") || name.contains("信托")
                || name.contains("资管") || name.contains("理财") || name.contains("基金")
                || name.contains("证券") || name.contains("保险") || name.contains("银行")) {
            return "机构";
        }
        return "个人";
    }

    private static String dateStr(LocalDate date) {
        return date != null ? date.toString() : "—";
    }

    private static class Phase {
        private final String name;
        private final String reason;
        private final LocalDate start;
        private final LocalDate end;
        private final List<TransactionRecord> records = new ArrayList<>();
        private final List<AnnualAlignmentAnalyzer.YearRow> years = new ArrayList<>();

        Phase(String name, String reason, LocalDate start, LocalDate end) {
            this.name = name;
            this.reason = reason;
            this.start = start;
            this.end = end;
        }
    }

    private static class CpStat {
        private String key;
        private final String name;
        private BigDecimal inflow = BigDecimal.ZERO;
        private BigDecimal outflow = BigDecimal.ZERO;
        private int inCount;
        private int outCount;
        private LocalDateTime first;
        private LocalDateTime last;
        private final List<TransactionRecord> rows = new ArrayList<>();

        CpStat(String name) {
            this.name = name;
        }
    }

    private static class Drop {
        private LocalDate eventDate;
        private BigDecimal postMonthly;
        private BigDecimal preMonthly;
    }

    /** 现金交易：与基础分析同一套配置关键词，信用卡/通知存款不计入 */
    private static boolean isCashTransaction(TransactionRecord r) {
        String type = r.tradeType != null ? r.tradeType.trim() : "";
        String summary = r.summaryClean != null ? r.summaryClean
                : (r.summary != null ? r.summary.trim() : "");
        String text = type + " " + summary;
        if (text.contains("信用卡") || text.contains("通知存款")) return false;
        if (type.contains("现金")) return true;
        if (KeywordMatcher.matches(summary, CASH_DEPOSIT_KEYWORDS, CASH_KEYWORD_MATCH_MODE)
                || KeywordMatcher.matches(summary, CASH_WITHDRAW_KEYWORDS, CASH_KEYWORD_MATCH_MODE)) {
            return true;
        }
        String flag = r.cashFlag != null ? r.cashFlag.trim() : "";
        return "是".equals(flag) || flag.contains("现金交易");
    }

    private static BigDecimal amountOf(TransactionRecord r) {
        if (r.amountAbs != null) return r.amountAbs;
        return r.amount != null ? r.amount.abs() : BigDecimal.ZERO;
    }

    private static String percent(BigDecimal part, BigDecimal total) {
        if (total == null || total.signum() <= 0) return "—";
        return part.multiply(new BigDecimal("100")).divide(total, 2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static String sanitizeText(String text) {
        if (text == null) return "";
        String[] banned = {"涉嫌", "疑似", "行贿", "受贿", "洗钱", "违法", "犯罪", "移送"};
        String[] parts = text.split("[，,；;。]");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            String piece = part.trim();
            if (piece.isEmpty()) continue;
            boolean hit = false;
            for (String word : banned) if (piece.contains(word)) { hit = true; break; }
            if (hit) continue;
            if (sb.length() > 0) sb.append("，");
            sb.append(piece);
        }
        return sb.toString();
    }

    private List<String> assetMetrics(AnalysisResultStore store, int propertyUnits) {
        List<String> metrics = new ArrayList<>();
        metrics.add("本人不动产 " + propertyUnits + " 套");
        int vehicles = store.getVehicleRecords() != null ? store.getVehicleRecords().size() : 0;
        if (vehicles > 0) metrics.add("车辆登记 " + vehicles + " 条");
        return metrics;
    }


    /** 名下不动产登记交易价合计（元） */
    private BigDecimal propertyPrice(AnalysisResultStore store, String subject) {
        String ownerKey = subject.replaceAll("\\s+", "").trim();
        Map<String, PropertyRecord> unique = new LinkedHashMap<>();
        for (PropertyRecord p : store.getPropertyRecords()) {
            if (!ownerKey.equals(p.ownerKey())) continue;
            PropertyRecord existing = unique.get(p.dedupKey());
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                unique.put(p.dedupKey(), p);
            }
        }
        BigDecimal price = BigDecimal.ZERO;
        for (PropertyRecord p : unique.values()) {
            if (p.getTransactionAmount() != null) {
                price = price.add(p.getTransactionAmount());
            }
        }
        return price;
    }

    private String buildAssetConclusion(AnalysisResultStore store, String subject, int propertyUnits) {
        DataSourceStatus property = store.getDataSourceStatus("property");
        if (property != null && property.getState() == DataSourceStatus.State.PARSE_FAILED) {
            return "资产登记：不动产数据解析失败，套数无法判断。";
        }
        if (property == null || !property.isJudgable()) {
            return "资产登记：不动产数据未采集，套数无法判断。";
        }
        if (propertyUnits <= 0) {
            return "资产登记：已采集不动产登记数据，本人名下无登记记录。";
        }
        String ownerKey = subject.replaceAll("\\s+", "").trim();
        int rawRecords = 0;
        Map<String, PropertyRecord> unique = new LinkedHashMap<>();
        for (PropertyRecord p : store.getPropertyRecords()) {
            if (!ownerKey.equals(p.ownerKey())) continue;
            rawRecords++;
            PropertyRecord existing = unique.get(p.dedupKey());
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                unique.put(p.dedupKey(), p);
            }
        }
        BigDecimal price = BigDecimal.ZERO;
        for (PropertyRecord p : unique.values()) {
            if (p.getTransactionAmount() != null) price = price.add(p.getTransactionAmount());
        }
        return "资产登记：本人名下不动产 " + propertyUnits + " 套（按不动产单元号去重；原始登记记录 "
                + rawRecords + " 条），登记交易价合计 " + yuan(price) + " 元。";
    }

    /** 金额一律用元、保留两位小数，不做万元四舍五入 */
    private static String yuan(BigDecimal value) {
        if (value == null) return "0.00";
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 汇总各数据源采集状态，并补上银行流水状态。
     * 缺失状态一律视为未采集，避免评分把“没采到”表述成“未发现”。
     */
    private Map<String, DataSourceStatus> buildDataSourceStatuses(AnalysisResultStore store) {
        Map<String, DataSourceStatus> statuses = new LinkedHashMap<>();
        if (store.getDataSourceStatusMap() != null) {
            statuses.putAll(store.getDataSourceStatusMap());
        }
        int flowCount = store.getTotalTransactionCount();
        statuses.put("bank_flow", flowCount > 0
                ? DataSourceStatus.collected("bank_flow", "银行流水", 0, flowCount)
                : DataSourceStatus.notCollected("bank_flow", "银行流水", "未加载流水或全部被过滤"));

        return statuses;
    }
    
    /**
     * 执行风险评估（只依赖统计对象；因子增减不再改变方法签名）
     */
    public RiskAssessment evaluate(ResultDrivenEvaluator.AnalysisStatistics statistics) {
        if (statistics == null) {
            statistics = new ResultDrivenEvaluator.AnalysisStatistics();
        }

        RiskEvaluationResult engineResult = engine.evaluate(statistics);

        RiskAssessment assessment = new RiskAssessment();
        assessment.setScore(engineResult.getTotalScore());
        assessment.setLevel(engineResult.getRiskLevel());
        assessment.setBurstPeriods(statistics.getBurstPeriods());

        for (RiskFactorResult factorResult : engineResult.getFactorResults()) {
            int factorScore = factorResult.getScore();
            boolean hit = factorScore > 0;
            // 仅透传：未命中因子也保留（severity 记 0），供界面解释"为什么没计入"；总分仍由引擎计算
            int severity = factorScore >= 15 ? 4 :
                          factorScore >= 8 ? 3 :
                          factorScore >= 4 ? 2 :
                          hit ? 1 : 0;
            assessment.addRiskPoint(new RiskPoint(
                    factorResult.getFactorName(),
                    factorResult.getDescription(),
                    severity,
                    generateSuggestion(factorResult.getFactorName(), factorResult.getDescription()),
                    factorScore,
                    hit,
                    factorResult.getMaxScore()
            ));
        }

        assessment.setSummary(generateSummary(assessment));

        return assessment;
    }
    
    private String generateSuggestion(String name, String description) {
        switch (name) {
            case "收入申报倍数":
                return "核实工资、理财、互转之外的其他转入与申报收入的差额来源，判断是否存在未申报收入";
            case "对手方集中度":
                return "核查主要对手方的身份与业务背景，判断资金来源是否单一、是否存在通道特征";
            case "资金形态异常":
                return "重点核查资金爆发期内的快进快出、回流与整万金额，判断是否存在过账或对倒";
            case "现金脱管":
                return "重点调查大额存现、取现的资金来源和用途，核实是否存在资金体外循环";
            case "拆分密度":
                return "重点调查拆分交易的时间和金额规律，可能存在规避监管行为";
            case "资金归集":
                return "重点核查多笔来账汇入账户的实际控制人与转出去向，核实资金真实用途";
            case "非常规时间交易":
                return "调查非常规时间交易的原因，可能存在异常行为";
            case "家庭资产":
                return "核查房产和车辆资产来源，分析是否与收入匹配";
            default:
                return "建议关注相关交易情况";
        }
    }
    
    /**
     * 生成风险摘要
     */
    private String generateSummary(RiskAssessment assessment) {
        StringBuilder sb = new StringBuilder();
        sb.append("风险等级：").append(assessment.getLevel().name()).append("\n");
        sb.append("风险分数：").append(assessment.getScore()).append("分\n");
        sb.append("风险描述：").append(assessment.getLevel().getDescription()).append("\n");

        // 摘要只列命中因子（与引入未命中因子前的输出保持一致）
        List<RiskPoint> hitPoints = new ArrayList<>();
        for (RiskPoint point : assessment.getRiskPoints()) {
            if (point.isHit()) {
                hitPoints.add(point);
            }
        }

        if (!hitPoints.isEmpty()) {
            sb.append("\n主要风险点：\n");
            for (int i = 0; i < hitPoints.size(); i++) {
                sb.append((i + 1)).append(". ").append(hitPoints.get(i).getDescription()).append("\n");
            }

            sb.append("\n建议措施：\n");
            for (int i = 0; i < hitPoints.size(); i++) {
                sb.append((i + 1)).append(". ").append(hitPoints.get(i).getSuggestion()).append("\n");
            }
        }

        return sb.toString();
    }
}
