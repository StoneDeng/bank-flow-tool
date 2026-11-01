package com.bankflow.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 企业资金爆发期。
 * 由 FundBurstAnalyzer 将相邻的大额进账聚合为一段，承载该段的进出一览、
 * 进账后快速转出比例、主要对手方以及逐笔大额进账明细。
 */
public class BurstPeriod {

    /** 区间内某一对手方的进账汇总 */
    public static class CounterpartyAmount {
        private final String name;
        private BigDecimal amount = BigDecimal.ZERO;
        private int count;

        public CounterpartyAmount(String name) {
            this.name = name;
        }

        public String getName() { return name; }
        public BigDecimal getAmount() { return amount; }
        public int getCount() { return count; }

        public void add(BigDecimal amt) {
            if (amt != null) amount = amount.add(amt);
            count++;
        }
    }

    /** 大额进账之后的「首笔有效去向」 */
    public static class OutflowTrace {
        private final String counterparty;
        private final BigDecimal amount;
        private final LocalDateTime time;

        public OutflowTrace(String counterparty, BigDecimal amount, LocalDateTime time) {
            this.counterparty = counterparty;
            this.amount = amount;
            this.time = time;
        }

        public String getCounterparty() { return counterparty; }
        public BigDecimal getAmount() { return amount; }
        public LocalDateTime getTime() { return time; }
    }

    private final LocalDate start;
    private final LocalDate end;
    private BigDecimal inflowTotal = BigDecimal.ZERO;
    private BigDecimal outflowTotal = BigDecimal.ZERO;
    private BigDecimal largeInflowTotal = BigDecimal.ZERO;
    private int largeCount;
    private int transactionCount;
    private double fastOutSameDayRatio;
    private double fastOut3DayRatio;
    /** 净流出率 = 段内全部转出 ÷ 段内全部进账（可超 100%） */
    private double netOutflowRatio;
    /** 3 日配对转出率：窗口转出累计 ≥ 进账额 90% 的大额进账，其金额占大额进账总额之比 */
    private double matchedFastOutRatio;
    /** 整数金额占比：大额进账中整万金额的笔数占比 */
    private double roundAmountRatio;
    /** 回流率：段内转出中又流向「本段进账对手方」的金额占段内转出总额之比（对倒/回流特征） */
    private double backflowRatio;
    /** 进账对手方集中度（HHI）：Σ(各对手方进账占比²)，1 表示全部进账来自同一对手方 */
    private double topInflowHhi;
    /** 综合风险分 0-100，仅用于段间排序与筛查优先级，不是法律定性结论 */
    private double riskScore;
    private List<CounterpartyAmount> topCounterparties = new ArrayList<>();
    private final List<TransactionRecord> largeInflows = new ArrayList<>();
    /** 与 largeInflows 按下标一一对应的首笔去向，可能为 null（未找到有效转出） */
    private final List<OutflowTrace> outflowTraces = new ArrayList<>();

    public BurstPeriod(LocalDate start, LocalDate end) {
        this.start = start;
        this.end = end;
    }

    public LocalDate getStart() { return start; }
    public LocalDate getEnd() { return end; }
    public BigDecimal getInflowTotal() { return inflowTotal; }
    public BigDecimal getOutflowTotal() { return outflowTotal; }
    /** 区间净额 = 全部进账 - 全部出账 */
    public BigDecimal getNet() { return inflowTotal.subtract(outflowTotal); }
    public BigDecimal getLargeInflowTotal() { return largeInflowTotal; }
    public int getLargeCount() { return largeCount; }
    public int getTransactionCount() { return transactionCount; }
    /** 大额进账中「入账当日即出现转出」的金额占比 */
    public double getFastOutSameDayRatio() { return fastOutSameDayRatio; }
    /** 大额进账中「3 日内出现转出」的金额占比 */
    public double getFastOut3DayRatio() { return fastOut3DayRatio; }
    /** 净流出率：段内全部转出 ÷ 全部进账，可超 1 */
    public double getNetOutflowRatio() { return netOutflowRatio; }
    /** 3 日配对转出率：配对大额进账金额 ÷ 大额进账总额 */
    public double getMatchedFastOutRatio() { return matchedFastOutRatio; }
    /** 整数金额（整万）占大额进账笔数之比 */
    public double getRoundAmountRatio() { return roundAmountRatio; }
    /** 回流率：段内转出中流向本段进账对手方的金额占段内转出总额之比 */
    public double getBackflowRatio() { return backflowRatio; }
    /** 进账对手方集中度 HHI（0-1，越大越集中） */
    public double getTopInflowHhi() { return topInflowHhi; }
    /** 综合风险分 0-100 */
    public double getRiskScore() { return riskScore; }
    public List<CounterpartyAmount> getTopCounterparties() { return topCounterparties; }
    public List<TransactionRecord> getLargeInflows() { return largeInflows; }

    /** 第 index 笔大额进账之后的首笔有效去向；未找到返回 null */
    public OutflowTrace getOutflowTrace(int index) {
        return index >= 0 && index < outflowTraces.size() ? outflowTraces.get(index) : null;
    }

    public void addInflow(BigDecimal amount) {
        if (amount != null) inflowTotal = inflowTotal.add(amount);
    }

    public void addOutflow(BigDecimal amount) {
        if (amount != null) outflowTotal = outflowTotal.add(amount);
    }

    public void addLargeInflow(TransactionRecord record) {
        if (record == null) return;
        largeInflows.add(record);
        largeInflowTotal = largeInflowTotal.add(record.getAbsoluteAmount());
        largeCount++;
    }

    /** 与 addLargeInflow 成对调用，保持下标对齐 */
    public void addOutflowTrace(OutflowTrace trace) {
        outflowTraces.add(trace);
    }

    public void setTransactionCount(int count) { this.transactionCount = count; }

    public void setFastOutSameDayRatio(double ratio) { this.fastOutSameDayRatio = clamp01(ratio); }

    public void setFastOut3DayRatio(double ratio) { this.fastOut3DayRatio = clamp01(ratio); }

    public void setNetOutflowRatio(double ratio) { this.netOutflowRatio = Math.max(0, ratio); }

    public void setMatchedFastOutRatio(double ratio) { this.matchedFastOutRatio = clamp01(ratio); }

    public void setRoundAmountRatio(double ratio) { this.roundAmountRatio = clamp01(ratio); }

    public void setBackflowRatio(double ratio) { this.backflowRatio = clamp01(ratio); }

    public void setTopInflowHhi(double hhi) { this.topInflowHhi = clamp01(hhi); }

    public void setRiskScore(double score) {
        this.riskScore = score < 0 ? 0 : Math.min(score, 100);
    }

    public void setTopCounterparties(List<CounterpartyAmount> list) {
        this.topCounterparties = list != null ? list : new ArrayList<>();
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1);
    }
}
