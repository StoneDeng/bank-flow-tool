package com.bankflow.ui.task;

import com.bankflow.io.DataLoaderService;
import com.bankflow.io.DataPreprocessingPipeline;
import com.bankflow.io.ExcelReaderImpl;
import com.bankflow.io.ExcelWriterImpl;
import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.ui.AnalysisController;
import com.bankflow.ui.AnalysisView;
import com.bankflow.util.DataDeduplicator;
import com.bankflow.analysis.RiskMapBuilder;
import com.bankflow.analysis.MultiSourceIntegrationService;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * 异步任务共享上下文 - 聚合 Task 所需的依赖
 * 由 AnalysisController 创建并传递给各 Task
 */
public class TaskContext {

    public final AnalysisView view;
    public final AnalysisResultStore resultStore;
    public final DataLoaderService dataLoaderService;
    public final ExcelReaderImpl excelReader;
    public final ExcelWriterImpl excelWriter;
    public final DataDeduplicator dataDeduplicator;
    public final DataPreprocessingPipeline preprocessingPipeline;
    public final MultiSourceIntegrationService multiSourceService;
    public final RiskMapBuilder riskMapBuilder;

    private final AnalysisController controller;

    public TaskContext(AnalysisController controller,
                       AnalysisView view,
                       AnalysisResultStore resultStore,
                       DataLoaderService dataLoaderService,
                       ExcelReaderImpl excelReader,
                       ExcelWriterImpl excelWriter,
                       DataDeduplicator dataDeduplicator,
                       DataPreprocessingPipeline preprocessingPipeline,
                       MultiSourceIntegrationService multiSourceService,
                       RiskMapBuilder riskMapBuilder) {
        this.controller = controller;
        this.view = view;
        this.resultStore = resultStore;
        this.dataLoaderService = dataLoaderService;
        this.excelReader = excelReader;
        this.excelWriter = excelWriter;
        this.dataDeduplicator = dataDeduplicator;
        this.preprocessingPipeline = preprocessingPipeline;
        this.multiSourceService = multiSourceService;
        this.riskMapBuilder = riskMapBuilder;
    }

    /** 是否已取消（委托 Controller 的 volatile 标志） */
    public boolean isCancelled() {
        return controller.isCancelled();
    }

    /** 获取案件根目录 */
    public File getCaseDir() {
        return controller.getCaseDir();
    }

    /** 获取生效的案件目录列表 */
    public List<File> getEffectiveCaseDirs() {
        return controller.getEffectiveCaseDirs();
    }
}
