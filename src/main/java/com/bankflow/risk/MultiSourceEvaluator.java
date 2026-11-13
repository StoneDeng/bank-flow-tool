package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


/**
 * 多源关联风险评估
 * 根据碰撞链条数和多源证据总数评估跨数据源关联风险
 */
public class MultiSourceEvaluator extends ResultDrivenEvaluator {

    public MultiSourceEvaluator() {
        super("多源关联", 7,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_MULTI_SOURCE,
                        AppConfig.RISK_EVAL_MULTI_SOURCE_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int collisionChainCount = statistics.getCollisionChainCount();
        int evidenceCount = statistics.getMultiSourceEvidenceCount();

        int score = 0;
        String desc = "";

        // 碰撞链条评分（满分4分）
        if (collisionChainCount >= 3) {
            score += 4;
            desc = "发现多条碰撞链条（" + collisionChainCount + "条），跨主体资金关联密切";
        } else if (collisionChainCount >= 1) {
            score += 2;
            desc = "发现碰撞链条（" + collisionChainCount + "条），存在跨主体资金关联";
        }

        // 多源证据总数评分（满分3分）
        if (evidenceCount >= 10) {
            score += 3;
            if (!desc.isEmpty()) desc += "，";
            desc += "多源关联证据" + evidenceCount + "条";
        } else if (evidenceCount >= 3) {
            score += 1;
            if (!desc.isEmpty()) desc += "，";
            desc += "多源关联证据" + evidenceCount + "条";
        }

        score = Math.min(score, 7);

        if (desc.isEmpty()) {
            desc = noHitDescription(statistics, "multi_source", "多源数据", "未发现多源关联");
        }

        return new RiskFactorResult(name, score, desc, collisionChainCount);
    }
}
