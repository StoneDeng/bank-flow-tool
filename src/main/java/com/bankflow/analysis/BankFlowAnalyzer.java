package com.bankflow.analysis;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 银行流水分析器接口
 * 定义所有分析器必须实现的核心方法
 */
public interface BankFlowAnalyzer {

    /**
     * 设置大额交易筛选阈值
     * @param amountThreshold 阈值金额
     */
    void setAmountThreshold(double amountThreshold);

    /**
     * 设置进度更新器
     * @param updater 进度更新回调函数
     */
    void setProgressUpdater(BiConsumer<Integer, String> updater);

    /**
     * 执行分析（带进度追踪）
     * @param mergedData 合并后的流水数据
     */
    void analyzeWithProgress(List<List<String>> mergedData);

    /**
     * 获取分析结果
     * @return 分析结果映射
     */
    Map<String, Object> getAnalysisResult();

    /**
     * 获取存取现分析结果
     * @return 存取现分析映射
     */
    Map<String, Object> getDepositWithdrawalAnalysis();

    /**
     * 设置资金流向分析结果
     * @param fundFlowResult 资金流向结果
     */
    void setFundFlowResult(List<List<String>> fundFlowResult);

    /**
     * 获取资金流向分析结果
     * @return 资金流向结果
     */
    List<List<String>> getFundFlowResult();
    
    /**
     * 获取资金流向路径对象列表
     * @return 资金流向路径对象列表
     */
    List<FundFlowAnalyzer.FundPath> getFundPaths();
    
    /**
     * 设置关联人分析结果
     * @param relationshipResult 关联人分析结果
     */
    void setRelationshipResult(List<List<String>> relationshipResult);

    /**
     * 获取关联人分析结果
     * @return 关联人分析结果
     */
    List<List<String>> getRelationshipResult();

    /**
     * 设置异常检测结果
     * @param anomalyResult 异常检测结果
     */
    void setAnomalyResult(List<List<String>> anomalyResult);

    /**
     * 获取异常检测结果
     * @return 异常检测结果
     */
    List<List<String>> getAnomalyResult();

    /**
     * 获取去重前原始交易笔数（用于风险评估占比分母）
     * 实现类应覆盖此方法返回真实值；默认返回 -1 表示未知，调用方应回退使用去重后数据
     * @return 原始交易笔数，-1 表示未知
     */
    default long getOriginalTotalTransactionCount() {
        return -1;
    }

    /**
     * 获取去重前原始交易总金额（用于风险评估占比分母）
     * 实现类应覆盖此方法返回真实值；默认返回 null 表示未知，调用方应回退使用去重后数据
     * @return 原始交易总金额，null 表示未知
     */
    default java.math.BigDecimal getOriginalTotalTransactionAmount() {
        return null;
    }


    /**
     * 获取收入来源分析结果
     * @return 收入来源分析结果
     */
    List<List<String>> getIncomeSourceSheet();

    /**
     * 获取支出分析结果
     * @return 支出分析结果
     */
    List<List<String>> getExpenseSheet();

    /**
     * 获取合并的收支分析结果
     * @return 合并的收支分析结果
     */
    List<List<String>> getIncomeExpenseCombinedSheet();

    /**
     * 设置收支分析结果
     * @param incomeSourceMap 收入来源映射
     * @param expenseMap 支出映射
     */
    void setIncomeExpenseResult(Map<String, BigDecimal> incomeSourceMap, Map<String, BigDecimal> expenseMap);
    
    /**
     * 清理分析器内部状态，释放内存
     */
    default void clear() {
    }
}