package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

import java.math.BigDecimal;

/**
 * 非常规时间交易：夜间（22:00–次日 06:00）交易需达到最小样本门槛（≥3 笔且合计 ≥5 万元）
 * 才进入占比计算；占比档位 1%/2.5%/5%/10% 对应 3/5/7/9 分。
 */
public class UnusualTimeResultEvaluator extends ResultDrivenEvaluator {

    private static final double TIER_LOW = 0.01;
    private static final double TIER_MEDIUM = 0.025;
    private static final double TIER_HIGH = 0.05;
    private static final double TIER_EXTREME = 0.10;

    private static final int SCORE_LOW = 3;
    private static final int SCORE_MEDIUM = 5;
    private static final int SCORE_HIGH = 7;
    private static final int SCORE_EXTREME = 9;

    /** 最小样本门槛：夜间笔数与合计金额 */
    private static final int MIN_COUNT = 3;
    private static final BigDecimal MIN_AMOUNT = new BigDecimal("50000");

    public UnusualTimeResultEvaluator() {
        super("非常规时间交易",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_UNUSUAL_TIME,
                        AppConfig.RISK_EVAL_UNUSUAL_TIME_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getUnusualTimeCount();
        BigDecimal amount = statistics.getUnusualTimeAmount();

        if (count < MIN_COUNT || amount == null || amount.compareTo(MIN_AMOUNT) < 0) {
            return new RiskFactorResult(name, 0,
                    "夜间（22:00–次日 06:00）交易" + count + "笔、合计" + formatAmount(amount)
                            + "元，夜间大额交易未形成规模（门槛：≥" + MIN_COUNT + " 笔且合计 ≥"
                            + formatWan(MIN_AMOUNT) + "），未达到关注门槛。");
        }

        long denominator = statistics.getOriginalTotalTransactionCount() > 0
                ? statistics.getOriginalTotalTransactionCount() : statistics.getTotalTransactionCount();
        if (denominator <= 0) {
            return new RiskFactorResult(name, 0, "缺少总交易笔数，非常规时间占比无法判断");
        }

        double ratio = (double) count / denominator;
        String base = "夜间（22:00–次日 06:00）交易" + count + "笔、合计" + formatAmount(amount)
                + "元，占全部" + denominator + "笔交易的" + percent(ratio) + "。";
        String compare = "正常转账、还款、缴费多发生在白天和傍晚，深夜大额进出不符合日常作息。";

        int score;
        String band;
        if (ratio >= TIER_EXTREME) {
            score = SCORE_EXTREME;
            band = "半夜还在大额动钱，说明这些交易不是按正常生活节奏在走，属于最严重一档。";
        } else if (ratio >= TIER_HIGH) {
            score = SCORE_HIGH;
            band = "夜间大额交易已经占到一定比例，不像正常作息下的操作，属于较高一档。";
        } else if (ratio >= TIER_MEDIUM) {
            score = SCORE_MEDIUM;
            band = "夜间已经出现一定规模的大额交易，属于中等一档。";
        } else if (ratio >= TIER_LOW) {
            score = SCORE_LOW;
            band = "夜间只有少量大额交易，属于较轻一档。";
        } else {
            return new RiskFactorResult(name, 0,
                    base + compare + "深夜大额交易没有形成规模，未达到关注门槛。");
        }

        return new RiskFactorResult(name, score, base + compare + band, count);
    }

    private static String percent(double ratio) {
        return String.format("%.2f%%", ratio * 100);
    }

    private static String formatWan(BigDecimal amount) {
        return amount.movePointLeft(4).setScale(0, java.math.RoundingMode.HALF_UP).toPlainString() + " 万元";
    }
}
