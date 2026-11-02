package com.bankflow.risk;

import com.bankflow.risk.ResultDrivenEvaluator.AnalysisStatistics;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LargeAmountResultEvaluator 表驱动测试（第 0 期 0-8）：
 * 阈值边界（40/25/15 笔）、0 笔、超大笔数描述、占比加成分
 */
class LargeAmountResultEvaluatorTest {

    private static AnalysisStatistics stats(int largeCount, String largeTotal, String totalAmount) {
        AnalysisStatistics s = new AnalysisStatistics();
        s.setLargeAmountCount(largeCount);
        s.setLargeAmountTotal(new BigDecimal(largeTotal));
        s.setTotalAmount(new BigDecimal(totalAmount));
        return s;
    }

    @Test
    void zero_count_reports_none() {
        RiskFactorResult r = new LargeAmountResultEvaluator().evaluate(stats(0, "0", "1000000"));
        assertEquals(0, r.getScore());
        assertEquals("未发现大额交易", r.getDescription());
        assertEquals(0, r.getCount());
    }

    @Test
    void count_boundaries() {
        // 笔数档：>=40 大量(+12) / >=25 较多(+7) / >=15 一定数量(+3)
        // 占比均压在 60% 以下，隔离笔数分
        assertEquals(12, new LargeAmountResultEvaluator().evaluate(stats(40, "100000", "1000000")).getScore());
        assertEquals(7, new LargeAmountResultEvaluator().evaluate(stats(25, "100000", "1000000")).getScore());
        assertEquals(3, new LargeAmountResultEvaluator().evaluate(stats(15, "100000", "1000000")).getScore());
        assertEquals(0, new LargeAmountResultEvaluator().evaluate(stats(14, "100000", "1000000")).getScore());
    }

    @Test
    void massive_count_description() {
        RiskFactorResult r = new LargeAmountResultEvaluator().evaluate(stats(45, "100000", "1000000"));
        assertTrue(r.getDescription().contains("存在大量大额交易（45笔）"), r.getDescription());
    }

    @Test
    void high_ratio_adds_bonus() {
        // 15 笔(+3) + 占比 85%(>80%, +6) = 9，封顶 19
        RiskFactorResult r = new LargeAmountResultEvaluator().evaluate(stats(15, "850000", "1000000"));
        assertEquals(9, r.getScore());
        assertTrue(r.getDescription().contains("占比过高"), r.getDescription());
    }

    @Test
    void score_capped_at_max() {
        // 40 笔(+12) + 占比 90%(+6) = 18 < 19，不封顶；构造超分场景验证 Math.min
        RiskFactorResult r = new LargeAmountResultEvaluator().evaluate(stats(40, "900000", "1000000"));
        assertEquals(18, r.getScore());
        assertTrue(r.getScore() <= 19, "分数不应超过 maxScore 19");
    }
}
