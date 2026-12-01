package com.bankflow.analysis;

import com.bankflow.model.TaxIncomeRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GapBucketMappingTest {

    @Test
    void everyRegisteredSubtypeHasAFixedBucket() {
        assertEquals(31, TransactionCategoryAnalyzer.SUB_ORDER.length);
        for (String sub : TransactionCategoryAnalyzer.SUB_ORDER) {
            assertTrue(GapBucketMapping.bucketOf(sub) != null, "未登记缺口桶: " + sub);
        }
    }

    @Test
    void aggregateUsesMajorNetsAndKeepsDetailBuckets() {
        TransactionCategoryAnalyzer.PeriodStat stat = new TransactionCategoryAnalyzer.PeriodStat(2021, 0);
        put(stat, TransactionCategoryAnalyzer.SUB_SALARY, "100000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_INTEREST_INCOME, "5000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_RENT_INCOME, "2000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_OPERATING_INCOME, "4000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_DAILY, "0", "50000");
        put(stat, TransactionCategoryAnalyzer.SUB_HOUSING, "0", "200000");
        put(stat, TransactionCategoryAnalyzer.SUB_VEHICLE, "0", "100000");
        put(stat, TransactionCategoryAnalyzer.SUB_LOAN_INTEREST, "0", "8000");
        put(stat, TransactionCategoryAnalyzer.SUB_MORTGAGE, "10000", "30000");
        put(stat, TransactionCategoryAnalyzer.SUB_FINANCE, "5000", "20000");
        put(stat, TransactionCategoryAnalyzer.SUB_INSURANCE, "2000", "6000");
        put(stat, TransactionCategoryAnalyzer.SUB_UNKNOWN, "7000", "0");

        GapBucketMapping.Totals totals = GapBucketMapping.aggregate(stat, new BigDecimal("90000"));

        assertEquals(new BigDecimal("111000"), totals.incomeNet);
        assertEquals(new BigDecimal("350000"), totals.consumeNet); // 日常 5 万 + 房产 20 万 + 机动车 10 万
        assertEquals(new BigDecimal("19000"), totals.wealthNet);   // 理财 1.5 万 + 保险净投入 0.4 万
        assertEquals(new BigDecimal("28000"), totals.loanNet);     // 贷款利息 0.8 万 + 房贷净额 2 万，参考值
        assertEquals(new BigDecimal("7000"), totals.otherNet);     // 待核实净额，参考值
        assertEquals(new BigDecimal("369000"), totals.gapExpense);
        assertEquals(new BigDecimal("-258000"), totals.balance);
        assertEquals(new BigDecimal("50000"), totals.livingConsumption);
        assertEquals(new BigDecimal("8000"), totals.interestExpense);
        assertEquals(new BigDecimal("4000"), totals.insuranceNet); // 6000 - 2000
        assertEquals(new BigDecimal("300000"), totals.assetPurchase);
        assertEquals(new BigDecimal("20000"), totals.debtPrincipalNet); // 30000 - 10000
        assertEquals(new BigDecimal("15000"), totals.wealthPrincipalNet); // 20000 - 5000
        // 合法收入被排除；贷款放款 10000 是负债本金，当前仍留在“其他流入”口径
        assertEquals(new BigDecimal("17000"), stat.otherInflow());
    }

    @Test
    void otherInflowIgnoresNegativeIncomeFromMisSignedRows() {
        TransactionCategoryAnalyzer.PeriodStat stat = new TransactionCategoryAnalyzer.PeriodStat(2020, 0);
        put(stat, TransactionCategoryAnalyzer.SUB_LOAN, "-100000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_MISSING_PARTY, "50000", "0");
        // 贷款还款的负 income 是方向/符号问题，不能把其他转入冲成负数
        assertEquals(new BigDecimal("50000"), stat.otherInflow());
    }

    @Test
    void a2GapAndPageAggregateComeFromTheSameMapping() {
        TransactionCategoryAnalyzer.Summary summary = new TransactionCategoryAnalyzer.Summary();
        summary.person = "张三";
        TransactionCategoryAnalyzer.PeriodStat stat = new TransactionCategoryAnalyzer.PeriodStat(2021, 0);
        put(stat, TransactionCategoryAnalyzer.SUB_DAILY, "0", "300000");
        put(stat, TransactionCategoryAnalyzer.SUB_LOAN_INTEREST, "0", "8000");
        put(stat, TransactionCategoryAnalyzer.SUB_SALARY, "100000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_INTEREST_INCOME, "5000", "0");
        put(stat, TransactionCategoryAnalyzer.SUB_RENT_INCOME, "3000", "0");
        summary.yearStats.add(stat);

        IncomeGapAnalyzer.Result result = IncomeGapAnalyzer.analyze("张三",
                Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.singletonList(new TaxIncomeRecord("张三", 2021, 1,
                        new BigDecimal("90000"), "单位", "测试")),
                Collections.emptyList(), Collections.emptyList(), summary);

        GapBucketMapping.Totals page = GapBucketMapping.aggregate(stat, new BigDecimal("90000"));
        IncomeGapAnalyzer.GapRow a2 = result.years.get(0);

        assertEquals(page.balance, a2.balance());
        assertEquals(new BigDecimal("-192000"), a2.balance());
        assertEquals(new BigDecimal("192000"), a2.gap());
        assertEquals(new BigDecimal("108000"), a2.incomeNet);
        assertEquals(new BigDecimal("300000"), a2.consumeNet);
        assertEquals(new BigDecimal("8000"), a2.loanNet);
        assertEquals(new BigDecimal("192000"), result.positiveGapTotal);
        assertEquals(1, result.positiveGapYears.size());
        assertEquals("GAP_V4", result.gapFormulaVersion);
        assertTrue(result.positiveGapRatio.compareTo(BigDecimal.ZERO) > 0);
    }

    private static void put(TransactionCategoryAnalyzer.PeriodStat stat, String sub,
                            String income, String expense) {
        TransactionCategoryAnalyzer.CellStat cell = new TransactionCategoryAnalyzer.CellStat();
        cell.income = new BigDecimal(income);
        cell.expense = new BigDecimal(expense);
        cell.count = 1;
        stat.subCells.put(sub, cell);
        // 生产链路同时维护大类单元格；收入侧直接取「收入类」大类净额
        TransactionCategoryAnalyzer.CellStat majorCell = stat.majorCells.computeIfAbsent(
                TransactionCategoryAnalyzer.majorOf(sub), k -> new TransactionCategoryAnalyzer.CellStat());
        majorCell.income = majorCell.income.add(cell.income);
        majorCell.expense = majorCell.expense.add(cell.expense);
        majorCell.count += cell.count;
    }
}
