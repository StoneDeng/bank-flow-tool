package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


/**
 * 关系网络风险评估
 * 基础分按关联人数，加分项为高可疑度关联人和亲密交易
 */
public class RelationshipResultEvaluator extends ResultDrivenEvaluator {

    // 关联人数阈值
    private static final int COUNT_MASSIVE = 30;
    private static final int COUNT_MANY = 15;
    private static final int COUNT_SOME = 8;

    // 加分上限
    private static final int SUSPICION_BONUS_MAX = 2;
    private static final int INTIMATE_BONUS_MAX = 2;

    public RelationshipResultEvaluator() {
        super("关系网络", 9,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_RELATIONSHIP,
                        AppConfig.RISK_EVAL_RELATIONSHIP_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int count = statistics.getRelationshipCount();
        int highSuspicionCount = statistics.getHighSuspicionCount();
        int intimateRelationCount = statistics.getIntimateRelationCount();

        int score = 0;
        String desc = "";

        if (count > 0) {
            if (count >= COUNT_MASSIVE) {
                score = 5;
                desc = "发现大量关联人（" + count + "人），资金往来复杂";
            } else if (count >= COUNT_MANY) {
                score = 3;
                desc = "发现较多关联人（" + count + "人）";
            } else if (count >= COUNT_SOME) {
                score = 1;
                desc = "发现一定数量关联人（" + count + "人）";
            }

            // 高可疑度关联人加分
            if (highSuspicionCount > 0) {
                int suspicionBonus = Math.min(highSuspicionCount, SUSPICION_BONUS_MAX);
                score += suspicionBonus;
                if (desc.isEmpty()) {
                    desc = "发现" + highSuspicionCount + "个高可疑度关联人";
                } else {
                    desc += "，其中" + highSuspicionCount + "个高可疑度";
                }
            }

            // 亲密交易关联人加分
            if (intimateRelationCount > 0) {
                int intimateBonus = Math.min(intimateRelationCount, INTIMATE_BONUS_MAX);
                score += intimateBonus;
                if (desc.isEmpty()) {
                    desc = "发现" + intimateRelationCount + "个亲密交易关联人";
                } else {
                    desc += "，" + intimateRelationCount + "个亲密交易";
                }
            }
        } else {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现关联人");
        }

        score = Math.min(score, 9);

        return new RiskFactorResult(name, score, desc, count);
    }
}
