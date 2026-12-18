package com.bankflow.ui;

import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.analysis.result.AnalysisResultStore;

import java.util.Set;

public interface AnalysisView {
    
    void updateProgress(int progress, String message);

    /** 不确定模式：耗时不可预估的阶段进度条来回滚动（读取大文件时避免看起来卡死） */
    void setProgressIndeterminate(boolean indeterminate);

    void appendLog(String message);
    
    void setStartButtonEnabled(boolean enabled);
    
    void setGenerateReportEnabled(boolean enabled);
    
    void setLoadNameButtonEnabled(boolean enabled);

    void setAppendFlowButtonEnabled(boolean enabled);

    /** 人事档案上传按钮开关：加载/分析进行中置灰，分析完成后启用 */
    void setResumeUploadEnabled(boolean enabled);
    
    void setStatusText(String text);
    
    void setVisualizationData(AnalysisResultStore store);
    
    void setAnalysisController(AnalysisController controller);
    
    void updateNameList(Set<String> uniqueNames);

    /** 分析完成后仅推送全局碰撞数据，不需要选中具体人员 */
    void updateCollisionResult(CollisionResult result);

    /** 分析完成后推送全局碰撞数据，同时传入原始流水数据用于深度分析 */
    void updateCollisionResult(CollisionResult result, java.util.List<java.util.List<String>> rawData, java.util.List<String> headers,
                               java.util.List<com.bankflow.model.TransactionRecord> transactions);

    /** 全量分析完成后预加载汇总流水数据（无需等待用户点击具体人员） */
    void updateSummaryFlowData(java.util.List<java.util.List<String>> rawData, java.util.List<String> headers,
                               java.util.List<com.bankflow.model.TransactionRecord> transactions);

    /** 更新汇总流水的异常交易行风险等级Map（行号→最高风险等级），用于汇总流水高亮 */
    void updateAnomalyRiskMap(java.util.Map<Integer, String> anomalyRowRiskMap);
}