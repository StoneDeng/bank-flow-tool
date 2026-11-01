package com.bankflow.analysis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.util.BankFlowLogger;

/**
 * 分析结果缓存 - 存储各分析器的输出结果
 * 从 AnalysisService 中抽取，统一管理所有分析结果的存取和清理。
 */
public class AnalysisResultHolder {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AnalysisResultHolder.class);

    private List<List<String>> fundFlowResult;
    private List<List<String>> relationshipResult;
    private List<List<String>> anomalyResult;
    private List<List<String>> incomeSourceSheet;
    private List<List<String>> expenseSheet;
    private List<List<String>> incomeExpenseCombinedSheet;
    private Map<String, BigDecimal> incomeSourceMap;
    private Map<String, BigDecimal> expenseMap;
    private Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
    private Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap;
    private List<FundFlowAnalyzer.FundPath> fundPaths;

    // ======== 资金流向 ========

    public List<List<String>> getFundFlowResult() {
        return fundFlowResult != null ? fundFlowResult : new ArrayList<>();
    }

    public void setFundFlowResult(List<List<String>> fundFlowResult) {
        this.fundFlowResult = fundFlowResult;
    }

    public List<FundFlowAnalyzer.FundPath> getFundPaths() {
        return fundPaths != null ? fundPaths : new ArrayList<>();
    }

    public void setFundPaths(List<FundFlowAnalyzer.FundPath> fundPaths) {
        this.fundPaths = fundPaths;
    }

    // ======== 关联人分析 ========

    public List<List<String>> getRelationshipResult() {
        return relationshipResult != null ? relationshipResult : new ArrayList<>();
    }

    public void setRelationshipResult(List<List<String>> relationshipResult) {
        this.relationshipResult = relationshipResult;
    }

    // ======== 异常交易检测 ========

    public List<List<String>> getAnomalyResult() {
        return anomalyResult != null ? anomalyResult : new ArrayList<>();
    }

    public void setAnomalyResult(List<List<String>> anomalyResult) {
        this.anomalyResult = anomalyResult;
    }

    // ======== 收支分析 ========

    public List<List<String>> getIncomeSourceSheet() {
        return incomeSourceSheet != null ? incomeSourceSheet : new ArrayList<>();
    }

    public void setIncomeSourceSheet(List<List<String>> incomeSourceSheet) {
        this.incomeSourceSheet = incomeSourceSheet;
    }

    public List<List<String>> getExpenseSheet() {
        return expenseSheet != null ? expenseSheet : new ArrayList<>();
    }

    public void setExpenseSheet(List<List<String>> expenseSheet) {
        this.expenseSheet = expenseSheet;
    }

    public List<List<String>> getIncomeExpenseCombinedSheet() {
        return incomeExpenseCombinedSheet;
    }

    public void setIncomeExpenseCombinedSheet(List<List<String>> incomeExpenseCombinedSheet) {
        this.incomeExpenseCombinedSheet = incomeExpenseCombinedSheet;
    }

    public Map<String, BigDecimal> getIncomeSourceMap() {
        return incomeSourceMap;
    }

    public void setIncomeSourceMap(Map<String, BigDecimal> incomeSourceMap) {
        this.incomeSourceMap = incomeSourceMap;
    }

    public Map<String, BigDecimal> getExpenseMap() {
        return expenseMap;
    }

    public void setExpenseMap(Map<String, BigDecimal> expenseMap) {
        this.expenseMap = expenseMap;
    }

    public Map<String, IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() {
        return incomeStatsMap;
    }

    public void setIncomeStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap) {
        this.incomeStatsMap = incomeStatsMap;
    }

    public Map<String, IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() {
        return expenseStatsMap;
    }

    public void setExpenseStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap) {
        this.expenseStatsMap = expenseStatsMap;
    }

    // ======== 路径统计 ========

    public int getHighRiskPathCount() {
        return countPathsByRiskLevel("高风险");
    }

    public int getCriticalRiskPathCount() {
        return countPathsByRiskLevel("严重风险");
    }

    public int getTotalPathCount() {
        if (fundFlowResult == null || fundFlowResult.size() <= 1) return 0;
        return fundFlowResult.size() - 1;
    }

    /**
     * 按风险等级统计资金路径数量
     */
    private int countPathsByRiskLevel(String riskLevel) {
        if (fundFlowResult == null || fundFlowResult.size() <= 1) return 0;
        int count = 0;
        for (int i = 1; i < fundFlowResult.size(); i++) {
            List<String> row = fundFlowResult.get(i);
            if (row.size() > 4 && riskLevel.equals(row.get(4))) count++;
        }
        return count;
    }

    // ======== 清理 ========

    public void clear() {
        fundFlowResult = null;
        relationshipResult = null;
        anomalyResult = null;
        incomeSourceSheet = null;
        expenseSheet = null;
        incomeExpenseCombinedSheet = null;
        incomeSourceMap = null;
        expenseMap = null;
        incomeStatsMap = null;
        expenseStatsMap = null;
        fundPaths = null;
        logger.info("分析结果缓存已清除");
    }
}
