package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 对手方集中度：前三大对手方金额占比（60%）与单一对手方最高占比（40%）加权。
 * 全部为比例口径，不随流水规模放大。
 */
public class CounterpartyConcentrationEvaluator extends ResultDrivenEvaluator {

    private static final double TIER_LOW = 0.20;
    private static final double TIER_MEDIUM = 0.30;
    private static final double TIER_HIGH = 0.45;
    private static final double TIER_EXTREME = 0.60;

    private static final int SCORE_LOW = 6;
    private static final int SCORE_MEDIUM = 11;
    private static final int SCORE_HIGH = 16;
    private static final int SCORE_EXTREME = 20;

    private static final double WEIGHT_TOP3 = 0.6;
    private static final double WEIGHT_TOP1 = 0.4;

    public CounterpartyConcentrationEvaluator() {
        super("对手方集中度",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_COUNTERPARTY_CONCENTRATION,
                        AppConfig.RISK_EVAL_COUNTERPARTY_CONCENTRATION_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        double top3 = statistics.getTop3ConcentrationRate() / 100.0;
        double top1 = statistics.getTop1CounterpartyRate() / 100.0;

        if (top3 <= 0 && top1 <= 0) {
            return new RiskFactorResult(name, 0,
                    noHitDescription(statistics, "bank_flow", "银行流水", "未发现对手方集中特征"));
        }

        double composite = top1 > 0 ? WEIGHT_TOP3 * top3 + WEIGHT_TOP1 * top1 : top3;

        int score;
        String level;
        if (composite >= TIER_EXTREME) {
            score = SCORE_EXTREME;
            level = "极高";
        } else if (composite >= TIER_HIGH) {
            score = SCORE_HIGH;
            level = "高";
        } else if (composite >= TIER_MEDIUM) {
            score = SCORE_MEDIUM;
            level = "中";
        } else if (composite >= TIER_LOW) {
            score = SCORE_LOW;
            level = "低";
        } else {
            return new RiskFactorResult(name, 0,
                    "本人账户总支出中，前三大对手方合计占" + percent(top3)
                            + "，最大单一对手方占" + percent(top1)
                            + "。日常开销会摊在超市、水电、网购等几十个收款方身上，这个比例属于分散水平，未达到关注门槛。");
        }

        String desc = "本人账户总支出中，前三大对手方合计拿走" + percent(top3)
                + "，其中最大的一个占" + percent(top1) + "。"
                + counterpartyText(statistics)
                + "日常开销会摊在超市、水电、网购等几十个收款方身上，钱不会只往两三个人那里走。"
                + "钱主要就流向这几个人，日常消费解释不了这种集中，" + severityText(level) + "。";
        return new RiskFactorResult(name, score, desc, (int) Math.round(composite * 100));
    }

    /** 点名前三对手方并说明有无双向对流；取不到就返回空串，不编造 */
    private String counterpartyText(AnalysisStatistics statistics) {
        List<AnalysisStatistics.CounterpartyBrief> top = statistics.getTopCounterparties();
        if (top == null || top.isEmpty()) return "";

        List<String> items = new ArrayList<>();
        List<String> backflows = new ArrayList<>();
        for (AnalysisStatistics.CounterpartyBrief brief : top) {
            if (brief == null || brief.getOutflow().signum() <= 0) continue;
            items.add(brief.getName() + " " + formatAmount(brief.getOutflow()) + "元（占"
                    + percent(brief.getShare() / 100.0) + "）");
            if (brief.getInflow().signum() > 0 && !brief.isInvestment()) {
                backflows.add(brief.getName() + " " + formatAmount(brief.getInflow()) + "元");
            }
        }
        if (items.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("分别是").append(String.join("、", items)).append("；");
        if (backflows.isEmpty()) {
            sb.append("这几人在同期都没有向本人转过钱，是单向流出。");
        } else {
            sb.append("其中").append(String.join("、", backflows))
                    .append("同时向本人转入过钱，属于双向对流。");
        }
        return sb.toString();
    }

    private static String percent(double ratio) {
        return String.format("%.1f%%", ratio * 100);
    }
}
