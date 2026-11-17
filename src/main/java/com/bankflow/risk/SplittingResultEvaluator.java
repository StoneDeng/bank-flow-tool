package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

/**
 * 拆分密度：拆分交易笔数占总交易笔数比例，组均笔数作为辅助加分。
 * 不再使用拆分绝对组数作为门槛。
 */
public class SplittingResultEvaluator extends ResultDrivenEvaluator {

    private static final double DENSITY_LOW = 0.0005;      // 0.05%
    private static final double DENSITY_MEDIUM = 0.0015;   // 0.15%
    private static final double DENSITY_HIGH = 0.0035;     // 0.35%
    private static final double DENSITY_EXTREME = 0.0060;  // 0.60%

    private static final int SCORE_LOW = 4;
    private static final int SCORE_MEDIUM = 8;
    private static final int SCORE_HIGH = 10;
    private static final int SCORE_EXTREME = 13;

    private static final double AVG_GROUP_BONUS_THRESHOLD = 5.0;
    private static final int AVG_GROUP_BONUS = 1;

    public SplittingResultEvaluator() {
        super("拆分密度",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_SPLITTING,
                        AppConfig.RISK_EVAL_SPLITTING_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        long splitTransactions = statistics.getSplittingTransactionCount();
        int groups = statistics.getSplittingCount();

        if (splitTransactions <= 0 && groups <= 0) {
            return new RiskFactorResult(name, 0,
                    noHitDescription(statistics, "bank_flow", "银行流水", "未发现拆分交易"));
        }

        long denominator = statistics.getOriginalTotalTransactionCount() > 0
                ? statistics.getOriginalTotalTransactionCount() : statistics.getTotalTransactionCount();
        if (denominator <= 0) {
            return new RiskFactorResult(name, 0, "缺少总交易笔数，拆分密度无法判断");
        }

        double density = (double) splitTransactions / denominator;
        double avgGroup = statistics.getAvgSplittingGroupSize();
        String estimateNote = statistics.isSplittingEstimated()
                ? "（组内笔数按每组至少 2 笔估算）" : "";

        int score;
        String level;
        if (density >= DENSITY_EXTREME) {
            score = SCORE_EXTREME;
            level = "极高";
        } else if (density >= DENSITY_HIGH) {
            score = SCORE_HIGH;
            level = "高";
        } else if (density >= DENSITY_MEDIUM) {
            score = SCORE_MEDIUM;
            level = "中";
        } else if (density >= DENSITY_LOW) {
            score = SCORE_LOW;
            level = "低";
        } else {
            return new RiskFactorResult(name, 0,
                    "共发现" + groups + "组、" + splitTransactions + "笔拆分交易，占全部"
                            + denominator + "笔交易的" + percent(density) + "，平均每组"
                            + String.format("%.1f", avgGroup) + "笔" + estimateNote
                            + "。正常缴费、还款是一笔就是一笔，这个密度属于偶发，未达到关注门槛。");
        }

        if (avgGroup >= AVG_GROUP_BONUS_THRESHOLD) {
            score = Math.min(SCORE_EXTREME, score + AVG_GROUP_BONUS);
        }

        String desc = "共发现" + groups + "组、" + splitTransactions + "笔拆分交易，占全部"
                + denominator + "笔交易的" + percent(density) + "，平均每组"
                + String.format("%.1f", avgGroup) + "笔" + estimateNote
                + "。正常缴费、还款是一笔就是一笔，不会卡着某个金额线把同一笔钱拆成几笔转。"
                + "把一笔钱拆开走，通常是为了让单笔金额不显眼，" + severityText(level) + "。";
        return new RiskFactorResult(name, score, desc, groups);
    }

    private static String percent(double ratio) {
        return String.format("%.2f%%", ratio * 100);
    }
}
