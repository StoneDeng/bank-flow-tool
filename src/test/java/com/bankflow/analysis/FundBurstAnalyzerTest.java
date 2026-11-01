package com.bankflow.analysis;

import com.bankflow.model.BurstPeriod;
import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资金爆发口径的回归用例。
 * <p>
 * 这些断言锁的是「办案口径」而不是实现细节：成段规则、转出先扣减的配对口径、
 * 段尾 7 天闭环、非经营流水剔除、理财通道回流、自适应阈值。
 * 改动 {@code AppConfig.BURST_*} 时必须同步这里与使用手册 13.5。
 */
class FundBurstAnalyzerTest {

    private static final String SELF = "6222000000000001";
    private static final BigDecimal THRESHOLD = new BigDecimal("500000");
    private static final double EPS = 1e-6;

    private static TransactionRecord tx(String time, String debitCredit, String amount,
                                        String counterparty, String cpAccount, String summary) {
        TransactionRecord t = new TransactionRecord();
        t.setTime(LocalDateTime.parse(time));
        t.setDebitCredit(debitCredit);
        t.setAmount(new BigDecimal(amount));
        t.setAccount(SELF);
        t.setCounterparty(counterparty);
        t.setCounterpartyAccount(cpAccount);
        t.setSummary(summary);
        return t;
    }

    private static TransactionRecord in(String time, String amount) {
        return tx(time, "进", amount, "甲公司", "1000000000000001", "货款");
    }

    private static TransactionRecord inCp(String time, String amount, String cp, String cpAccount) {
        return tx(time, "进", amount, cp, cpAccount, "货款");
    }

    private static TransactionRecord out(String time, String amount) {
        return tx(time, "出", amount, "乙公司", "2000000000000002", "货款");
    }

    private static List<TransactionRecord> threeInflows(String day1) {
        List<TransactionRecord> list = new ArrayList<>();
        LocalDate d1 = LocalDate.parse(day1);
        for (int i = 0; i < 3; i++) {
            list.add(in(d1.plusDays(i).toString() + "T10:00", "600000"));
        }
        return list;
    }

    @Test
    void 当日转出按实际转出额计入且足额配对() {
        List<TransactionRecord> txs = threeInflows("2026-01-05");
        LocalDate d1 = LocalDate.parse("2026-01-05");
        for (int i = 0; i < 3; i++) {
            txs.add(out(d1.plusDays(i).toString() + "T17:00", "580000"));
        }

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs, THRESHOLD);
        assertEquals(1, periods.size());
        BurstPeriod p = periods.get(0);

