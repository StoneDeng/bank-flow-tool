package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


public class FrequentResultEvaluator extends ResultDrivenEvaluator {

    // 笔数阈值
    private static final int COUNT_MASSIVE = 20;  // 大量
    private static final int COUNT_MANY = 12;     // 一定数量
    private static final int COUNT_SOME = 7;      // 少量

    public FrequentResultEvaluator() {
        super("高频交易", 6,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FREQUENT,
                        AppConfig.RISK_EVAL_FREQUENT_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getFrequentCount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            if (count >= COUNT_MASSIVE) {
                score = 10;
                desc = "发现多人高频交易（" + count + "人），单日交易笔数异常";
            } else if (count >= COUNT_MANY) {
                score = 6;
                desc = "发现一定数量的高频交易人员（" + count + "人）";
            } else if (count >= COUNT_SOME) {
                score = 2;
                desc = "发现少量高频交易人员（" + count + "人）";
            }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现高频交易");
        }

        score = Math.min(score, 6);

        return new RiskFactorResult(name, score, desc, count);
    }
}
