package com.bankflow.io;

import com.bankflow.analysis.BankFlowAnalyzer;
import com.bankflow.config.ExportConfig;
import com.bankflow.config.StyleManager;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

public class ExcelWriterImpl {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(ExcelWriterImpl.class);
    
    private BiConsumer<Integer, String> progressUpdater;
    private ExportConfig exportConfig;
    
    private static final ExportConfig DEFAULT_CONFIG = ExportConfig.builder().build();

    public ExcelWriterImpl() {
        this.exportConfig = DEFAULT_CONFIG;
    }

    public ExcelWriterImpl(ExportConfig config) {
        this.exportConfig = config != null ? config : DEFAULT_CONFIG;
    }

    public void setGlobalProgressUpdater(BiConsumer<Integer, String> updater) {
        this.progressUpdater = updater;
    }

    public void setExportConfig(ExportConfig config) {
        this.exportConfig = config != null ? config : DEFAULT_CONFIG;
    }

    private void updateProgress(int progress, String msg) {
        if (progressUpdater != null) {
            progressUpdater.accept(progress, msg);
        }
        if (progress >= 0) {
            logger.debug("导出进度: " + progress + "% - " + msg);
        } else {
            logger.error("导出失败: " + msg);
        }
    }

    /**
     * 生成报告用 Excel：包含流水汇总 sheet + 核查标注 + 参数快照 + 结论页（HTML 报告模块已移除）
     */
    public void writeReportExcel(String outputPath, List<List<String>> mergedRows) {
        logger.info("开始生成报告Excel（仅流水汇总）: " + outputPath);
        
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(exportConfig.getRowAccessWindowSize())) {
            workbook.setCompressTempFiles(exportConfig.isCompressTempFiles());
            StyleManager styleManager = new StyleManager(workbook, exportConfig);
            
            Sheet dataSheet = workbook.createSheet("流水汇总");
            writeDataSheet(dataSheet, mergedRows, styleManager);
            
            try (FileOutputStream fos = new FileOutputStream(outputPath)) {
                workbook.write(fos);
            }
            workbook.dispose();
            
            updateProgress(100, "报告Excel已生成: " + outputPath);
            logger.info("报告Excel生成完成");
        } catch (Exception e) {
            updateProgress(-1, "生成报告Excel失败: " + e.getMessage());
            throw new RuntimeException("生成报告Excel失败", e);
        }
    }

    private void writeDataSheet(Sheet sheet, List<List<String>> rows, StyleManager styleManager) {
        if (rows == null || rows.isEmpty()) return;
        
        int rowCount = rows.size();
        CellStyle headerStyle = styleManager.getHeaderStyle();
        CellStyle dataStyle = styleManager.getDataStyle();
        CellStyle moneyStyle = styleManager.getMoneyStyle();
        
        int[] maxColumnWidths = null;

        java.util.Set<String> moneyColumns = new java.util.HashSet<>();
        moneyColumns.add("交易金额");
        moneyColumns.add("交易余额");
        moneyColumns.add("金额");
        
        boolean[] isMoneyColumn = null;
        
        for (int r = 0; r < rowCount; r++) {
            Row row = sheet.createRow(r);
            List<String> dataRow = rows.get(r);
            
            row.setHeightInPoints(20);
            
            if (maxColumnWidths == null) {
                maxColumnWidths = new int[dataRow.size()];
                isMoneyColumn = new boolean[dataRow.size()];
                
                for (int c = 0; c < dataRow.size(); c++) {
                    String header = dataRow.get(c);
                    if (header != null) {
                        for (String moneyCol : moneyColumns) {
                            if (header.contains(moneyCol)) {
                                isMoneyColumn[c] = true;
                                break;
                            }
                        }
                    }
                }
            }
            
            CellStyle currentStyle = (r == 0) ? headerStyle : dataStyle;
            
            for (int c = 0; c < dataRow.size(); c++) {
                Cell cell = row.createCell(c);
                String value = dataRow.get(c);
                
                if (value == null || value.isEmpty()) {
                    cell.setCellValue("");
                    cell.setCellStyle(currentStyle);
                } else if (r > 0 && isMoneyColumn != null && c < isMoneyColumn.length && isMoneyColumn[c]) {
                    Double numericValue = parseNumericValue(value);
                    if (numericValue != null) {
                        cell.setCellValue(numericValue.doubleValue());
                        cell.setCellStyle(moneyStyle);
                    } else {
                        // 金额解析失败保留原文本，避免静默写0篡改数据
                        cell.setCellValue(value);
                        cell.setCellStyle(currentStyle);
                        logger.warn("金额列数值解析失败，保留原文: " + value);
                    }
                } else {
                    cell.setCellValue(value);
                    cell.setCellStyle(currentStyle);
                }
                
                if (value != null && maxColumnWidths != null && c < maxColumnWidths.length) {
                    int charCount = calculateDisplayWidth(value);
                    if (charCount > maxColumnWidths[c]) {
                        maxColumnWidths[c] = charCount;
                    }
                }
            }
        }

        // 先按统计宽度设置列宽（SXSSF窗口刷出后表头行可能已不在内存，表头直接取自首行数据），再结束写入
        if (exportConfig.isAutoSizeColumns() && maxColumnWidths != null) {
            autoSizeColumns(sheet, maxColumnWidths, rows.get(0));
        }
    }
    
    private Double parseNumericValue(String value) {
        String cleaned = value.replace(",", "").replace("元", "").replace(" ", "").trim();
        try {
            return Double.parseDouble(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private int calculateDisplayWidth(String value) {
        int width = 0;
        for (char c : value.toCharArray()) {
            if (c >= '\u4e00' && c <= '\u9fff') {
                width += 2;
            } else {
                width += 1;
            }
        }
        return width;
    }

    private void autoSizeColumns(Sheet sheet, int[] maxColumnWidths, List<String> headers) {
        // 表头由调用方传入（SXSSF窗口刷出后表头行可能已不在内存，不能再从sheet读取）
        for (int c = 0; c < maxColumnWidths.length; c++) {
            int contentWidth = maxColumnWidths[c];
            int targetWidth = calculateColumnWidth(c, contentWidth, headers);
            sheet.setColumnWidth(c, targetWidth * 256);
        }
    }
    
    private int calculateColumnWidth(int columnIndex, int contentWidth, List<String> headers) {
        String header = columnIndex < headers.size() ? headers.get(columnIndex) : "";
        
        int minWidth = 8;
        int maxWidth = 25;
        int defaultWidth = 12;
        
        int targetWidth = contentWidth;
        
        if (header.contains("名称") || header.contains("姓名") || header.contains("对方名称")) {
            maxWidth = 18;
            minWidth = 10;
        } else if (header.contains("时间") || header.contains("日期")) {
            targetWidth = 18;
            return Math.max(minWidth, Math.min(targetWidth, maxWidth));
        } else if (header.contains("金额") || header.contains("余额")) {
            targetWidth = 14;
            return Math.max(minWidth, Math.min(targetWidth, maxWidth));
        } else if (header.contains("卡号") || header.contains("账号") || header.contains("开户行")) {
            maxWidth = 22;
            minWidth = 12;
        } else if (header.contains("网点") || header.contains("开户行")) {
            maxWidth = 20;
            minWidth = 10;
        } else if (header.contains("摘要") || header.contains("类型") || header.contains("标志")) {
            maxWidth = 15;
            minWidth = 8;
        } else if (header.contains("备注")) {
            maxWidth = 30;
            minWidth = 10;
        }
        
        if (targetWidth < minWidth) {
            targetWidth = defaultWidth;
        }
        if (targetWidth > maxWidth) {
            targetWidth = maxWidth;
        }
        
        return targetWidth;
    }
    
}