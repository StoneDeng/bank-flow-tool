package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


public class SplittingResultEvaluator extends ResultDrivenEvaluator {

    // 拆分交易组数阈值
    private static final int COUNT_MASSIVE = 20;  // 大量（疑似规避监管）
    private static final int COUNT_MANY = 12;     // 一定数量
    private static final int COUNT_SOME = 7;      // 少量
    private static final int COUNT_FEW = 4;       // 极少

    public SplittingResultEvaluator() {
        super("拆分交易", 16,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_SPLITTING,
                        AppConfig.RISK_EVAL_SPLITTING_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getSplittingCount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            if (count >= COUNT_MASSIVE) {
                score = 15;
                desc = "发现多组拆分交易（" + count + "组），疑似规避监管";
            } else if (count >= COUNT_MANY) {
                score = 10;
                desc = "发现一定数量的拆分交易（" + count + "组），需关注";
            } else if (count >= COUNT_SOME) {
                score = 5;
                desc = "发现少量拆分交易（" + count + "组）";
            } else if (count >= COUNT_FEW) {
                score = 2;
                desc = "发现少量拆分交易（" + count + "组）";
            }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现拆分交易");
        }

        return new RiskFactorResult(name, score, desc, count);
    }
}
