package com.bankflow.risk;

import com.bankflow.analysis.AnnualAlignmentAnalyzer;
import com.bankflow.analysis.InternalTransferAnalyzer;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.model.VehicleRecord;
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
    
    /** 「收入与申报」结论的起算年，与内部划转/标定口径一致 */
    private static final int ALIGN_START_YEAR = 2019;

    /** 规模跃升判定：年流入 ≥ 前三年均值 × 该倍数 */
    private static final BigDecimal JUMP_MULTIPLE = new BigDecimal("2");
    /** 规模跃升判定：单年流入下限（元） */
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
        engine.registerEvaluator(new LargeAmountResultEvaluator());
        engine.registerEvaluator(new SplittingResultEvaluator());
        engine.registerEvaluator(new UnusualTimeResultEvaluator());
        engine.registerEvaluator(new CashAnomalyResultEvaluator());
        engine.registerEvaluator(new FrequentResultEvaluator());
        engine.registerEvaluator(new RelationshipResultEvaluator());
        engine.registerEvaluator(new FundFlowResultEvaluator());
        engine.registerEvaluator(new FamilyAssetEvaluator());
        engine.registerEvaluator(new MultiSourceEvaluator());
    }

    /**
     * 分期规则说明：阈值全部取自本类常量，界面直接展示，避免文案与判定逻辑各写一套。
     */
    public static String phaseRuleDescription() {
        return "分期依据：首笔交易年、年流入跃升点（≥ 前三年均值 " + JUMP_MULTIPLE.toPlainString()
                + " 倍且单年 ≥ " + wan(JUMP_MIN_INFLOW) + "）、首个申报年度；末段取最近一次同日 "
                + wan(TAIL_EVENT_MIN_AMOUNT) + "级一进一出。";
    }

    private static String wan(BigDecimal amount) {
        return amount.divide(new BigDecimal("10000"), 0, RoundingMode.HALF_UP).toPlainString() + " 万元";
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

        public RiskPoint(String type, String description, int severity, String suggestion) {
            this(type, description, severity, suggestion, 0, false);
        }

        public RiskPoint(String type, String description, int severity, String suggestion,
                         int score, boolean hit) {
            this.type = type;
            this.description = description;
            this.severity = severity;
            this.suggestion = suggestion;
            this.score = score;
            this.hit = hit;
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
        /** 顶部主问题：2019 年起本人账户流入（剔除口径） */
        private BigDecimal periodInflow = BigDecimal.ZERO;
        /** 顶部主问题：同期个税申报收入 */
        private BigDecimal periodTax = BigDecimal.ZERO;
        /** 顶部主问题：是否采集到个税申报 */
        private boolean hasTaxData;
        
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
     * 执行风险评估（从分析结果存储中直接取数）
     */
    public RiskAssessment evaluate(AnalysisResultStore store) {
        if (store == null) {
            RiskAssessment assessment = new RiskAssessment();
            assessment.setScore(0);
            assessment.setLevel(RiskLevel.LOW);
            assessment.setSummary("暂无分析数据");
            return assessment;
        }
        
        // 计算高可疑度关联人数和亲密交易关联人数
        int highSuspicionCount = 0;
        int intimateRelationCount = 0;
        if (store.getRelationships() != null) {
            for (com.bankflow.analysis.RelationshipAnalyzer.Relationship rel : store.getRelationships()) {
                String suspicion = rel.getSuspicionLevel();
                if ("高".equals(suspicion) || "极高".equals(suspicion)) {
                    highSuspicionCount++;
                }
                if (rel.getIntimateTransactionCount() > 0) {
                    intimateRelationCount++;
                }
            }
        }

        // 房产套数：按「权利人 + 单元」去重后的本人套数，而不是全案记录条数
        String propertyOwner = store.getTargetPerson();
        int propertyUnits = (propertyOwner != null && !propertyOwner.trim().isEmpty())
                ? store.getPropertyUnitCount(propertyOwner)
                : store.getUniquePropertyUnitCount();

        RiskAssessment assessment = evaluate(
                store.getLargeAmountCount(),
                store.getLargeAmountTotal() != null ? store.getLargeAmountTotal() : BigDecimal.ZERO,
                store.getSplittingCount(),
                store.getUnusualTimeCount(),
                store.getCashAnomalyCount(),
                store.getCashAnomalyTotal() != null ? store.getCashAnomalyTotal() : BigDecimal.ZERO,
                store.getFrequentCount(),
                store.getRelationships() != null ? store.getRelationships().size() : 0,
                highSuspicionCount,
                intimateRelationCount,
                store.getTotalTransactionCount(),
                store.getTotalTransactionAmount() != null ? store.getTotalTransactionAmount() : BigDecimal.ZERO,
                store.getOriginalTotalTransactionCount(),
                store.getOriginalTotalTransactionAmount() != null ? store.getOriginalTotalTransactionAmount() : BigDecimal.ZERO,
                store.getHighRiskPathCount(),
                store.getCriticalRiskPathCount(),
                store.getTotalPathCount(),
                propertyUnits,
                store.getVehicleRecords() != null ? store.getVehicleRecords().size() : 0,
                store.getCollisionResult() != null && store.getCollisionResult().getChains() != null
                        ? store.getCollisionResult().getChains().size() : 0,
                store.getMultiSourceRelationships() != null ? store.getMultiSourceRelationships().size() : 0,
                buildDataSourceStatuses(store)
        );
        buildNarrative(store, propertyUnits, assessment);
        return assessment;
    }

    /**
     * 生成「看依据」里的四层内容：
     * 首屏一句话判断 + 资金叙事（按时间分期的阶段陈述、收尾大额腾挪、资金落点）
     * + 支撑事实（可回溯原始行号，本人对划/理财申赎只在标记列与口径行出现，不单独成段）。
     * 数字全部来自 AnalysisResultStore 已有结果与现有分析接口，只陈述事实与口径，不做定性、不参与评分。
     */
    private void buildNarrative(AnalysisResultStore store, int propertyUnits, RiskAssessment assessment) {
        String subject = store.getTargetPerson();
        if (subject == null || subject.trim().isEmpty()) return;

        List<TransactionRecord> records = store.getSubjectTransactions();
        if (records == null || records.isEmpty()) {
            records = DataFilterUtil.filterRecordsByName(store.getDeduplicatedTransactions(), subject);
        }
        if (records == null || records.isEmpty()) return;

        InternalTransferAnalyzer.Result transfer = InternalTransferAnalyzer.analyze(subject, records);
        AnnualAlignmentAnalyzer.Result alignment =
                AnnualAlignmentAnalyzer.analyze(subject, records, store.getTaxIncomeRecords());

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

        // 2019 年起累计（从按年结果自行汇总，避免无申报数据时取不到累计行）
        BigDecimal periodInflow = BigDecimal.ZERO;
        BigDecimal periodTax = BigDecimal.ZERO;
        int periodInflowCount = 0;
        int periodTaxCount = 0;
        int firstYear = Integer.MAX_VALUE;
        int lastYear = Integer.MIN_VALUE;
        List<AnnualAlignmentAnalyzer.YearRow> periodYears = new ArrayList<>();
        for (AnnualAlignmentAnalyzer.YearRow row : alignment.years) {
            if (row.year < ALIGN_START_YEAR) continue;
            periodYears.add(row);
            periodInflow = periodInflow.add(row.inflow);
            periodTax = periodTax.add(row.taxIncome);
            periodInflowCount += row.inflowCount;
            periodTaxCount += row.taxRecordCount;
            firstYear = Math.min(firstYear, row.year);
            lastYear = Math.max(lastYear, row.year);
        }
        if (periodYears.isEmpty()) {
            assessment.setHeadline(ALIGN_START_YEAR + " 年起未发现本人账户流入记录。");
            return;
        }

        BigDecimal pairIn = transfer.pairInflowTotal(ALIGN_START_YEAR);
        BigDecimal wealthIn = transfer.wealthInflowTotal(ALIGN_START_YEAR);
        BigDecimal deducted = pairIn.add(wealthIn);
        BigDecimal netInflow = periodInflow.subtract(deducted);
        BigDecimal diff = netInflow.subtract(periodTax);
        assessment.setPeriodInflow(netInflow);
        assessment.setPeriodTax(periodTax);
        assessment.setHasTaxData(alignment.hasTaxData);
        BigDecimal multiple = periodTax.signum() > 0
                ? netInflow.divide(periodTax, 2, RoundingMode.HALF_UP) : null;

        // ---------- 首屏一句话判断 ----------
        // 剔除只交代口径，不再展开本人账户间划转的笔数与金额（明细见页面上方剔除说明与事实表标记列）
        String inflowPhrase = ALIGN_START_YEAR + " 年起本人账户流入 " + yuan(netInflow)
                + " 元（已剔除本人账户间划转（含同卡对倒）与理财申赎）";
        if (alignment.hasTaxData && multiple != null) {
            assessment.setHeadline(inflowPhrase + "，为同期个税申报收入 " + yuan(periodTax) + " 元的 "
                    + multiple.toPlainString() + " 倍，差额 " + yuan(diff) + " 元。");
        } else if (alignment.hasTaxData) {
            assessment.setHeadline(inflowPhrase + "，同期个税申报收入 " + yuan(periodTax)
                    + " 元，差额 " + yuan(diff) + " 元。");
        } else {
            assessment.setHeadline(inflowPhrase + "；同期未采集到个人所得税申报收入，差额与倍数暂不计算。");
        }

        // ---------- 按时间分期：规则全部由数据触发 ----------
        List<AnnualAlignmentAnalyzer.YearRow> allYears = new ArrayList<>(alignment.years);
        allYears.sort(Comparator.comparingInt(row -> row.year));
        if (allYears.isEmpty()) return;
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

        // 申报可比起点：首个有申报金额或申报条目的年度
        int taxStartYear = -1;
        for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
            if (row.taxIncome.signum() > 0 || row.taxRecordCount > 0) {
                taxStartYear = row.year;
                break;
            }
        }

        // 规模跃升点：年流入 ≥ 前三年均值 2 倍且 ≥ 500 万元（首个满足的年份）
        int jumpYear = -1;
        BigDecimal jumpRatio = null;
        List<AnnualAlignmentAnalyzer.YearRow> priorActive = new ArrayList<>();
        for (AnnualAlignmentAnalyzer.YearRow row : allYears) {
            if (row.inflow.signum() <= 0) continue;
            if (priorActive.size() >= 2) {
                int n = Math.min(3, priorActive.size());
                BigDecimal sum = BigDecimal.ZERO;
                for (int i = priorActive.size() - n; i < priorActive.size(); i++) {
                    sum = sum.add(priorActive.get(i).inflow);
                }
                BigDecimal avg = sum.divide(new BigDecimal(n), 2, RoundingMode.HALF_UP);
                if (avg.signum() > 0
                        && row.inflow.compareTo(avg.multiply(JUMP_MULTIPLE)) >= 0
                        && row.inflow.compareTo(JUMP_MIN_INFLOW) >= 0) {
                    jumpYear = row.year;
                    jumpRatio = row.inflow.divide(avg, 2, RoundingMode.HALF_UP);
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
                reason = startYear + " 年流入达到前三年均值的 " + jumpRatio.toPlainString()
                        + " 倍，且单年流入不少于 " + wan(JUMP_MIN_INFLOW);
            } else if (i == 0) {
                name = "起步期";
                reason = "首笔交易起至下一分界年前一年；期间未出现「年流入 ≥ 前三年均值 "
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
            // 阶段内按年归集：与「期间流入」同一遍循环、同一剔除口径，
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
            statement.append("期间流入 ").append(yuan(inflow)).append(" 元（").append(inflowCount)
                    .append(" 笔），流出 ").append(yuan(outflow)).append(" 元（").append(outflowCount).append(" 笔）");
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
                        statement.append("；本人对其转出 0.00 元，资金单向流入。");
                    }
                } else {
                    statement.append("；本人对其转出 ").append(yuan(stat.outflow)).append(" 元，方向为净")
                            .append(stat.inflow.compareTo(stat.outflow) >= 0 ? "流入" : "流出").append("。");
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
            assetStatement += " 该登记交易价相当于 " + ALIGN_START_YEAR + " 年起差额的 "
                    + percent(propertyPrice, diff) + "。";
        }
        assessment.addNarrative(new Narrative("资金落点：不动产与车辆", assetStatement,
                assetMetrics(store, propertyUnits),
                "不动产按权利人 + 不动产单元号去重；登记交易价取自权属登记，非评估价。"));

        // ---------- 主要问题：来源 / 去向 / 时间（固定三条，互不重叠） ----------
        buildMainIssues(subject, records, transfer, store, assessment, netInflow, lastDate);
    }

    /**
     * 主要问题：固定「来源 / 去向 / 时间」三个维度，每条只陈述事实与数字，
     * 证据只挂在该条自己的流水或资产记录上（最多 10 笔）。
     * 口径：2019 年起、已剔除本人账户间划转（含同卡对倒）与理财申赎，与收支卡片同源。
     */
    private void buildMainIssues(String subject, List<TransactionRecord> records,
                                 InternalTransferAnalyzer.Result transfer,
                                 AnalysisResultStore store, RiskAssessment assessment,
                                 BigDecimal periodInflow, LocalDate lastDate) {
        List<TransactionRecord> inflows = new ArrayList<>();
        List<TransactionRecord> outflows = new ArrayList<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            if (r.time.getYear() < ALIGN_START_YEAR) continue;
            if (amountOf(r).signum() <= 0) continue;
            if (TransactionClassifier.isInflow(r)) {
                if (!isDeductedInflow(r, transfer)) inflows.add(r);
            } else if (TransactionClassifier.isOutflow(r)) {
                if (!isDeductedOutflow(r, transfer)) outflows.add(r);
            }
        }
        addSourceIssue(inflows, outflows, transfer, periodInflow, assessment);
        addDestinationIssue(subject, store, outflows, transfer, periodInflow, assessment);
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
                    ALIGN_START_YEAR + " 年起，本人账户流入中非自然人对手方 0 个。",
                    BigDecimal.ZERO, Collections.emptyList()));
            return;
        }

        nonNatural.sort((a, b) -> b.inflow.compareTo(a.inflow));
        int shown = Math.min(3, nonNatural.size());
        StringBuilder sb = new StringBuilder();
        sb.append(ALIGN_START_YEAR).append(" 年起，非自然人对手方 ").append(nonNatural.size())
                .append(" 个，累计转入 ").append(yuan(total)).append(" 元，占区间流入 ")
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
                                     BigDecimal periodInflow, RiskAssessment assessment) {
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
                    ? p.getTransactionAmount().multiply(new BigDecimal("10000")) : BigDecimal.ZERO;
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
        Set<TransactionRecord> wealthInsurance = new LinkedHashSet<>();
        wealthInsurance.addAll(transfer.wealthOutflowSet());
        wealthInsurance.addAll(transfer.insuranceOutflowSet());
        for (TransactionRecord r : wealthInsurance) {
            if (r == null || r.time == null || r.time.getYear() < ALIGN_START_YEAR) continue;
            wealthInsuranceTotal = wealthInsuranceTotal.add(amountOf(r));
            wealthInsuranceCount++;
        }

        StringBuilder sb = new StringBuilder();
        sb.append(ALIGN_START_YEAR).append(" 年起本人账户流入 ").append(yuan(periodInflow)).append(" 元");
        if (assetTotal.signum() > 0) {
            sb.append("；名下不动产登记价合计 ").append(yuan(assetTotal)).append(" 元，占区间流入 ")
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
                    ALIGN_START_YEAR + " 年起未发现本人账户流入记录。",
                    BigDecimal.ZERO, Collections.emptyList()));
            return;
        }

        int lastYear = byYear.lastKey();
        boolean lastIncomplete = lastYear == LocalDate.now().getYear();
        StringBuilder sb = new StringBuilder(ALIGN_START_YEAR + " 年起逐年流入：");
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
                    .append(" 元，占区间流入 ").append(percent(bestSum, periodInflow));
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
        statement.append("此后至 ").append(dateStr(lastDate)).append("，流入 ").append(yuan(postIn))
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
            statement.append(lastDataYear).append(" 年（截至 ").append(dateStr(lastDate)).append("）流入 ")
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
     * 必须与「期间流入」同一剔除口径：本人账户间划转、理财申赎均不计入，
     * 否则对手方累计转入会大于整期流入（理财赎回尤其明显）；对手方为本人时也不作为对手方陈述。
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
            if (p.getTransactionAmount() != null) price = price.add(p.getTransactionAmount());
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

        // 多源数据的总体状态：把各多源解析器的状态合并成一个，供“多源关联”因子措辞使用
        DataSourceStatus multi = new DataSourceStatus("multi_source", "多源数据");
        boolean multiMerged = false;
        for (Map.Entry<String, DataSourceStatus> e : statuses.entrySet()) {
            String key = e.getKey();
            if ("bank_flow".equals(key) || "property".equals(key) || "vehicle".equals(key)) continue;
            multi.merge(e.getValue());
            multiMerged = true;
        }
        statuses.put("multi_source", multiMerged
                ? multi
                : DataSourceStatus.notCollected("multi_source", "多源数据", "未配置线索目录"));
        return statuses;
    }
    
    /**
     * 执行风险评估（委托给 RiskAssessmentEngine）
     */
    public RiskAssessment evaluate(int largeAmountCount, BigDecimal largeAmountTotal,
                                   int splittingCount, int unusualTimeCount,
                                   int cashAnomalyCount, BigDecimal cashAnomalyTotal,
                                   int frequentCount,
                                   int relationshipCount,
                                   int highSuspicionCount, int intimateRelationCount,
                                   long totalTransactionCount, BigDecimal totalAmount,
                                   long originalTotalTransactionCount, BigDecimal originalTotalAmount,
                                   int highRiskPathCount, int criticalRiskPathCount, int totalPathCount,
                                   int propertyCount, int vehicleCount,
                                   int collisionChainCount, int multiSourceEvidenceCount) {
        return evaluate(largeAmountCount, largeAmountTotal, splittingCount, unusualTimeCount,
                cashAnomalyCount, cashAnomalyTotal, frequentCount, relationshipCount,
                highSuspicionCount, intimateRelationCount, totalTransactionCount, totalAmount,
                originalTotalTransactionCount, originalTotalAmount, highRiskPathCount,
                criticalRiskPathCount, totalPathCount, propertyCount, vehicleCount,
                collisionChainCount, multiSourceEvidenceCount, null);
    }

    /**
     * 执行风险评估（带数据源采集状态）
     */
    public RiskAssessment evaluate(int largeAmountCount, BigDecimal largeAmountTotal,
                                   int splittingCount, int unusualTimeCount,
                                   int cashAnomalyCount, BigDecimal cashAnomalyTotal,
                                   int frequentCount,
                                   int relationshipCount,
                                   int highSuspicionCount, int intimateRelationCount,
                                   long totalTransactionCount, BigDecimal totalAmount,
                                   long originalTotalTransactionCount, BigDecimal originalTotalAmount,
                                   int highRiskPathCount, int criticalRiskPathCount, int totalPathCount,
                                   int propertyCount, int vehicleCount,
                                   int collisionChainCount, int multiSourceEvidenceCount,
                                   Map<String, DataSourceStatus> dataSourceStatuses) {
        
        ResultDrivenEvaluator.AnalysisStatistics statistics = new ResultDrivenEvaluator.AnalysisStatistics();
        statistics.setLargeAmountCount(largeAmountCount);
        statistics.setLargeAmountTotal(largeAmountTotal);
        statistics.setSplittingCount(splittingCount);
        statistics.setUnusualTimeCount(unusualTimeCount);
        statistics.setCashAnomalyCount(cashAnomalyCount);
        statistics.setCashAnomalyTotal(cashAnomalyTotal);
        statistics.setFrequentCount(frequentCount);
        statistics.setRelationshipCount(relationshipCount);
        statistics.setHighSuspicionCount(highSuspicionCount);
        statistics.setIntimateRelationCount(intimateRelationCount);
        statistics.setTotalTransactionCount(totalTransactionCount);
        statistics.setTotalAmount(totalAmount);
        statistics.setOriginalTotalTransactionCount(originalTotalTransactionCount);
        statistics.setOriginalTotalAmount(originalTotalAmount);
        statistics.setHighRiskPathCount(highRiskPathCount);
        statistics.setCriticalRiskPathCount(criticalRiskPathCount);
        statistics.setTotalPathCount(totalPathCount);
        statistics.setPropertyCount(propertyCount);
        statistics.setVehicleCount(vehicleCount);
        statistics.setCollisionChainCount(collisionChainCount);
        statistics.setMultiSourceEvidenceCount(multiSourceEvidenceCount);
        statistics.setDataSourceStatuses(dataSourceStatuses);
        
        RiskEvaluationResult engineResult = engine.evaluate(statistics);
        
        RiskAssessment assessment = new RiskAssessment();
        assessment.setScore(engineResult.getTotalScore());
        assessment.setLevel(engineResult.getRiskLevel());
        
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
                    hit
            ));
        }
        
        assessment.setSummary(generateSummary(assessment));
        
        return assessment;
    }
    
    private String generateSuggestion(String name, String description) {
        switch (name) {
            case "大额交易":
                return "重点关注大额交易的资金来源和去向";
            case "拆分交易":
                return "重点调查拆分交易的时间和金额规律，可能存在规避监管行为";
            case "非常规时间交易":
                return "调查非常规时间交易的原因，可能存在异常行为";
            case "现金交易异常":
                return "重点调查现金交易的资金来源和用途，可能存在规避监管风险";
            case "高频交易":
                return "调查高频交易的原因和资金流向";
            case "关系网络":
                return "绘制关联人关系网络图，分析资金流向";
            case "资金流向追踪":
                return "重点调查高风险资金路径，核实资金真实用途";
            case "家庭资产":
                return "核查房产和车辆资产来源，分析是否与收入匹配";
            case "多源关联":
                return "结合多源数据交叉验证，关注跨领域关联风险";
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
