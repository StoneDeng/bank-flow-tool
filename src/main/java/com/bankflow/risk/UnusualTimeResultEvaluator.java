package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


public class UnusualTimeResultEvaluator extends ResultDrivenEvaluator {

    // 占比阈值
    private static final double RATIO_MASSIVE = 0.2;   // 大量
    private static final double RATIO_MANY = 0.12;     // 较多

    // 笔数阈值
    private static final int COUNT_MASSIVE = 40;  // 大量
    private static final int COUNT_MANY = 20;     // 较多
    private static final int COUNT_SOME = 8;      // 少量

    public UnusualTimeResultEvaluator() {
        super("非常规时间交易", 9,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_UNUSUAL_TIME,
                        AppConfig.RISK_EVAL_UNUSUAL_TIME_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getUnusualTimeCount();
        long totalCount = statistics.getTotalTransactionCount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            long denominator = statistics.getOriginalTotalTransactionCount() > 0 
                    ? statistics.getOriginalTotalTransactionCount() : totalCount;
            double ratio = denominator > 0 ? (double) count / denominator : 0;

            if (ratio > RATIO_MASSIVE || count >= COUNT_MASSIVE) {
                score = 10;
                desc = "存在大量非常规时间交易（" + count + "笔），占比" + String.format("%.1f", ratio * 100) + "%";
            } else if (ratio > RATIO_MANY || count >= COUNT_MANY) {
                score = 6;
                desc = "存在较多非常规时间交易（" + count + "笔）";
            } else if (count >= COUNT_SOME) {
                score = 2;
                desc = "发现少量非常规时间交易（" + count + "笔）";
            }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现非常规时间交易");
        }

        score = Math.min(score, 9);

        return new RiskFactorResult(name, score, desc, count);
    }
}
