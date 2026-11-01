package com.bankflow.analysis;

import java.util.List;

/**
 * 分析器统一接口
 * 所有分析器必须实现此接口
 */
public interface Analyzer {
    
    /**
     * 获取分析器名称
     * @return 分析器名称
     */
    String getName();
    
    /**
     * 执行分析
     * @param data 原始数据（不含表头）
     * @param context 分析上下文（包含目标人员、阈值等参数）
     * @return 分析结果
     */
    AnalysisResult analyze(List<List<String>> data, AnalysisContext context);
    
    /**
     * 获取分析结果（用于导出Excel）
     * @return Excel格式的数据（含表头）
     */
    List<List<String>> getExportData();
    
    /**
     * 清理分析器内部状态，释放内存
     */
    default void clear() {
    }
}