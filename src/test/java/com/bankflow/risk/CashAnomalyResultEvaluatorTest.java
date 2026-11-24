package com.bankflow.risk;

import com.bankflow.model.DataSourceStatus;
import com.bankflow.risk.ResultDrivenEvaluator.AnalysisStatistics;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CashAnomalyResultEvaluator 表驱动测试（对齐 a9f9579 之后的存现/取现双轨实现）：
 * 存现绝对额/存现率、取现绝对额/取现率四组阈值，单侧取较高档，两侧相加封顶 16。
 */
class CashAnomalyResultEvaluatorTest {

    /**
     * @param count   现金笔数（只影响"是否有现金"判断与明细展示，不单独计分）
     * @param deposit 存现总额（元）
     * @param withdraw 取现总额（元）
     * @param inflow  本人总流入（存现率分母）
     * @param outflow 本人总流出（取现率分母）
     */
    private static AnalysisStatistics stats(int count, String deposit, String withdraw,
                                            String inflow, String outflow) {
        AnalysisStatistics s = new AnalysisStatistics();
        s.setCashAnomalyCount(count);
        s.setCashAnomalyTotal(new BigDecimal(deposit));
        s.setWithdrawAnomalyTotal(new BigDecimal(withdraw));
        s.setTotalInflow(new BigDecimal(inflow));
        s.setTotalOutflow(new BigDecimal(outflow));
        s.getDataSourceStatuses().put("bank_flow",
                DataSourceStatus.collected("bank_flow", "银行流水", 1, 1));
        return s;
    }

    @Test
    void zero_cash_reports_none() {
        RiskFactorResult r = new CashAnomalyResultEvaluator()
                .evaluate(stats(0, "0", "0", "1000000", "1000000"));
        assertEquals(0, r.getScore());
        assertEquals("未发现现金存现/取现异常", r.getDescription());
        assertEquals(0, r.getCount());
    }

    @Test
    void missing_flow_source_says_cannot_judge() {
        AnalysisStatistics s = new AnalysisStatistics();
        s.setCashAnomalyCount(0);
        s.setCashAnomalyTotal(BigDecimal.ZERO);
        s.setWithdrawAnomalyTotal(BigDecimal.ZERO);
        RiskFactorResult r = new CashAnomalyResultEvaluator().evaluate(s);
        assertEquals(0, r.getScore());
        assertEquals("银行流水未采集，无法判断", r.getDescription());
    }

    @Test
    void deposit_absolute_amount_tiers() {
        // 总流入 1 亿，存现率压在 1% 以下，隔离绝对额档
        // 50/100/300/500 万 → 4/7/11/16
        assertEquals(4, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "500000", "0", "100000000", "100000000")).getScore());
        assertEquals(7, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "1000000", "0", "100000000", "100000000")).getScore());
        assertEquals(11, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "3000000", "0", "100000000", "100000000")).getScore());
        assertEquals(16, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "5000000", "0", "100000000", "100000000")).getScore());
        // 不足 50 万
        assertEquals(0, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "499999", "0", "100000000", "100000000")).getScore());
    }

    @Test
    void deposit_rate_tiers() {
        // 总流入 100 万，存现绝对额都低于 50 万，隔离占比档
        // 1%/3%/6%/10% → 4/7/11/16
        assertEquals(4, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "10000", "0", "1000000", "1000000")).getScore());
        assertEquals(7, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "30000", "0", "1000000", "1000000")).getScore());
        assertEquals(11, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "60000", "0", "1000000", "1000000")).getScore());
        assertEquals(16, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "100000", "0", "1000000", "1000000")).getScore());
        // 0.9999%，不足 1%
        assertEquals(0, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "9999", "0", "1000000", "1000000")).getScore());
    }

    @Test
    void withdraw_absolute_amount_tiers() {
        // 总流出 1 亿，取现率压在 3% 以下，隔离绝对额档
        // 100/300/500/1000 万 → 2/5/7/10
        assertEquals(2, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "1000000", "100000000", "100000000")).getScore());
        assertEquals(5, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "3000000", "100000000", "100000000")).getScore());
        assertEquals(7, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "5000000", "100000000", "100000000")).getScore());
        assertEquals(10, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "10000000", "100000000", "100000000")).getScore());
        // 不足 100 万
        assertEquals(0, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "999999", "100000000", "100000000")).getScore());
    }

    @Test
    void withdraw_rate_tiers() {
        // 总流出 100 万，取现绝对额都低于 100 万，隔离占比档
        // 3%/8%/15%/25% → 2/5/7/10
        assertEquals(2, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "30000", "1000000", "1000000")).getScore());
        assertEquals(5, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "80000", "1000000", "1000000")).getScore());
        assertEquals(7, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "150000", "1000000", "1000000")).getScore());
        assertEquals(10, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "250000", "1000000", "1000000")).getScore());
        // 2.9999%，不足 3%
        assertEquals(0, new CashAnomalyResultEvaluator()
                .evaluate(stats(5, "0", "29999", "1000000", "1000000")).getScore());
    }

    @Test
    void deposit_and_withdraw_scores_add_and_cap_at_16() {
        // 存现 500 万（绝对额 16）+ 取现 1000 万（绝对额 10）= 26，封顶 16
        RiskFactorResult r = new CashAnomalyResultEvaluator()
                .evaluate(stats(20, "5000000", "10000000", "100000000", "100000000"));
        assertEquals(16, r.getScore());
        assertTrue(r.getScore() <= 16, "分数不应超过满分 16");
    }

    @Test
    void high_amount_description_states_actual_numbers() {
        // 存现 250 万 / 账户原始总进账（含本人互转）1000 万 = 25%，绝对额 7 分、占比 16 分，取较高档 16 分
        RiskFactorResult r = new CashAnomalyResultEvaluator()
                .evaluate(stats(3, "2500000", "0", "10000000", "10000000"));
        assertEquals(16, r.getScore());
        assertTrue(r.getDescription().contains("现金存入 250.00万元"), r.getDescription());
        assertTrue(r.getDescription().contains("占账户原始总进账（含本人互转）的25.0%"), r.getDescription());
        assertTrue(r.getDescription().contains("属于最严重一档"), r.getDescription());
    }

    @Test
    void cash_count_alone_does_not_score() {
        // 新口径按金额与占比评分，笔数不再单独计分
        RiskFactorResult r = new CashAnomalyResultEvaluator()
                .evaluate(stats(45, "0", "0", "1000000", "1000000"));
        assertEquals(0, r.getScore());
        assertTrue(r.getDescription().contains("未达到关注门槛"), r.getDescription());
    }
}
