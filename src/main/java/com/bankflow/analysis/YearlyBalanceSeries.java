package com.bankflow.analysis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 年度结余的唯一聚合入口。
 *
 * <p>收支缺口页签和 A1 都从这里取逐年结余，避免界面一套、关注点一套：
 * 收入类净额、消费类净支出、理财类净投入均直接读交易分类落库的大类净额，
 * 年度结余 = 收入 − 消费 − 理财；正数=结余，负数=缺口。</p>
 *
 * <p>贷款类、资金往来、待核实只作为参考值输出，不进入结余。</p>
 */
public final class YearlyBalanceSeries {

    private YearlyBalanceSeries() {
    }

    /** 一条年度/月度结余记录，数值全部来自同一份分类结果 */
    public static final class Row {
        public final String label;
        public final TransactionCategoryAnalyzer.PeriodStat stat;
        public final BigDecimal incomeNet;
        /** 消费类净支出，正数=净转出 */
        public final BigDecimal consumeNet;
        /** 理财类净投入，正数=净申购，负数=净赎回 */
        public final BigDecimal wealthNet;
        /** 贷款类净支出（参考），正数=净还本付息 */
        public final BigDecimal loanNet;
        /** 资金往来净额（参考），正数=净流入 */
        public final BigDecimal transferNet;
        /** 待核实净额（参考），正数=净流入 */
        public final BigDecimal pendingNet;
        public final BigDecimal taxIncome;
        /** 年度结余 = 收入 − 消费 − 理财；正数=结余，负数=缺口 */
        public final BigDecimal balance;

        private Row(String label, TransactionCategoryAnalyzer.PeriodStat stat, BigDecimal taxIncome) {
            this.label = label;
            this.stat = stat;
            this.incomeNet = net(stat, TransactionCategoryAnalyzer.MAJOR_INCOME);
            this.consumeNet = net(stat, TransactionCategoryAnalyzer.MAJOR_CONSUME).negate();
            this.wealthNet = net(stat, TransactionCategoryAnalyzer.MAJOR_WEALTH).negate();
            this.loanNet = net(stat, TransactionCategoryAnalyzer.MAJOR_LOAN).negate();
            this.transferNet = net(stat, TransactionCategoryAnalyzer.MAJOR_TRANSFER);
            this.pendingNet = net(stat, TransactionCategoryAnalyzer.MAJOR_PENDING);
            this.taxIncome = taxIncome == null ? BigDecimal.ZERO : taxIncome;
            this.balance = balanceOf(incomeNet, consumeNet, wealthNet);
        }

        /** 缺口绝对值：结余为负时取反，否则 0 */
        public BigDecimal gap() {
            return balance.signum() < 0 ? balance.negate() : BigDecimal.ZERO;
        }
    }

    /** 全量年度结余，按年份升序 */
    public static List<Row> from(TransactionCategoryAnalyzer.Summary summary,
                                 Map<Integer, BigDecimal> taxByYear) {
        if (summary == null || summary.yearStats == null) return Collections.emptyList();
        Map<Integer, BigDecimal> taxes = taxByYear == null ? Collections.emptyMap() : taxByYear;
        List<Row> rows = new ArrayList<>();
        for (TransactionCategoryAnalyzer.PeriodStat stat : summary.yearStats) {
            if (stat == null) continue;
            BigDecimal tax = taxes.getOrDefault(stat.year, BigDecimal.ZERO);
            rows.add(new Row(stat.label(), stat, tax));
        }
        rows.sort(Comparator.comparingInt(row -> yearOf(row.label)));
        return rows;
    }

    /** 月度结余（只用于页签月度台账，不参与 A1） */
    public static Row of(TransactionCategoryAnalyzer.PeriodStat stat, BigDecimal taxIncome) {
        return new Row(stat.label(), stat, taxIncome);
    }

    /** 年度结余公式的唯一实现 */
    public static BigDecimal balanceOf(BigDecimal incomeNet, BigDecimal consumeNet, BigDecimal wealthNet) {
        return incomeNet.subtract(consumeNet).subtract(wealthNet);
    }

    /** 从 GapRow 的申报数据构建年份 -> 申报收入，供本入口对照使用 */
    public static Map<Integer, BigDecimal> taxByYear(List<IncomeGapAnalyzer.GapRow> rows) {
        Map<Integer, BigDecimal> taxes = new LinkedHashMap<>();
        if (rows == null) return taxes;
        for (IncomeGapAnalyzer.GapRow row : rows) {
            if (row != null) taxes.put(row.year, row.taxIncome);
        }
        return taxes;
    }

    private static BigDecimal net(TransactionCategoryAnalyzer.PeriodStat stat, String major) {
        return stat.netOf(major);
    }

    private static int yearOf(String label) {
        try {
            return Integer.parseInt(label);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
