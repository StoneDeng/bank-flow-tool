package com.bankflow.model;

import com.bankflow.model.PersonnelRecord.ResumeEntry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 履历任期画像分析结果（由 {@link com.bankflow.analysis.TenureAnalyzer} 产出）。
 * <p>
 * 承载"每段履历任期内的资金画像"与"叠加层筛选结果"，不包含任何 Swing 组件；
 * UI 只负责渲染与穿透，统计口径全部集中在本模型与分析器中，便于单测。
 */
public class TenureProfile {

    /** 叠加层类型 */
    public enum OverlayMode {
        ANOMALY("异常交易"),
        LARGE("全部大额"),
        COUNTERPARTY("指定对手方"),
        TRADE_TYPE("指定交易类型");

        private final String label;

        OverlayMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** 可按流水还原的 KPI 类型（可疑对手方为计数型，单独走名单） */
    public enum KpiType {
        NET_INCOME("净转入"),
        NET_EXPENSE("净转出"),
        SALARY("工资收入"),
        CASH_IN("存现"),
        CASH_OUT("取现"),
        LARGE_NET("大额净转入");

        private final String label;

        KpiType(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** 一段任期（或区间外）的资金统计 */
    public static class Stats {
        public BigDecimal income = BigDecimal.ZERO;   // 转入合计（含自转双腿）
        public BigDecimal expense = BigDecimal.ZERO;  // 转出合计
        public BigDecimal externalIncome = BigDecimal.ZERO;   // 净转入（剔除自转进腿）
        public BigDecimal externalExpense = BigDecimal.ZERO;  // 净转出（剔除自转出腿）
        public BigDecimal salaryIncome = BigDecimal.ZERO;     // 工资收入（转入中来自薪资对手方的部分，剔除自转）
        public BigDecimal largeNetInflow = BigDecimal.ZERO;   // 大额净转入（≥阈值的进-出，剔除自转）
        public BigDecimal cashIn = BigDecimal.ZERO;   // 存现合计
        public BigDecimal cashOut = BigDecimal.ZERO;  // 取现合计
        public int counterpartyCount;                 // 对手方去重数（排除本人与空值）
        public int suspiciousCounterpartyCount;       // 可疑对手方（排除薪资/支付通道/公用事业后的去重）
        public int largeCount;                        // 大额笔数
        public int activeMonths;                      // 有流水的月份数
        public int recordCount;                       // 流水笔数

        /** 净流入 = 转入 - 转出 */
        public BigDecimal netInflow() {
            return income.subtract(expense);
        }

        /** 净外部流入 = 净转入 - 净转出 */
        public BigDecimal externalNetInflow() {
            return externalIncome.subtract(externalExpense);
        }

        public boolean isEmpty() {
            return recordCount == 0;
        }
    }

    /** 履历任期 + 该任期内的本人流水 + 统计 */
    public static class Segment {
        public final ResumeEntry entry;
        public final List<TransactionRecord> records;
        public final Stats stats;
        /** 履历时间不详（起点缺失 / 非"至今"但终点缺失 / 终点早于起点），不参与统计与月份归属 */
        public final boolean timeUnknown;
        /** 任期内首次出现的对手方（按本段笔数降序） */
        public final List<String> firstSeenCounterparties;

        public Segment(ResumeEntry entry, List<TransactionRecord> records, Stats stats) {
            this(entry, records, stats, false, new ArrayList<>());
        }

        public Segment(ResumeEntry entry, List<TransactionRecord> records, Stats stats,
                       boolean timeUnknown) {
            this(entry, records, stats, timeUnknown, new ArrayList<>());
        }

        public Segment(ResumeEntry entry, List<TransactionRecord> records, Stats stats,
                       boolean timeUnknown, List<String> firstSeenCounterparties) {
            this.entry = entry;
            this.records = records;
            this.stats = stats;
            this.timeUnknown = timeUnknown;
            this.firstSeenCounterparties = firstSeenCounterparties != null
                    ? firstSeenCounterparties : new ArrayList<>();
        }
    }

    /** 一段任期内与关注名单的往来汇总 */
    public static class WatchlistHit {
        public final int count;
        public final BigDecimal amount;
        public final List<String> matchedNames;

        public WatchlistHit(int count, BigDecimal amount, List<String> matchedNames) {
            this.count = count;
            this.amount = amount;
            this.matchedNames = matchedNames != null ? matchedNames : new ArrayList<>();
        }

        public boolean isEmpty() {
            return count == 0;
        }
    }

    /** 一段任期的风险汇总（异常笔数 / 高及极高风险笔数 / 密度 / 等级） */
    public static class SegmentRisk {
        public final int anomalyCount;
        public final int highRiskCount;
        public final double densityPercent;
        public final int score;
        public final String level;
        public final String color;

        public SegmentRisk(int anomalyCount, double densityPercent, int score,
                           String level, String color) {
            this(anomalyCount, 0, densityPercent, score, level, color);
        }

        public SegmentRisk(int anomalyCount, int highRiskCount, double densityPercent, int score,
                           String level, String color) {
            this.anomalyCount = anomalyCount;
            this.highRiskCount = highRiskCount;
            this.densityPercent = densityPercent;
            this.score = score;
            this.level = level;
            this.color = color;
        }
    }

    /** 叠加层中的一条明细（异常 / 大额 / 指定对手方 / 指定交易类型） */
    public static class OverlayItem {
        public final LocalDateTime time;
        public final BigDecimal amount;
        public final String counterparty;
        public final String debitCredit;
        public final String badge;       // 展示用标签，如"异常·高""大额""往来"
        public final String riskLevel;   // 仅异常有，其余为空
        public final List<String> originalRow;
        public final boolean cash;       // 是否现金交易（用于叠加层查看全部筛选）

        public OverlayItem(LocalDateTime time, BigDecimal amount, String counterparty,
                           String debitCredit, String badge, String riskLevel, List<String> originalRow) {
            this(time, amount, counterparty, debitCredit, badge, riskLevel, originalRow, false);
        }

        public OverlayItem(LocalDateTime time, BigDecimal amount, String counterparty,
                           String debitCredit, String badge, String riskLevel,
                           List<String> originalRow, boolean cash) {
            this.time = time;
            this.amount = amount;
            this.counterparty = counterparty;
            this.debitCredit = debitCredit;
            this.badge = badge;
            this.riskLevel = riskLevel;
            this.originalRow = originalRow;
            this.cash = cash;
        }

        public boolean hasOriginalRow() {
            return originalRow != null && !originalRow.isEmpty();
        }
    }

    /** 叠加层筛选结果：按任期分组 + 区间外 */
    public static class OverlayResult {
        public final Map<ResumeEntry, List<OverlayItem>> bySegment = new LinkedHashMap<>();
        public final List<OverlayItem> outOfRange = new ArrayList<>();
        /** 各任期因"仅看高/极高"被折叠的笔数 */
        public final Map<ResumeEntry, Integer> foldedBySegment = new LinkedHashMap<>();
        /** 区间外因"仅看高/极高"被折叠的笔数 */
        public int foldedOutOfRange;

        public int inRangeCount() {
            int total = 0;
            for (List<OverlayItem> items : bySegment.values()) {
                total += items.size();
            }
            return total;
        }

        public int outOfRangeCount() {
            return outOfRange.size();
        }

        public int foldedCount() {
            int total = foldedOutOfRange;
            for (Integer folded : foldedBySegment.values()) {
                total += folded != null ? folded : 0;
            }
            return total;
        }

        public int folded(ResumeEntry entry) {
            Integer folded = foldedBySegment.get(entry);
            return folded != null ? folded : 0;
        }

        public List<OverlayItem> segment(ResumeEntry entry) {
            List<OverlayItem> items = bySegment.get(entry);
            return items != null ? items : new ArrayList<>();
        }
    }

    private final String person;
    private final List<Segment> segments;
    private final List<TransactionRecord> ownRecords;
    private final List<TransactionRecord> outOfRangeRecords;
    private final Stats outOfRangeStats;
    private final BigDecimal largeThreshold;
    private final List<String> warnings;
    /** 全量流水维度判定的薪资对手方，供 KPI 下钻与统计口径复用 */
    private Set<String> salaryCounterparties = new LinkedHashSet<>();
    /** 分类口径的工资流水：原始行号 → 工资转入金额；null 表示沿用薪资对手方名字口径 */
    private Map<Integer, BigDecimal> classifiedSalaryRows;
    /** 属于本人但因缺少交易时间无法归入任何任期/区间外的流水笔数 */
    private int timeMissingCount;

    public TenureProfile(String person, List<Segment> segments, List<TransactionRecord> ownRecords,
                         List<TransactionRecord> outOfRangeRecords, Stats outOfRangeStats,
                         BigDecimal largeThreshold) {
        this(person, segments, ownRecords, outOfRangeRecords, outOfRangeStats, largeThreshold,
                new ArrayList<>());
    }

    public TenureProfile(String person, List<Segment> segments, List<TransactionRecord> ownRecords,
                         List<TransactionRecord> outOfRangeRecords, Stats outOfRangeStats,
                         BigDecimal largeThreshold, List<String> warnings) {
        this.person = person;
        this.segments = segments;
        this.ownRecords = ownRecords;
        this.outOfRangeRecords = outOfRangeRecords;
        this.outOfRangeStats = outOfRangeStats;
        this.largeThreshold = largeThreshold;
        this.warnings = warnings != null ? warnings : new ArrayList<>();
    }

    public String getPerson() {
        return person;
    }

    public List<Segment> getSegments() {
        return segments;
    }

    /** 当前人员本人的全部有效流水（已按姓名过滤，可能被多个任期共享引用） */
    public List<TransactionRecord> getOwnRecords() {
        return ownRecords;
    }

    public List<TransactionRecord> getOutOfRangeRecords() {
        return outOfRangeRecords;
    }

    public Stats getOutOfRangeStats() {
        return outOfRangeStats;
    }

    public BigDecimal getLargeThreshold() {
        return largeThreshold;
    }

    /** 全量流水维度判定的薪资对手方（KPI 下钻复用，保证与工资收入统计同一口径） */
    public Set<String> getSalaryCounterparties() {
        return salaryCounterparties;
    }

    public void setSalaryCounterparties(Set<String> names) {
        this.salaryCounterparties = names != null ? names : new LinkedHashSet<>();
    }

    /** 分类口径的工资流水（原始行号 → 金额）；null 表示未接入分类，沿用对手方名字口径 */
    public Map<Integer, BigDecimal> getClassifiedSalaryRows() {
        return classifiedSalaryRows;
    }

    public void setClassifiedSalaryRows(Map<Integer, BigDecimal> rows) {
        this.classifiedSalaryRows = rows;
    }

    /** 履历时间校验提示（时间不详 / 重叠 / 空档），供 UI 警告条展示 */
    public List<String> getWarnings() {
        return warnings;
    }

    /** 本人流水中缺少交易时间、未能纳入任期/区间外统计的笔数 */
    public int getTimeMissingCount() {
        return timeMissingCount;
    }

    public void setTimeMissingCount(int timeMissingCount) {
        this.timeMissingCount = Math.max(0, timeMissingCount);
    }

    public Segment segmentFor(ResumeEntry entry) {
        for (Segment s : segments) {
            if (s.entry == entry) return s;
        }
        return null;
    }
}
