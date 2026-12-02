package com.bankflow.ui.visualization;

import com.bankflow.analysis.ShellIndexCalculator;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 企业综合概览四张经营指标卡一次全量扫描的纯计算结果。
 * 企业版综合概览与四张卡「查看明细」弹窗共用本类，保证数字与穿透行同源。
 */
final class CompanyOperationMetrics {

    /** 刚性支出类别：企业正常经营几乎必然出现的支出（名称 + 摘要关键词） */
    static final String[][] RIGID_CATEGORIES = {
            {"工资", "工资", "薪资", "代发"},
            {"社保", "社保", "社会保险"},
            {"公积金", "公积金"},
            {"房租", "房租", "租金"},
            {"水电", "水费", "电费", "水电"},
            {"税费", "税", "缴税", "税务"},
    };

    int count;
    BigDecimal inSum = BigDecimal.ZERO;
    BigDecimal outSum = BigDecimal.ZERO;
    final int[] rigidHits = new int[RIGID_CATEGORIES.length];
    final BigDecimal[] rigidAmount = new BigDecimal[RIGID_CATEGORIES.length];
    /** 每类刚性支出命中的原始明细行号，供明细弹窗穿透汇总流水 */
    final List<Set<Integer>> rigidSourceRows = new ArrayList<>();
    int rigidHitCount;
    ShellIndexCalculator.Result shellResult;

    final List<CounterpartyAgg> topCounterparties = new ArrayList<>();
    int counterpartyCount;
    BigDecimal totalCounterparty = BigDecimal.ZERO;
    BigDecimal top3Ratio;
    BigDecimal top5Ratio;
    BigDecimal top1Ratio;
    String top1Name;
    boolean concentrationHigh;

    BigDecimal retentionPct;
    boolean retentionLow;

    final TreeSet<LocalDate> equalDays = new TreeSet<>();
    BigDecimal equalAmount = BigDecimal.ZERO;
    /** 每个等额进出日期对应的原始明细行号与等额金额，供明细弹窗穿透 */
    final Map<LocalDate, Set<Integer>> equalDayRows = new LinkedHashMap<>();
    final Map<LocalDate, BigDecimal> equalDayAmount = new LinkedHashMap<>();

    private CompanyOperationMetrics() {
        for (int i = 0; i < rigidAmount.length; i++) {
            rigidAmount[i] = BigDecimal.ZERO;
            rigidSourceRows.add(new HashSet<>());
        }
    }

    BigDecimal net() {
        return inSum.subtract(outSum);
    }

