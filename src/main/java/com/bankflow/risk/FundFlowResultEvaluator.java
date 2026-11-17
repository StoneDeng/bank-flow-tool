package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

import java.math.BigDecimal;

/**
 * 资金归集：只看「多笔来账汇到同一个账户」的比例与资金经过的账户层数，
 * 不再统计单账户数据下不可观测的循环与回流。
 */
public class FundFlowResultEvaluator extends ResultDrivenEvaluator {

    private static final double TIER_LOW = 0.03;
    private static final double TIER_MEDIUM = 0.06;
    private static final double TIER_HIGH = 0.10;
    private static final double TIER_EXTREME = 0.20;

    private static final int SCORE_LOW = 2;
    private static final int SCORE_MEDIUM = 4;
    private static final int SCORE_HIGH = 6;
    private static final int SCORE_EXTREME = 8;

    private static final double W_POOLED = 0.70;
    private static final double W_DEPTH = 0.30;

    public FundFlowResultEvaluator() {
        super("资金归集",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FUND_AGGREGATION,
                        AppConfig.RISK_EVAL_FUND_AGGREGATION_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int total = statistics.getTotalPathCount();
        if (total <= 0) {
            return new RiskFactorResult(name, 0,
                    noHitDescription(statistics, "bank_flow", "银行流水", "未发现可分析的资金流向路径"));
        }

        int pooled = statistics.getPooledPathCount();
        double pooledRatio = (double) pooled / total;
        double depthScore = clamp01((statistics.getAvgPathDepth() - 2.0) / 4.0);
        double avgDepth = statistics.getAvgPathDepth();
        int maxDepth = statistics.getMaxPathDepth();

        double composite = W_POOLED * pooledRatio + W_DEPTH * depthScore;

        String head;
        if (pooled > 0) {
            BigDecimal in = statistics.getPooledTotalAmount();
            BigDecimal out = statistics.getPooledOutflowAmount();
            int sourceCount = statistics.getPooledSourceCount();
            head = "在" + total + "条可追踪的资金链路里，有" + pooled + "条（"
                    + String.format("%.1f%%", pooledRatio * 100) + "）属于资金归集："
                    + "这些锚账户一共收到来自" + sourceCount + "个不同来源账户的多笔来账（工资代发不算来源），"
                    + "累计汇入" + formatAmount(in) + "元，再由锚账户转出" + formatAmount(out) + "元";
        } else {
            head = "共梳理出" + total + "条资金链路，没有出现「≥2 个非工资来源账户汇入后由锚账户转出」的归集情形";
        }
        String anchor = statistics.getPooledAnchorLabel();
        String depthText;
        if (pooled > 0 && anchor != null && !anchor.isEmpty()) {
            depthText = "。主要锚账户是 " + anchor + "，钱进来后平均还要经过"
                    + String.format("%.1f", avgDepth) + "个账户、最长经过" + maxDepth + "个账户才最终转出";
        } else {
            depthText = "。钱进来之后平均还要经过" + String.format("%.1f", avgDepth)
                    + "个账户才最终转出，最长经过" + maxDepth + "个账户";
        }

        String compare = "正常家庭的账户主要靠工资和一两个固定的人打钱，不会好几个账户分别汇进来再集中转走。";

        int score;
        String band;
        if (composite >= TIER_EXTREME) {
            score = SCORE_EXTREME;
            band = "多个来源的钱先汇到一处再集中转出，是典型的归集走账，属于最严重一档。";
        } else if (composite >= TIER_HIGH) {
            score = SCORE_HIGH;
            band = "多个来源的钱先汇到一处再集中转出，是典型的归集走账，属于较高一档。";
        } else if (composite >= TIER_MEDIUM) {
            score = SCORE_MEDIUM;
            band = "已经出现多个来源汇入同一账户再转出的情况，属于中等一档。";
        } else if (composite >= TIER_LOW) {
            score = SCORE_LOW;
            band = "只有少量链路呈现多来源归集，属于较轻一档。";
        } else {
            return new RiskFactorResult(name, 0,
                    head + depthText + "。正常家庭的账户主要靠工资和一两个固定的人打钱，不会由多个账户汇进来再集中转走，未达到关注门槛。");
        }

        String desc = head + depthText + "。" + compare + band;
        return new RiskFactorResult(name, score, desc, total);
    }

    private static double clamp01(double value) {
        return Math.max(0, Math.min(1, value));
    }
}
