package com.bankflow.risk;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.DataSourceStatus;

import java.util.List;


/**
 * 家庭资产风险评估
 * 根据房产数和车辆数评估资产异常风险
 */
public class FamilyAssetEvaluator extends ResultDrivenEvaluator {

    public FamilyAssetEvaluator() {
        // 满分跟随权重：避免「满分硬编码 5、权重配置 6」时被放大成 6 分
        super("家庭资产",
                ConfigUtils.getRiskEvaluatorWeight(AppConfig.RISK_EVAL_FAMILY_ASSET,
                        AppConfig.RISK_EVAL_FAMILY_ASSET_DEFAULT));
    }

    @Override
    public RiskFactorResult evaluate(AnalysisStatistics statistics) {
        int propertyCount = statistics.getPropertyCount();
        int vehicleCount = statistics.getVehicleCount();

        int propertyScore = 0;
        int vehicleScore = 0;
        String desc = "";

        // 房产评分（满分3分）
        if (propertyCount >= 3) {
            propertyScore = 3;
        } else if (propertyCount >= 2) {
            propertyScore = 2;
        }

        // 车辆评分（满分3分）
        if (vehicleCount >= 2) {
            vehicleScore = 3;
        }

        // 房产 3 分 + 车辆 3 分，最高 6 分；满分随权重变化时按满分封顶
        int score = Math.min(propertyScore + vehicleScore, getMaxScore());

        if (propertyScore > 0 || vehicleScore > 0) {
            StringBuilder assets = new StringBuilder();
            if (propertyCount > 0) {
                assets.append("房产").append(propertyCount).append("套");
                List<String> locations = statistics.getPropertyLocations();
                if (locations != null && !locations.isEmpty()) {
                    List<String> shown = locations.size() > 3 ? locations.subList(0, 3) : locations;
                    assets.append("（").append(locations.size() <= propertyCount ? "坐落" : "能取到坐落的")
                            .append("：").append(String.join("、", shown));
                    if (locations.size() > 3) assets.append(" 等");
                    assets.append("）");
                }
            }
            if (vehicleCount > 0) {
                if (assets.length() > 0) {
                    assets.append("、");
                }
                assets.append("车辆").append(vehicleCount).append("辆");
            }
            String assetDesc = "名下登记" + assets + "。以上均为登记信息，"
                    + severityTextByScore(score, getMaxScore()) + "。";
            if (propertyCount == 0) {
                DataSourceStatus property = statistics.getDataSourceStatuses().get("property");
                if (property == null || !property.isJudgable()) {
                    assetDesc = assetDesc.replace("。以上均为登记信息，", "；房产数据未采集，套数无法判断。以上均为登记信息，");
                }
            }
            return new RiskFactorResult(name, score, assetDesc, propertyCount + vehicleCount);
        }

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
        }

        return new RiskFactorResult(name, score, desc, propertyCount + vehicleCount);
    }
}
