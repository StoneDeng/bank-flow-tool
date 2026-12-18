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
     * 清理分析器内部状态，释放内存
     */
    default void clear() {
    }
}