package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.DataSourceStatus;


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
            DataSourceStatus property = statistics.getDataSourceStatuses().get("property");
            DataSourceStatus vehicle = statistics.getDataSourceStatuses().get("vehicle");
            boolean propertyJudgable = property != null && property.isJudgable();
            boolean vehicleJudgable = vehicle != null && vehicle.isJudgable();
            if (property == null || vehicle == null) {
                desc = "房产/车辆数据未采集，无法判断";
            } else if (property.getState() == DataSourceStatus.State.PARSE_FAILED
                    || vehicle.getState() == DataSourceStatus.State.PARSE_FAILED) {
                desc = "房产/车辆数据解析失败，无法判断";
            } else if (!propertyJudgable && !vehicleJudgable) {
                desc = "房产/车辆数据未采集，无法判断";
            } else {
                desc = "已采集房产/车辆数据，无登记记录";
            }
        } else if (propertyCount == 0) {
            DataSourceStatus property = statistics.getDataSourceStatuses().get("property");
            if (property == null || !property.isJudgable()) {
                desc += "（房产数据未采集，套数无法判断）";
            }
        }

        return new RiskFactorResult(name, score, desc, propertyCount + vehicleCount);
    }
}
