package com.bankflow.ui.task;

import com.bankflow.annotation.AnnotationRecord;
import com.bankflow.annotation.AnnotationService;
import com.bankflow.io.ExcelReaderImpl;
import com.bankflow.io.ExcelWriterImpl;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataDeduplicator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 报告生成任务 - 读取全列数据、附加核查标注、生成Excel
 * 从 AnalysisController.generateReportManual 的 doInBackground 提取
 */
public class ReportGenerationTask {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(ReportGenerationTask.class);

    private final TaskContext ctx;
    private final String savePath;
    private final List<List<String>> lastFinalData;
    private final List<String> allInputPaths;
    private final String lastInputPath;

    public ReportGenerationTask(TaskContext ctx, String savePath,
                                 List<List<String>> lastFinalData,
                                 List<String> allInputPaths,
                                 String lastInputPath) {
        this.ctx = ctx;
        this.savePath = savePath;
        this.lastFinalData = lastFinalData;
        this.allInputPaths = allInputPaths;
        this.lastInputPath = lastInputPath;
    }

    /**
     * 执行报告生成（原 doInBackground 逻辑）
     * @return true 表示生成成功
     */
    public boolean execute() throws Exception {
        ExcelReaderImpl excelReader = ctx.excelReader;
        ExcelWriterImpl excelWriter = ctx.excelWriter;
        DataDeduplicator dataDeduplicator = ctx.dataDeduplicator;

        // 优先使用全列数据（保留源Excel所有列），回退到target.headers数据
        List<List<String>> exportData = null;

        List<String> pathsToRead = (allInputPaths != null && !allInputPaths.isEmpty())
                ? allInputPaths
                : (lastInputPath != null ? Collections.singletonList(lastInputPath) : null);

        if (pathsToRead != null && !pathsToRead.isEmpty()) {
            try {
                ctx.view.updateProgress(5, "正在读取全列数据...");
                List<List<String>> mergedFullData = null;

                for (String path : pathsToRead) {
                    List<List<String>> pathData = excelReader.readAllColumns(path);

                    if (pathData != null && pathData.size() > 1) {
                        if (mergedFullData == null) {
                            mergedFullData = new ArrayList<>(pathData);
                        } else {
                            for (int i = 1; i < pathData.size(); i++) {
                                mergedFullData.add(pathData.get(i));
                            }
                        }
                    }
                }

                if (mergedFullData != null && mergedFullData.size() > 1) {
                    ctx.view.updateProgress(8, "正在全列数据去重...");
                    exportData = dataDeduplicator.deduplicate(mergedFullData);
                }
            } catch (Exception e) {
                // 全列读取失败，回退到配置列数据（不静默：写日志 + UI 提示）
                log.warn("[ReportGen] 全列读取失败：" + e.getMessage() + "，降级为配置列导出", e);
                ctx.view.appendLog("全列数据读取失败（" + e.getMessage() + "），已降级为配置列导出\n");
            }
        }

        // 回退：使用 target.headers 数据
        if (exportData == null && lastFinalData != null) {
            // lastFinalData 可能与调用方共享，必须复制后再追加标注列，否则二次生成报告会重复加列
            exportData = copyRows(lastFinalData);
        }

        if (exportData != null) {
            // 附加核查标注两列（核查状态/批注），按行指纹匹配
            attachAnnotationColumns(exportData);
            ctx.view.updateProgress(10, "正在生成Excel文件...");
            excelWriter.writeReportExcel(savePath, exportData);
            return true;
        }
        return false;
    }

    /** 逐行复制数据，避免就地修改共享的 finalData */
    private static List<List<String>> copyRows(List<List<String>> data) {
        List<List<String>> copy = new ArrayList<>(data.size());
        for (List<String> row : data) {
            copy.add(row != null ? new ArrayList<>(row) : null);
        }
        return copy;
    }

    /**
     * 为导出数据附加「核查状态」「批注」两列
     * @return 匹配到的标注条数
     */
    private int attachAnnotationColumns(List<List<String>> exportData) {
        if (exportData == null || exportData.isEmpty()) {
            return 0;
        }
        List<String> headerRow = exportData.get(0);
        headerRow.add("核查状态");
        headerRow.add("批注");
        int count = 0;
        for (int i = 1; i < exportData.size(); i++) {
            List<String> row = exportData.get(i);
            String fp = AnnotationService.fingerprint(headerRow, row);
            AnnotationRecord record = (fp != null) ? AnnotationService.get(fp) : null;
            if (record != null && record.getStatus() != null) {
                row.add(AnnotationService.statusLabel(record.getStatus()));
                row.add(record.getNote() != null ? record.getNote() : "");
                count++;
            } else {
                row.add("");
                row.add("");
            }
        }
        return count;
    }
}
