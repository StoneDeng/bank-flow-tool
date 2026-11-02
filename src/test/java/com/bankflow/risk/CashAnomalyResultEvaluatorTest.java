package com.bankflow.risk;

import com.bankflow.risk.ResultDrivenEvaluator.AnalysisStatistics;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CashAnomalyResultEvaluator 表驱动测试（第 0 期 0-8）：
 * 现金笔数/金额阈值（20笔 或 >200万）、各档位描述、占比加成分
 */
class CashAnomalyResultEvaluatorTest {

    private static AnalysisStatistics stats(int cashCount, String cashTotal, String totalAmount) {
        AnalysisStatistics s = new AnalysisStatistics();
        s.setCashAnomalyCount(cashCount);
        s.setCashAnomalyTotal(new BigDecimal(cashTotal));
        s.setTotalAmount(new BigDecimal(totalAmount));
        return s;
    }

    @Test
    void zero_count_reports_none() {
        RiskFactorResult r = new CashAnomalyResultEvaluator().evaluate(stats(0, "0", "1000000"));
        assertEquals(0, r.getScore());
        assertEquals("未发现现金交易异常", r.getDescription());
        assertEquals(0, r.getCount());
    }

    @Test
    void count_boundaries() {
        // 笔数档：>=20 大量(12) / >=12 较多(7) / >=7 少量(3) / >=4 极少(1)
        // 占比压在 25% 以下，隔离笔数分
        assertEquals(12, new CashAnomalyResultEvaluator().evaluate(stats(20, "100000", "1000000")).getScore());
        assertEquals(7, new CashAnomalyResultEvaluator().evaluate(stats(12, "100000", "1000000")).getScore());
        assertEquals(3, new CashAnomalyResultEvaluator().evaluate(stats(7, "100000", "1000000")).getScore());
        assertEquals(1, new CashAnomalyResultEvaluator().evaluate(stats(4, "100000", "1000000")).getScore());
        assertEquals(0, new CashAnomalyResultEvaluator().evaluate(stats(3, "100000", "1000000")).getScore());
    }

    @Test
    void large_cash_total_overrides_low_count() {
        // 笔数仅 3（不足 4 档），但现金总额 250 万 > 200 万 → 按"大量"计 12 分
        RiskFactorResult r = new CashAnomalyResultEvaluator().evaluate(stats(3, "2500000", "10000000"));
        assertEquals(12, r.getScore());
        assertTrue(r.getDescription().contains("大量异常现金交易"), r.getDescription());
    }

    @Test
    void descriptions_for_each_tier() {
        assertTrue(new CashAnomalyResultEvaluator().evaluate(stats(12, "100000", "1000000"))
                .getDescription().contains("较多异常现金交易（12笔）"));
        assertTrue(new CashAnomalyResultEvaluator().evaluate(stats(7, "100000", "1000000"))
                .getDescription().contains("少量异常现金交易（7笔）"));
    }

    @Test
    void high_ratio_adds_bonus() {
        // 7 笔(+3) + 占比 50%(>40%, +4) = 7，封顶 16
        RiskFactorResult r = new CashAnomalyResultEvaluator().evaluate(stats(7, "500000", "1000000"));
        assertEquals(7, r.getScore());
        assertTrue(r.getDescription().contains("占比过高"), r.getDescription());
    }
}