    static CompanyOperationMetrics compute(List<TransactionRecord> transactions,
                                           CompanyRegistration registration) {
        CompanyOperationMetrics stats = new CompanyOperationMetrics();
        List<TransactionRecord> source = transactions != null ? transactions : new ArrayList<>();
        stats.count = source.size();
        Map<String, BigDecimal[]> cpInOut = new HashMap<>(); // [0]=进 [1]=出
        Map<String, Set<Integer>> cpRows = new HashMap<>();
        Map<LocalDate, BigDecimal[]> dayInOut = new HashMap<>();
        Map<LocalDate, Set<Integer>> dayRows = new HashMap<>();

        for (TransactionRecord t : source) {
            BigDecimal amt = t.getAbsoluteAmount();
            if (amt == null) amt = BigDecimal.ZERO;
            boolean isIn = "进".equals(t.getDebitCredit());
            if (isIn) stats.inSum = stats.inSum.add(amt);
            else stats.outSum = stats.outSum.add(amt);
            int row = t.sourceRowIndex;

            String cp = t.getCounterparty();
            if (cp != null && !cp.trim().isEmpty()) {
                String cpKey = cp.trim();
                BigDecimal[] pair = cpInOut.computeIfAbsent(cpKey,
                        k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                pair[isIn ? 0 : 1] = pair[isIn ? 0 : 1].add(amt);
                if (row >= 0) cpRows.computeIfAbsent(cpKey, k -> new HashSet<>()).add(row);
            }
            if (t.getTime() != null) {
                LocalDate day = t.getTime().toLocalDate();
                BigDecimal[] pair = dayInOut.computeIfAbsent(day,
                        k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                pair[isIn ? 0 : 1] = pair[isIn ? 0 : 1].add(amt);
                if (row >= 0) dayRows.computeIfAbsent(day, k -> new HashSet<>()).add(row);
            }
            // 只看摘要：对手方名称命中（如「财税咨询公司」）会造成税费误判
            String text = (t.getSummary() != null ? t.getSummary() : "").toLowerCase();
            for (int i = 0; i < RIGID_CATEGORIES.length; i++) {
                for (int k = 1; k < RIGID_CATEGORIES[i].length; k++) {
                    if (text.contains(RIGID_CATEGORIES[i][k])) {
                        stats.rigidHits[i]++;
                        stats.rigidAmount[i] = stats.rigidAmount[i].add(amt);
                        if (row >= 0) stats.rigidSourceRows.get(i).add(row);
                        break;
                    }
                }
            }
        }
        for (int h : stats.rigidHits) if (h > 0) stats.rigidHitCount++;
        stats.shellResult = ShellIndexCalculator.calculate(source, registration, stats.rigidHitCount);

        stats.counterpartyCount = cpInOut.size();
        for (BigDecimal[] p : cpInOut.values()) {
            stats.totalCounterparty = stats.totalCounterparty.add(p[0]).add(p[1]);
        }
        if (stats.totalCounterparty.signum() > 0 && !cpInOut.isEmpty()) {
            List<Map.Entry<String, BigDecimal[]>> sorted = new ArrayList<>(cpInOut.entrySet());
            sorted.sort((a, b) -> {
                BigDecimal ta = a.getValue()[0].add(a.getValue()[1]);
                BigDecimal tb = b.getValue()[0].add(b.getValue()[1]);
                return tb.compareTo(ta);
            });
            BigDecimal top3 = BigDecimal.ZERO;
            for (int i = 0; i < Math.min(3, sorted.size()); i++) {
                BigDecimal[] p = sorted.get(i).getValue();
                top3 = top3.add(p[0]).add(p[1]);
            }
            stats.top3Ratio = percent(top3, stats.totalCounterparty);
            Map.Entry<String, BigDecimal[]> first = sorted.get(0);
            stats.top1Name = first.getKey();
            stats.top1Ratio = percent(first.getValue()[0].add(first.getValue()[1]), stats.totalCounterparty);
            stats.concentrationHigh = stats.top3Ratio.compareTo(new BigDecimal("80")) >= 0
                    || stats.top1Ratio.compareTo(new BigDecimal("40")) >= 0;
            BigDecimal top5 = BigDecimal.ZERO;
            for (Map.Entry<String, BigDecimal[]> e : sorted) {
                if (stats.topCounterparties.size() >= 5) break;
                BigDecimal sum = e.getValue()[0].add(e.getValue()[1]);
                stats.topCounterparties.add(new CounterpartyAgg(e.getKey(), e.getValue()[0],
                        e.getValue()[1], percent(sum, stats.totalCounterparty),
                        cpRows.getOrDefault(e.getKey(), Collections.emptySet())));
                top5 = top5.add(sum);
            }
            stats.top5Ratio = percent(top5, stats.totalCounterparty);
        }

        if (stats.inSum.signum() > 0) {
            stats.retentionPct = stats.inSum.subtract(stats.outSum)
                    .multiply(new BigDecimal("100"))
                    .divide(stats.inSum, 1, RoundingMode.HALF_UP);
            stats.retentionLow = stats.retentionPct.compareTo(new BigDecimal("5")) <= 0;
        }

        BigDecimal tolerance = new BigDecimal("0.01");
        for (Map.Entry<LocalDate, BigDecimal[]> e : dayInOut.entrySet()) {
            BigDecimal[] pair = e.getValue();
            if (pair[0].signum() <= 0 || pair[1].signum() <= 0) continue;
            BigDecimal base = pair[0].max(pair[1]);
            if (pair[0].subtract(pair[1]).abs().compareTo(base.multiply(tolerance)) <= 0) {
                stats.equalDays.add(e.getKey());
                BigDecimal same = pair[0].min(pair[1]);
                stats.equalAmount = stats.equalAmount.add(same);
                stats.equalDayRows.put(e.getKey(),
                        dayRows.getOrDefault(e.getKey(), Collections.emptySet()));
                stats.equalDayAmount.put(e.getKey(), same);
            }
        }
        return stats;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal total) {
        if (total == null || total.signum() == 0) return BigDecimal.ZERO;
        return part.multiply(new BigDecimal("100")).divide(total, 1, RoundingMode.HALF_UP);
    }

    static final class CounterpartyAgg {
        final String name;
        final BigDecimal inflow;
        final BigDecimal outflow;
        final BigDecimal ratio;
        /** 该对手方命中的原始明细行号，供明细弹窗穿透 */
        final Set<Integer> sourceRows;

        CounterpartyAgg(String name, BigDecimal inflow, BigDecimal outflow, BigDecimal ratio,
                        Set<Integer> sourceRows) {
            this.name = name;
            this.inflow = inflow;
            this.outflow = outflow;
            this.ratio = ratio;
            this.sourceRows = sourceRows;
        }
    }
}
