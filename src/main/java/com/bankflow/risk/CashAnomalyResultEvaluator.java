package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 现金脱管：存现、取现各自按「绝对额」与「分方向占比」双轨计分。
 * <p>存现：绝对额 ≥50/100/300/500 万 → 4/7/11/16；存现率（存现额/总流入）≥1%/3%/6%/10% → 4/7/11/16。
 * <p>取现：绝对额 ≥100/300/500/1000 万 → 2/5/7/10；取现率（取现额/总流出）≥3%/8%/15%/25% → 2/5/7/10。
 * <p>每一侧取两条路中较高的一档，存现得分与取现得分相加，封顶 16 分。
 * 存现是资金来源不明，信号强于仅代表去向的取现，因此存现单侧可拿满 16 分、取现最高 10 分。
 */
public class CashAnomalyResultEvaluator extends ResultDrivenEvaluator {

    private static final int MAX_SCORE = 16;

    // ===== 存现：绝对额（元） =====
    private static final BigDecimal DEPOSIT_ABS_LOW = new BigDecimal("500000");
    private static final BigDecimal DEPOSIT_ABS_MEDIUM = new BigDecimal("1000000");
    private static final BigDecimal DEPOSIT_ABS_HIGH = new BigDecimal("3000000");
    private static final BigDecimal DEPOSIT_ABS_EXTREME = new BigDecimal("5000000");

    // ===== 存现率（存现额 / 总流入） =====
    private static final double DEPOSIT_RATE_LOW = 0.01;
    private static final double DEPOSIT_RATE_MEDIUM = 0.03;
    private static final double DEPOSIT_RATE_HIGH = 0.06;
    private static final double DEPOSIT_RATE_EXTREME = 0.10;

    private static final int DEPOSIT_SCORE_LOW = 4;
    private static final int DEPOSIT_SCORE_MEDIUM = 7;
    private static final int DEPOSIT_SCORE_HIGH = 11;
    private static final int DEPOSIT_SCORE_EXTREME = 16;

    // ===== 取现：绝对额（元） =====
    private static final BigDecimal WITHDRAW_ABS_LOW = new BigDecimal("1000000");
    private static final BigDecimal WITHDRAW_ABS_MEDIUM = new BigDecimal("3000000");
    private static final BigDecimal WITHDRAW_ABS_HIGH = new BigDecimal("5000000");
    private static final BigDecimal WITHDRAW_ABS_EXTREME = new BigDecimal("10000000");

    // ===== 取现率（取现额 / 总流出） =====
    private static final double WITHDRAW_RATE_LOW = 0.03;
    private static final double WITHDRAW_RATE_MEDIUM = 0.08;
    private static final double WITHDRAW_RATE_HIGH = 0.15;
    private static final double WITHDRAW_RATE_EXTREME = 0.25;

    private static final int WITHDRAW_SCORE_LOW = 2;
    private static final int WITHDRAW_SCORE_MEDIUM = 5;
    private static final int WITHDRAW_SCORE_HIGH = 7;
    private static final int WITHDRAW_SCORE_EXTREME = 10;

