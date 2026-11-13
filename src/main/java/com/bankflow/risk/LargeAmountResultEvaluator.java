package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


import java.math.BigDecimal;
import java.math.RoundingMode;

public class LargeAmountResultEvaluator extends ResultDrivenEvaluator {

    // 笔数阈值
    private static final int COUNT_MASSIVE = 40;  // 大量
    private static final int COUNT_MANY = 25;     // 较多
    private static final int COUNT_SOME = 15;     // 一定数量

    // 占比阈值
    private static final double RATIO_VERY_HIGH = 0.8;  // 占比过高
    private static final double RATIO_HIGH = 0.6;       // 占比较高

    public LargeAmountResultEvaluator() {
        super("大额交易", 19,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_LARGE_AMOUNT,
                        AppConfig.RISK_EVAL_LARGE_AMOUNT_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getLargeAmountCount();
        BigDecimal total = statistics.getLargeAmountTotal();
        BigDecimal allTotal = statistics.getTotalAmount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            if (count >= COUNT_MASSIVE) {
                score += 12;
                desc = "存在大量大额交易（" + count + "笔），合计金额" + formatAmount(total) + "元";
            } else if (count >= COUNT_MANY) {
                score += 7;
                desc = "存在较多大额交易（" + count + "笔），合计金额" + formatAmount(total) + "元";
            } else if (count >= COUNT_SOME) {
                score += 3;
                desc = "存在一定数量的大额交易（" + count + "笔），合计金额" + formatAmount(total) + "元";
            }

            BigDecimal denominator = statistics.getOriginalTotalAmount() != null && statistics.getOriginalTotalAmount().compareTo(BigDecimal.ZERO) > 0 
                    ? statistics.getOriginalTotalAmount() : allTotal;
                if (denominator != null && denominator.compareTo(BigDecimal.ZERO) > 0 && total != null) {
                    double ratio = total.divide(denominator, 4, RoundingMode.HALF_UP).doubleValue();
                    if (ratio > RATIO_VERY_HIGH) {
                        score += 6;
                        desc += "，大额交易占总交易金额的" + String.format("%.1f", ratio * 100) + "%，占比过高";
                    } else if (ratio > RATIO_HIGH) {
                        score += 3;
                        desc += "，大额交易占总交易金额的" + String.format("%.1f", ratio * 100) + "%，占比较高";
                    }
                }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现大额交易");
        }

        score = Math.min(score, 19);

        return new RiskFactorResult(name, score, desc, count);
    }
}
