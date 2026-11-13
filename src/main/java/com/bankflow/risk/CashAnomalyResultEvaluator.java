package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


import java.math.BigDecimal;
import java.math.RoundingMode;

public class CashAnomalyResultEvaluator extends ResultDrivenEvaluator {

    // 笔数阈值
    private static final int COUNT_MASSIVE = 20;    // 大量
    private static final int COUNT_MANY = 12;       // 较多
    private static final int COUNT_SOME = 7;        // 少量
    private static final int COUNT_FEW = 4;         // 极少

    // 金额阈值
    private static final BigDecimal LARGE_CASH_TOTAL = new BigDecimal("2000000"); // 大额现金总额

    // 占比阈值
    private static final double RATIO_VERY_HIGH = 0.4;  // 占比过高
    private static final double RATIO_HIGH = 0.25;      // 占比较高

    public CashAnomalyResultEvaluator() {
        super("现金交易异常", 16,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_CASH,
                        AppConfig.RISK_EVAL_CASH_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getCashAnomalyCount();
        BigDecimal total = statistics.getCashAnomalyTotal();
        BigDecimal allTotal = statistics.getTotalAmount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            if (count >= COUNT_MASSIVE || (total != null && total.compareTo(LARGE_CASH_TOTAL) > 0)) {
                score = 12;
                String amountStr = total != null && total.compareTo(BigDecimal.ZERO) > 0
                        ? formatAmount(total) + "元" : "未知";
                desc = "存在大量异常现金交易（" + count + "笔），合计金额" + amountStr;
            } else if (count >= COUNT_MANY) {
                score = 7;
                String amountStr = total != null && total.compareTo(BigDecimal.ZERO) > 0
                        ? "，合计金额" + formatAmount(total) + "元" : "";
                desc = "存在较多异常现金交易（" + count + "笔）" + amountStr;
            } else if (count >= COUNT_SOME) {
                score = 3;
                String amountStr = total != null && total.compareTo(BigDecimal.ZERO) > 0
                        ? "，合计金额" + formatAmount(total) + "元" : "";
                desc = "发现少量异常现金交易（" + count + "笔）" + amountStr;
            } else if (count >= COUNT_FEW) {
                score = 1;
                String amountStr = total != null && total.compareTo(BigDecimal.ZERO) > 0
                        ? "，合计金额" + formatAmount(total) + "元" : "";
                desc = "发现少量异常现金交易（" + count + "笔）" + amountStr;
            }

            BigDecimal denominator = statistics.getOriginalTotalAmount() != null && statistics.getOriginalTotalAmount().compareTo(BigDecimal.ZERO) > 0 
                    ? statistics.getOriginalTotalAmount() : allTotal;
                if (denominator != null && denominator.compareTo(BigDecimal.ZERO) > 0 && total != null) {
                    double ratio = total.divide(denominator, 4, RoundingMode.HALF_UP).doubleValue();
                    if (ratio > RATIO_VERY_HIGH) {
                        score += 4;
                        desc += "，现金交易占总交易金额的" + String.format("%.1f", ratio * 100) + "%，占比过高";
                    } else if (ratio > RATIO_HIGH) {
                        score += 2;
                        desc += "，现金交易占总交易金额的" + String.format("%.1f", ratio * 100) + "%，占比较高";
                    }
                }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现现金交易异常");
        }

        score = Math.min(score, 16);

        return new RiskFactorResult(name, score, desc, count);
    }
}
