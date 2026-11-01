package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.risk.RiskLevel;
import com.bankflow.util.BankFlowLogger;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 资金流向追踪服务 - 编排 FundFlowAnalyzer 的调用和结果格式化
 */
public class FundFlowService {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(FundFlowService.class);

    private final FundFlowAnalyzer fundFlowAnalyzer;
    private final AnalysisResultHolder resultHolder;

    public FundFlowService(FundFlowAnalyzer fundFlowAnalyzer, AnalysisResultHolder resultHolder) {
        this.fundFlowAnalyzer = fundFlowAnalyzer;
        this.resultHolder = resultHolder;
    }

    public FundFlowAnalyzer getFundFlowAnalyzer() {
        return fundFlowAnalyzer;
    }

    public List<FundFlowAnalyzer.FundPath> getFundPaths() {
        return resultHolder.getFundPaths();
    }

    public int getHighRiskPathCount() {
        return resultHolder.getHighRiskPathCount();
    }

    public int getCriticalRiskPathCount() {
        return resultHolder.getCriticalRiskPathCount();
    }

    public int getTotalPathCount() {
        return resultHolder.getTotalPathCount();
    }

    /**
     * 直接消费强类型交易记录：无需再从 rawData 过滤与逐行解析。
     */
    public FundFlowResult analyzeFromRecords(List<TransactionRecord> records, String targetName,
                                             int depth, BigDecimal anchorThreshold) {
        if (records == null || records.isEmpty()) {
            return emptyResult();
        }
        boolean hasTarget = false;
        for (TransactionRecord r : records) {
            if (r != null && r.name != null && r.name.trim().contains(targetName)) {
                hasTarget = true;
                break;
            }
        }
        if (!hasTarget) {
            return emptyResult();
        }
        return buildResult(fundFlowAnalyzer.analyzeFullChainFromRecords(records, targetName, depth, anchorThreshold),
                targetName, depth, anchorThreshold);
    }

    private static FundFlowResult emptyResult() {
        return new FundFlowResult("", new ArrayList<>(), 0, 0, 0, new ArrayList<>());
    }

    private FundFlowResult buildResult(List<FundFlowAnalyzer.FundPath> fullChains, String targetName,
                                       int depth, BigDecimal anchorThreshold) {
        if (fullChains.isEmpty()) {
            return emptyResult();
        }

        // 分析器内部的结果列表会在下一次分析开始时被 clear()，并行计算多人时若直接持有该引用，
        // 后一个人的分析会清空/覆盖前一个人的链路，导致资金流向追踪显示成其他人员的数据。
        // 因此必须在分析器被复用前立即做一次浅拷贝（FundPath 本身每次分析都是新对象）。
        List<FundFlowAnalyzer.FundPath> chains = new ArrayList<>(fullChains);

        List<List<String>> exportData = new ArrayList<>();
        exportData.add(Arrays.asList("序号", "风险等级", "资金链", "上游金额(元)", "下游金额(元)",
                "是否循环", "上游断链原因", "下游断链原因"));

        StringBuilder result = new StringBuilder();
        result.append("【资金流向追踪（全链路）】\n");
        result.append("  目标人员：").append(targetName).append("\n");
        result.append("  追踪深度：").append(depth).append("\n");
        result.append("  锚点阈值：").append(anchorThreshold != null ? anchorThreshold.toPlainString() : "100000")
                .append(" 元\n");
        result.append("  完整资金链：").append(chains.size()).append(" 条\n");

        int highRiskPathCount = (int) chains.stream()
                .filter(p -> p.getRiskLevel() != null && p.getRiskLevel() == RiskLevel.HIGH)
                .count();
        int criticalRiskPathCount = (int) chains.stream()
                .filter(p -> p.getRiskLevel() != null && p.getRiskLevel() == RiskLevel.CRITICAL)
                .count();

        int index = 1;
        for (FundFlowAnalyzer.FundPath path : chains) {
            String riskLevel = path.getRiskLevel() != null ? path.getRiskLevel().getDescription() : "低风险";
            String isCircular = path.isCircular() ? "是" : "否";

            result.append("  - 链路").append(index).append("：")
                    .append(path.getPathDescription()).append(" [").append(riskLevel).append("]\n");

            exportData.add(Arrays.asList(
                    String.valueOf(index), riskLevel, path.getPathDescription(),
                    path.getAnchorAmount() != null ? path.getAnchorAmount().toPlainString() : "0",
                    path.getOutflowAmount() != null ? path.getOutflowAmount().toPlainString() : "0",
                    isCircular,
                    path.getUpstreamTerminationReason() != null ? path.getUpstreamTerminationReason() : "",
                    path.getDownstreamTerminationReason() != null ? path.getDownstreamTerminationReason() : ""));
            index++;
        }

        resultHolder.setFundFlowResult(exportData);
        resultHolder.setFundPaths(chains);

        return new FundFlowResult(result.toString(), exportData, chains.size(),
                highRiskPathCount, criticalRiskPathCount, chains);
    }

    // ======== 内部结果类 ========

    public static class FundFlowResult {
        private final String summary;
        private final List<List<String>> exportData;
        private final int chainCount;
        private final int highRiskPathCount;
        private final int criticalRiskPathCount;
        private final List<FundFlowAnalyzer.FundPath> fundPaths;

        public FundFlowResult(String summary, List<List<String>> exportData, int chainCount,
                              int highRiskPathCount, int criticalRiskPathCount,
                              List<FundFlowAnalyzer.FundPath> fundPaths) {
            this.summary = summary;
            this.exportData = exportData;
            this.chainCount = chainCount;
            this.highRiskPathCount = highRiskPathCount;
            this.criticalRiskPathCount = criticalRiskPathCount;
            this.fundPaths = fundPaths;
        }

        public String getSummary() { return summary; }
        public List<List<String>> getExportData() { return exportData; }
        public int getChainCount() { return chainCount; }
        public int getHighRiskPathCount() { return highRiskPathCount; }
        public int getCriticalRiskPathCount() { return criticalRiskPathCount; }
        public List<FundFlowAnalyzer.FundPath> getFundPaths() { return fundPaths; }
    }
}