    public CashAnomalyResultEvaluator() {
        super("现金脱管",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_CASH,
                        AppConfig.RISK_EVAL_CASH_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getCashAnomalyCount();
        BigDecimal deposit = nz(statistics.getCashAnomalyTotal());
        BigDecimal withdraw = nz(statistics.getWithdrawAnomalyTotal());

        if (count <= 0 && deposit.signum() == 0 && withdraw.signum() == 0) {
            return new RiskFactorResult(name, 0,
                    noHitDescription(statistics, "bank_flow", "银行流水", "未发现现金存现/取现异常"));
        }

        BigDecimal inflow = nz(statistics.getTotalInflow());
        BigDecimal outflow = nz(statistics.getTotalOutflow());
        if (inflow.signum() <= 0 && outflow.signum() <= 0) {
            return new RiskFactorResult(name, 0, "缺少账户原始总进账/总支出，现金占比无法判断");
        }

        double depositRate = inflow.signum() > 0
                ? deposit.divide(inflow, 6, RoundingMode.HALF_UP).doubleValue() : 0;
        double withdrawRate = outflow.signum() > 0
                ? withdraw.divide(outflow, 6, RoundingMode.HALF_UP).doubleValue() : 0;

        int depositAbsScore = scoreByAmount(deposit,
                DEPOSIT_ABS_LOW, DEPOSIT_ABS_MEDIUM, DEPOSIT_ABS_HIGH, DEPOSIT_ABS_EXTREME,
                DEPOSIT_SCORE_LOW, DEPOSIT_SCORE_MEDIUM, DEPOSIT_SCORE_HIGH, DEPOSIT_SCORE_EXTREME);
        int depositRateScore = scoreByRate(depositRate,
                DEPOSIT_RATE_LOW, DEPOSIT_RATE_MEDIUM, DEPOSIT_RATE_HIGH, DEPOSIT_RATE_EXTREME,
                DEPOSIT_SCORE_LOW, DEPOSIT_SCORE_MEDIUM, DEPOSIT_SCORE_HIGH, DEPOSIT_SCORE_EXTREME);
        int depositScore = Math.max(depositAbsScore, depositRateScore);

        int withdrawAbsScore = scoreByAmount(withdraw,
                WITHDRAW_ABS_LOW, WITHDRAW_ABS_MEDIUM, WITHDRAW_ABS_HIGH, WITHDRAW_ABS_EXTREME,
                WITHDRAW_SCORE_LOW, WITHDRAW_SCORE_MEDIUM, WITHDRAW_SCORE_HIGH, WITHDRAW_SCORE_EXTREME);
        int withdrawRateScore = scoreByRate(withdrawRate,
                WITHDRAW_RATE_LOW, WITHDRAW_RATE_MEDIUM, WITHDRAW_RATE_HIGH, WITHDRAW_RATE_EXTREME,
                WITHDRAW_SCORE_LOW, WITHDRAW_SCORE_MEDIUM, WITHDRAW_SCORE_HIGH, WITHDRAW_SCORE_EXTREME);
        int withdrawScore = Math.max(withdrawAbsScore, withdrawRateScore);

        int total = Math.min(MAX_SCORE, depositScore + withdrawScore);
        String largestCash = largestCashText(statistics);
        if (total <= 0) {
            return new RiskFactorResult(name, 0,
                    "现金存入" + formatAmount(deposit) + "元，占账户原始总进账（含本人互转）的" + percent(depositRate)
                            + "；现金取出" + formatAmount(withdraw) + "元，占全部支出的" + percent(withdrawRate)
                            + "。" + largestCash
                            + "领工资、做生意收款都走转账，正常进账里几乎不会出现成笔的现金，这些金额和占比都不突出，未达到关注门槛。");
        }

        StringBuilder numbers = new StringBuilder();
        if (deposit.signum() > 0) {
            numbers.append("现金存入 ").append(formatAmount(deposit)).append("元，占账户原始总进账（含本人互转）的")
                    .append(percent(depositRate));
        }
        if (withdraw.signum() > 0) {
            if (numbers.length() > 0) numbers.append("；");
            numbers.append("现金取出 ").append(formatAmount(withdraw)).append("元，占全部支出的")
                    .append(percent(withdrawRate));
        }
        if (numbers.length() == 0) {
            numbers.append("共识别 ").append(count).append(" 笔现金交易");
        }
        numbers.append("。");

        // 存现是「说不清谁给的钱」，取现是「钱出了账户看不到去向」，两者参照物不同
        String compare = deposit.signum() > 0
                ? "领工资、做生意收款都走转账，正常进账里几乎不会出现成笔的现金。这些钱既证明不了是谁给的，也追不到去了哪里，"
                : "日常开销、还贷缴费都走转账，正常账户不会频繁大额取现。钱一旦取成现金，出了账户就看不到去向，";
        String desc = numbers + largestCash + compare + severityTextByScore(total, getMaxScore()) + "。";
        return new RiskFactorResult(name, total, desc, count);
    }

    /** 点名金额最大的一笔现金交易：日期、金额、存现/取现；取不到就返回空串 */
    private String largestCashText(AnalysisStatistics statistics) {
        String time = statistics.getLargestCashTime();
        BigDecimal amount = statistics.getLargestCashAmount();
        if (time == null || time.isEmpty() || amount == null || amount.signum() <= 0) return "";
        String direction = statistics.getLargestCashDirection();
        return "金额最大的一笔是 " + time + " "
                + (direction.isEmpty() ? "现金交易" : direction) + " "
                + formatAmount(amount) + "元。";
    }

    /** 绝对额档：从高到低命中第一档 */
    private static int scoreByAmount(BigDecimal amount,
                                     BigDecimal low, BigDecimal medium, BigDecimal high, BigDecimal extreme,
                                     int lowScore, int mediumScore, int highScore, int extremeScore) {
        if (amount.compareTo(extreme) >= 0) return extremeScore;
        if (amount.compareTo(high) >= 0) return highScore;
        if (amount.compareTo(medium) >= 0) return mediumScore;
        if (amount.compareTo(low) >= 0) return lowScore;
        return 0;
    }

    /** 占比档：从高到低命中第一档 */
    private static int scoreByRate(double rate,
                                   double low, double medium, double high, double extreme,
                                   int lowScore, int mediumScore, int highScore, int extremeScore) {
        if (rate >= extreme) return extremeScore;
        if (rate >= high) return highScore;
        if (rate >= medium) return mediumScore;
        if (rate >= low) return lowScore;
        return 0;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private static String percent(double ratio) {
        return String.format("%.1f%%", ratio * 100);
    }
}
