package com.bankflow.analysis;

import com.bankflow.model.TaxIncomeRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncomeGapConcernCoverageTest {

    @Test
    void coverageUsesFirstAndLastPositiveTaxYearsAndExcludesOutsideInflows() {
        TransactionCategoryAnalyzer.Summary category = categorySummary();
        category.yearStats.add(year(2019, "2000000"));
        category.yearStats.add(year(2020, "600000"));
        category.yearStats.add(year(2021, "900000"));
        category.yearStats.add(year(2022, "3000000"));

        IncomeGapAnalyzer.Result result = IncomeGapAnalyzer.analyze("张三", Collections.emptyList(),
                Collections.emptyMap(), Collections.emptyMap(), Arrays.asList(
                        tax("张三", 2019, "0"),
                        tax("张三", 2020, "100000"),
                        tax("张三", 2021, "200000"),
                        tax("张三", 2022, "0")),
                Collections.emptyList(), Collections.emptyList(), category);

        assertEquals(Integer.valueOf(2020), result.coverageStartYear);
        assertEquals(Integer.valueOf(2021), result.coverageEndYear);
        assertEquals(new BigDecimal("300000"), result.periodTaxIncome);
        assertEquals(new BigDecimal("1500000"), result.periodOtherInflow);
        assertEquals(new BigDecimal("1200000"), result.unexplainedInflow);
        assertEquals(new BigDecimal("0.80000000"), result.unexplainedShare);
        assertTrue(result.hasTaxData);
    }

    @Test
    void zeroIncomeDeclarationIsImportedButHasNoPositiveCoveragePeriod() {
        IncomeGapAnalyzer.Result result = IncomeGapAnalyzer.analyze("张三", Collections.emptyList(),
                Collections.emptyMap(), Collections.emptyMap(),
                Collections.singletonList(tax("张三", 2024, "0")),
                Collections.emptyList(), Collections.emptyList(), categorySummary());

        assertTrue(result.hasTaxData);
        assertEquals(BigDecimal.ZERO, result.periodTaxIncome);
        assertNull(result.coverageStartYear);
        assertNull(result.coverageEndYear);
    }

    private static TaxIncomeRecord tax(String person, int year, String amount) {
        return new TaxIncomeRecord(person, year, 1, new BigDecimal(amount), "单位", "测试");
    }

    private static TransactionCategoryAnalyzer.Summary categorySummary() {
        TransactionCategoryAnalyzer.Summary summary = new TransactionCategoryAnalyzer.Summary();
        summary.person = "张三";
        return summary;
    }

    private static TransactionCategoryAnalyzer.PeriodStat year(int year, String otherInflow) {
        TransactionCategoryAnalyzer.PeriodStat stat = new TransactionCategoryAnalyzer.PeriodStat(year, 0);
        TransactionCategoryAnalyzer.CellStat cell = new TransactionCategoryAnalyzer.CellStat();
        cell.income = new BigDecimal(otherInflow);
        stat.subCells.put(TransactionCategoryAnalyzer.SUB_UNKNOWN, cell);
        return stat;
    }
}