        assertEquals(3, p.getLargeCount());
        assertEquals(0, new BigDecimal("1800000").compareTo(p.getLargeInflowTotal()));
        // 580000 / 600000 = 96.67%，单笔达 90% 门槛 → 全部计入配对
        assertEquals(1.0, p.getMatchedFastOutRatio(), EPS);
        // 每笔进账还差 2 万，由次日转出补齐：当日 58+56+54=168 万，3 日内累计 174 万
        assertEquals(1680000.0 / 1800000.0, p.getFastOutSameDayRatio(), EPS);
        assertEquals(1740000.0 / 1800000.0, p.getFastOut3DayRatio(), EPS);
        assertEquals(1740000.0 / 1800000.0, p.getNetOutflowRatio(), EPS);
        assertTrue(p.getRiskScore() > 80, "全额当日转出的段落应落在高风险档");
    }

    @Test
    void 一笔转出不被多笔进账重复配对() {
        // 两笔进账相隔 5 分钟，窗口重叠；只有一笔 60 万转出
        List<TransactionRecord> txs = new ArrayList<>();
        txs.add(in("2026-02-01T10:00", "600000"));
        txs.add(in("2026-02-01T10:05", "600000"));
        txs.add(in("2026-02-02T10:00", "550000"));
        txs.add(out("2026-02-01T12:00", "600000"));

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs, THRESHOLD);
        assertEquals(1, periods.size());
        BurstPeriod p = periods.get(0);

        // 只有第一笔进账拿到转出额度，配对率 = 600000 / 1750000
        assertEquals(600000.0 / 1750000.0, p.getMatchedFastOutRatio(), EPS);
        assertEquals(600000.0 / 1750000.0, p.getFastOut3DayRatio(), EPS);
        assertEquals(600000.0 / 1750000.0, p.getNetOutflowRatio(), EPS);
    }

    @Test
    void 段尾七天内转出并入本段() {
        List<TransactionRecord> txs = threeInflows("2026-03-01");
        txs.add(out("2026-03-09T09:00", "1700000"));

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs, THRESHOLD);
        assertEquals(1, periods.size());
        BurstPeriod p = periods.get(0);

        assertEquals(LocalDate.parse("2026-03-09"), p.getEnd());
        assertEquals(0, new BigDecimal("1700000").compareTo(p.getOutflowTotal()));
        // 转出落在 3 日配对窗口之外，只进汇总不进配对
        assertEquals(0.0, p.getMatchedFastOutRatio(), EPS);
    }

    @Test
    void 非经营流水不进统计但理财申购保留() {
        List<TransactionRecord> txs = threeInflows("2026-04-01");
        txs.add(tx("2026-04-01T15:00", "进", "5000000", "某公司", "3000000000000003", "退款"));
        txs.add(tx("2026-04-01T16:00", "出", "9000000", "某公司", "3000000000000003", "保证金"));
        txs.add(tx("2026-04-02T09:00", "出", "500000", "理财公司", "8000000000000008", "理财申购 代码 JX2024A1"));

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs, THRESHOLD);
        assertEquals(1, periods.size());
        BurstPeriod p = periods.get(0);

        // 退款 / 保证金被剔除，理财申购保留为转出
        assertEquals(3, p.getLargeCount());
        assertEquals(0, new BigDecimal("1800000").compareTo(p.getLargeInflowTotal()));
        assertEquals(0, new BigDecimal("500000").compareTo(p.getOutflowTotal()));
    }

    @Test
    void 理财申购赎回按产品代码计入回流() {
        List<TransactionRecord> txs = threeInflows("2026-05-01");
        txs.add(tx("2026-05-02T09:00", "出", "500000", "理财公司", "8000000000000008", "理财申购 代码 JX2024A1"));
        txs.add(tx("2026-05-20T09:00", "进", "500000", "理财公司", "8000000000000008", "理财赎回 代码 JX2024A1"));

        List<BurstPeriod> periods = FundBurstAnalyzer.analyze(txs, THRESHOLD);
        assertEquals(1, periods.size());
        BurstPeriod p = periods.get(0);

        // 赎回跨期回到同一产品：回流 50 万 ÷ 段内转出 50 万 = 100%（不与对手方回流重复计）
        assertEquals(0, new BigDecimal("500000").compareTo(p.getOutflowTotal()));
        assertEquals(1.0, p.getBackflowRatio(), EPS);
        assertEquals(4, p.getLargeCount());
    }

    @Test
    void 自适应口径按进账P95收口() {
        List<TransactionRecord> big = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            // 分散在不同月份，避免成段干扰；这里只校验阈值解析
            big.add(in(String.format("2025-%02d-%02dT10:00", (i % 12) + 1, (i % 27) + 1), "3000000"));
        }
        BigDecimal adaptive = FundBurstAnalyzer.resolveThreshold(big);
        assertEquals(0, new BigDecimal("600000").compareTo(adaptive));

        List<TransactionRecord> small = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            small.add(in(String.format("2026-%02d-01T10:00", (i % 9) + 1), "3000000"));
        }
        assertEquals(0, FundBurstAnalyzer.DEFAULT_LARGE_THRESHOLD.compareTo(
                FundBurstAnalyzer.resolveThreshold(small)));
    }

    @Test
    void 零散大额进账不成段() {
        // 2 笔、合计 120 万，既未达 3 笔也未达 150 万
        List<TransactionRecord> txs = new ArrayList<>();
        txs.add(in("2026-06-01T10:00", "600000"));
        txs.add(in("2026-06-02T10:00", "600000"));
        assertTrue(FundBurstAnalyzer.analyze(txs, THRESHOLD).isEmpty());

        // 补到 170 万即可成段（第三笔也须达到大额口径）
        txs.add(in("2026-06-03T10:00", "500000"));
        assertFalse(FundBurstAnalyzer.analyze(txs, THRESHOLD).isEmpty());
    }
}
