package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 关联人分析服务 - 编排 RelationshipAnalyzer 的调用和结果格式化
 */
public class RelationshipService {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(RelationshipService.class);

    private final RelationshipAnalyzer relationshipAnalyzer;
    private final AnalysisResultHolder resultHolder;

    public RelationshipService(RelationshipAnalyzer relationshipAnalyzer, AnalysisResultHolder resultHolder) {
        this.relationshipAnalyzer = relationshipAnalyzer;
        this.resultHolder = resultHolder;
    }

    /**
     * 直接消费强类型交易记录：无需再从 rawData 过滤与逐行解析。
     */
    public RelationshipResult analyzeFromRecords(List<TransactionRecord> records, String targetName) {
        List<TransactionRecord> targetRelated = DataFilterUtil.filterTargetRelatedRecords(records, targetName);
        return analyzeFromPreFilteredRecords(targetRelated, targetName);
    }

    /**
     * 消费预过滤好的 targetRelatedRecords（自转账只保留"出"腿）。
     * 用于 FullAnalysisTask 批量预过滤后直接调用，省掉每人扫一遍全量。
     */
    public RelationshipResult analyzeFromPreFilteredRecords(List<TransactionRecord> targetRelated, String targetName) {
        if (targetRelated == null || targetRelated.isEmpty()) {
            return emptyResult();
        }
        return buildResult(relationshipAnalyzer.identifyRelationshipsFromRecords(targetRelated, targetName), targetName);
    }

    private static RelationshipResult emptyResult() {
        return new RelationshipResult("", new ArrayList<>(), 0, new ArrayList<>());
    }

    private RelationshipResult buildResult(List<RelationshipAnalyzer.Relationship> relList, String targetName) {
        if (relList.isEmpty()) {
            return emptyResult();
        }

        List<List<String>> exportData = new ArrayList<>();
        exportData.add(Arrays.asList("序号", "关联人姓名", "关系类型", "核心类型", "交易笔数",
                "交易金额(元)", "收入(元)", "支出(元)", "轧差(元)", "资金流向", "可疑度"));

        StringBuilder result = new StringBuilder();
        result.append("【关联人分析】\n");
        result.append("  目标人员：").append(targetName).append("\n");
        result.append("  发现关联人：").append(relList.size()).append(" 人\n");

        int index = 1;
        for (RelationshipAnalyzer.Relationship rel : relList) {
            String name = rel.getName();
            String relationshipType = rel.getRelationshipType();
            String coreType = rel.getCoreType() != null ? rel.getCoreType() : "普通节点";
            int transactionCount = rel.getTransactionCount();
            String totalAmount = rel.getTotalAmount().toPlainString();
            String incomeAmount = rel.getIncomeAmount() != null ? rel.getIncomeAmount().abs().toPlainString() : "0";
            String expenseAmount = rel.getExpenseAmount() != null ? rel.getExpenseAmount().abs().toPlainString() : "0";
            String netFlow = rel.getNetFlow() != null ? rel.getNetFlow().toPlainString() : "0";
            String flowDirection = rel.getFlowDirection() != null ? rel.getFlowDirection() : "平衡";
            String suspicionLevel = rel.getSuspicionLevel() != null ? rel.getSuspicionLevel() : "低";

            result.append("  - ").append(name)
                    .append("（").append(relationshipType).append("）：")
                    .append(transactionCount).append("笔 | 合计")
                    .append(totalAmount).append("元 | 收入")
                    .append(incomeAmount).append("元 | 支出")
                    .append(expenseAmount).append("元 | 轧差")
                    .append(netFlow).append("元 | ")
                    .append(flowDirection).append(" | 可疑度")
                    .append(suspicionLevel).append("\n");

            exportData.add(Arrays.asList(
                    String.valueOf(index), name, relationshipType, coreType,
                    String.valueOf(transactionCount), totalAmount,
                    incomeAmount, expenseAmount, netFlow, flowDirection,
                    suspicionLevel));
            index++;
        }

        resultHolder.setRelationshipResult(exportData);

        return new RelationshipResult(result.toString(), exportData, relList.size(), relList);
    }

    // ======== 内部结果类 ========

    public static class RelationshipResult {
        private final String summary;
        private final List<List<String>> exportData;
        private final int count;
        private final List<RelationshipAnalyzer.Relationship> relationships;

        public RelationshipResult(String summary, List<List<String>> exportData, int count,
                                  List<RelationshipAnalyzer.Relationship> relationships) {
            this.summary = summary;
            this.exportData = exportData;
            this.count = count;
            this.relationships = relationships;
        }

        public String getSummary() { return summary; }
        public List<List<String>> getExportData() { return exportData; }
        public int getCount() { return count; }
        public List<RelationshipAnalyzer.Relationship> getRelationships() { return relationships; }
    }
}
