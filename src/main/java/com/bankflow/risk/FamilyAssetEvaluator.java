package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;


/**
 * 家庭资产风险评估
 * 根据房产数和车辆数评估资产异常风险
 */
public class FamilyAssetEvaluator extends ResultDrivenEvaluator {

    public FamilyAssetEvaluator() {
        super("家庭资产", 6,
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FAMILY_ASSET,
                        AppConfig.RISK_EVAL_FAMILY_ASSET_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int propertyCount = statistics.getPropertyCount();
        int vehicleCount = statistics.getVehicleCount();

        int score = 0;
        String desc = "";

        // 房产评分（满分3分）
        if (propertyCount >= 3) {
            score += 3;
            desc = "名下房产" + propertyCount + "套";
        } else if (propertyCount >= 2) {
            score += 2;
            desc = "名下房产" + propertyCount + "套";
        }

        // 车辆评分（满分3分）
        if (vehicleCount >= 2) {
            score += 3;
            if (!desc.isEmpty()) desc += "，";
            desc += "名下车辆" + vehicleCount + "辆";
        }

        score = Math.min(score, 6);

        if (desc.isEmpty()) {
            desc = "未发现房产或车辆资产";
        }

        return new RiskFactorResult(name, score, desc, propertyCount + vehicleCount);
    }
}
