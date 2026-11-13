package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


public class FundFlowResultEvaluator extends ResultDrivenEvaluator {

    // 极高风险路径数阈值
    private static final int CRITICAL_MASSIVE = 7;  // 大量
    private static final int CRITICAL_MANY = 4;     // 多条

    // 高风险路径数阈值
    private static final int HIGH_MASSIVE = 15;     // 较多
    private static final int HIGH_MANY = 8;         // 少量

    public FundFlowResultEvaluator() {
        super("资金流向追踪", 12,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FUND_FLOW,
                        AppConfig.RISK_EVAL_FUND_FLOW_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int highRiskCount = statistics.getHighRiskPathCount();
        int criticalRiskCount = statistics.getCriticalRiskPathCount();

        int score = 0;
        String desc = "";

        if (criticalRiskCount > 0) {
            if (criticalRiskCount >= CRITICAL_MASSIVE) {
                score = 8;
                desc = "发现大量极高风险资金流向路径（" + criticalRiskCount + "条）";
            } else if (criticalRiskCount >= CRITICAL_MANY) {
                score = 5;
                desc = "发现多条极高风险资金流向路径（" + criticalRiskCount + "条）";
            } else {
                score = 2;
                desc = "发现极高风险资金流向路径（" + criticalRiskCount + "条）";
            }
        }

        if (highRiskCount > 0) {
            if (highRiskCount >= HIGH_MASSIVE) {
                score += 4;
                if (desc.isEmpty()) {
                    desc = "发现较多高风险资金路径（" + highRiskCount + "条）";
                } else {
                    desc += "，高风险路径" + highRiskCount + "条";
                }
            } else if (highRiskCount >= HIGH_MANY) {
                score += 2;
                if (desc.isEmpty()) {
                    desc = "发现少量高风险资金路径（" + highRiskCount + "条）";
                } else {
                    desc += "，高风险路径" + highRiskCount + "条";
                }
            }
        }

        score = Math.min(score, 12);

        if (desc.isEmpty()) {
            desc = noHitDescription(statistics, "bank_flow", "银行流水", "未发现高风险资金流向");
        }

        return new RiskFactorResult(name, score, desc, highRiskCount + criticalRiskCount);
    }
}
