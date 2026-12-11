package com.bankflow.ui.task;

import com.bankflow.annotation.AnnotationRecord;
import com.bankflow.annotation.AnnotationService;
import com.bankflow.io.ExcelWriterImpl;
import com.bankflow.util.BankFlowLogger;

import java.util.ArrayList;
import java.util.List;

/**
 * 报告生成任务 - 直接用内存中已去重的汇总流水写出 Excel（附加核查标注两列）。
 * 不重读原始文件、不做二次去重。
 * <p>若提供了当前表格视图的可见行映射，则只导出视图筛选/排序后的行，行序与界面一致；
 * 映射为 null 时按整表原始顺序导出（无筛选、无排序的场景）。</p>
 */
public class ReportGenerationTask {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(ReportGenerationTask.class);

    private static final String COL_ANNOTATION_STATUS = "核查状态";
    private static final String COL_ANNOTATION_NOTE = "批注";

    private final TaskContext ctx;
    private final String savePath;
    /** 仅在 store 中没有去重数据时兜底使用（配置列数据） */
    private final List<List<String>> lastFinalData;
    /**
     * 当前表格视图可见行对应的模型行号（按视图顺序，0 基）；
     * null 表示无筛选、无排序的整表恒等顺序。
     */
    private final int[] visibleModelRows;

    public ReportGenerationTask(TaskContext ctx, String savePath,
                                 List<List<String>> lastFinalData,
                                 int[] visibleModelRows) {
        this.ctx = ctx;
        this.savePath = savePath;
        this.lastFinalData = lastFinalData;
        this.visibleModelRows = visibleModelRows;
    }

    /**
     * 执行报告生成：以 AnalysisResultStore 的去重数据为唯一数据源，逐行流式写出。
     * @return true 表示生成成功
     */
    public boolean execute() throws Exception {
        List<List<String>> source = ctx.resultStore.getDeduplicatedData();
        if (source == null || source.isEmpty()) {
            source = lastFinalData;
        }
        if (source == null || source.isEmpty()) {
            log.warn("[ReportGen] 无可用导出数据（store 去重数据与回退数据均为空）");
            ctx.view.appendLog("导出失败：内存中没有可导出的流水数据\n");
            return false;
        }

        List<String> sourceHeader = source.get(0);
        if (sourceHeader == null || sourceHeader.isEmpty()) {
            log.warn("[ReportGen] 表头为空，无法导出");
            ctx.view.appendLog("导出失败：流水表头为空\n");
            return false;
        }

        final List<List<String>> exportSource = source;
        final int[] viewMapping = visibleModelRows;
        int headerSize = sourceHeader.size();
        int dataRowCount = resolveDataRowCount(exportSource, viewMapping);
        int rowCount = dataRowCount + 1;

        // 列数校验：不一致时如实报出（按原样写出，不静默截断）
        int mismatchRows = countColumnMismatch(exportSource, headerSize, viewMapping);
        if (mismatchRows > 0) {
            String msg = "导出列数校验：表头 " + headerSize + " 列，有 " + mismatchRows
                    + " 行与表头列数不一致（按原样写出，未截断）";
            log.warn("[ReportGen] " + msg);
            ctx.view.appendLog(msg + "\n");
        }
        log.info("[ReportGen] 开始导出：数据行=" + dataRowCount
                + "（" + (viewMapping == null ? "整表" : "当前视图可见") + "）"
                + "，表头列数=" + headerSize + "，导出列数=" + (headerSize + 2));

        // 表头副本 + 两列标注；不改动内存中的源表头与源行
        List<String> exportHeader = new ArrayList<>(headerSize + 2);
        exportHeader.addAll(sourceHeader);
        exportHeader.add(COL_ANNOTATION_STATUS);
        exportHeader.add(COL_ANNOTATION_NOTE);

        // 指纹列索引按表头引用缓存一次，避免逐行重复匹配列名
        int[] fingerprintIndices = AnnotationService.snapshotFingerprintColumnIndices(sourceHeader);

        ctx.view.updateProgress(10, "正在生成Excel文件...");
        ctx.excelWriter.writeReportExcel(savePath, rowCount,
                rowIndex -> buildExportRow(exportSource,
                        resolveSourceRowIndex(rowIndex, viewMapping),
                        exportHeader, headerSize, fingerprintIndices),
                ctx.view::updateProgress);
        return true;
    }

    /** 导出数据行数（不含表头）：有视图映射时取可见行数，否则取整表数据行数 */
    private static int resolveDataRowCount(List<List<String>> source, int[] viewMapping) {
        return viewMapping != null ? viewMapping.length : Math.max(0, source.size() - 1);
    }

    /**
     * 导出序号 → 源数据行号（source 的索引，0 为表头）。
     * 有视图映射时按视图顺序取模型行，再 +1 对应到 source 数据行；null 时恒等。
     */
    private static int resolveSourceRowIndex(int exportRowIndex, int[] viewMapping) {
        if (exportRowIndex <= 0) return 0;
        return viewMapping != null ? viewMapping[exportRowIndex - 1] + 1 : exportRowIndex;
    }

    /** 统计与表头列数不一致的行数（不含表头；有视图映射时只统计可见行） */
    private static int countColumnMismatch(List<List<String>> source, int headerSize,
                                           int[] viewMapping) {
        int mismatched = 0;
        if (viewMapping != null) {
            for (int modelRow : viewMapping) {
                List<String> row = source.get(modelRow + 1);
                if (row == null || row.size() != headerSize) {
                    mismatched++;
                }
            }
            return mismatched;
        }
        for (int i = 1; i < source.size(); i++) {
            List<String> row = source.get(i);
            if (row == null || row.size() != headerSize) {
                mismatched++;
            }
        }
        return mismatched;
    }

    /**
     * 临时拼出一行导出数据：源行副本 + 核查状态 + 批注。
     * 列数不足时补空以对齐表头；返回的是新 list，不会写回内存中的去重数据。
     */
    private static List<String> buildExportRow(List<List<String>> source, int rowIndex,
                                               List<String> exportHeader, int headerSize,
                                               int[] fingerprintIndices) {
        if (rowIndex == 0) {
            return exportHeader;
        }
        List<String> sourceRow = source.get(rowIndex);
        List<String> row = new ArrayList<>(exportHeader.size());
        if (sourceRow != null) {
            row.addAll(sourceRow);
        }
        for (int i = row.size(); i < headerSize; i++) {
            row.add("");
        }

        String fp = AnnotationService.fingerprintWithIndices(sourceRow, fingerprintIndices);
        AnnotationRecord record = (fp != null) ? AnnotationService.get(fp) : null;
        if (record != null && record.getStatus() != null) {
            row.add(AnnotationService.statusLabel(record.getStatus()));
        } else {
            row.add("");
        }
        row.add(record != null && record.getNote() != null ? record.getNote() : "");
        return row;
    }
}
