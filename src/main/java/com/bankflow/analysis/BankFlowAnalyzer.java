package com.bankflow.analysis;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 银行流水分析器接口
 * 定义分析入口（阈值、进度、结果）的统一契约。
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
     * 清理分析器内部状态，释放内存
     */
    default void clear() {
    }
}
