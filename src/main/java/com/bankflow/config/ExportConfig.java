package com.bankflow.config;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.VerticalAlignment;

/**
 * Excel导出配置类
 * 支持自定义导出格式和样式
 */
public class ExportConfig {

    // ==================== 性能配置 ====================
    
    /**
     * 内存中保留的行数（超过后写入临时文件）
     */
    private int rowAccessWindowSize = 100;
    
    /**
     * 是否压缩临时文件
     */
    private boolean compressTempFiles = true;
    
    /**
     * 分批写入大小
     */
    private int batchWriteSize = 1000;

    // ==================== 格式配置 ====================
    
    /**
     * 导出格式
     */
    private ExportFormat exportFormat = ExportFormat.XLSX;
    
    /**
     * 是否生成汇总Sheet
     */
    private boolean includeSummarySheet = true;
    
    /**
     * 是否生成办案分析Sheet
     */
    private boolean includeCaseAnalysisSheets = true;
    
    /**
     * 是否生成收支分析Sheet
     */
    private boolean includeIncomeExpenseSheet = true;

    // ==================== 样式配置 ====================
    
    /**
     * 标题字体大小
     */
    private short titleFontSize = 14;
    
    /**
     * 表头字体大小
     */
    private short headerFontSize = 11;
    
    /**
     * 数据字体大小
     */
    private short dataFontSize = 10;
    
    /**
     * 是否加粗标题
     */
    private boolean boldTitle = true;
    
    /**
     * 是否加粗表头
     */
    private boolean boldHeader = true;
    
    /**
     * 是否自动调整列宽
     */
    private boolean autoSizeColumns = true;
    
    /**
     * 最大列宽（字符数）
     */
    private int maxColumnWidth = 50;
    
    /**
     * 最小列宽（字符数）
     */
    private int minColumnWidth = 8;
    
    /**
     * 表头背景色（十六进制，如 "#E8E8E8"）
     */
    private String headerBackgroundColor = "#E8E8E8";
    
    /**
     * 标题背景色
     */
    private String titleBackgroundColor = "#D4D4D4";
    
    /**
     * 边框样式
     */
    private BorderStyle borderStyle = BorderStyle.THIN;
    
    /**
     * 表头水平对齐方式
     */
    private HorizontalAlignment headerAlignment = HorizontalAlignment.CENTER;
    
    /**
     * 数据水平对齐方式
     */
    private HorizontalAlignment dataAlignment = HorizontalAlignment.LEFT;
    
    /**
     * 垂直对齐方式
     */
    private VerticalAlignment verticalAlignment = VerticalAlignment.CENTER;

    // ==================== 枚举 ====================
    
    public enum ExportFormat {
        XLSX, CSV
    }

    // ==================== Builder模式 ====================
    
    public static Builder builder() {
        return new Builder();
    }
    
    public static class Builder {
        private final ExportConfig config = new ExportConfig();
        
        public Builder rowAccessWindowSize(int size) {
            config.rowAccessWindowSize = size;
            return this;
        }
        
        public Builder compressTempFiles(boolean compress) {
            config.compressTempFiles = compress;
            return this;
        }
        
        public Builder exportFormat(ExportFormat format) {
            config.exportFormat = format;
            return this;
        }
        
        public Builder includeSummarySheet(boolean include) {
            config.includeSummarySheet = include;
            return this;
        }
        
        public Builder includeCaseAnalysisSheets(boolean include) {
            config.includeCaseAnalysisSheets = include;
            return this;
        }
        
        public Builder includeIncomeExpenseSheet(boolean include) {
            config.includeIncomeExpenseSheet = include;
            return this;
        }
        
        public Builder titleFontSize(short size) {
            config.titleFontSize = size;
            return this;
        }
        
        public Builder headerFontSize(short size) {
            config.headerFontSize = size;
            return this;
        }
        
        public Builder dataFontSize(short size) {
            config.dataFontSize = size;
            return this;
        }
        
        public Builder boldTitle(boolean bold) {
            config.boldTitle = bold;
            return this;
        }
        
        public Builder boldHeader(boolean bold) {
            config.boldHeader = bold;
            return this;
        }
        
        public Builder autoSizeColumns(boolean autoSize) {
            config.autoSizeColumns = autoSize;
            return this;
        }
        
        public Builder maxColumnWidth(int width) {
            config.maxColumnWidth = width;
            return this;
        }
        
        public Builder minColumnWidth(int width) {
            config.minColumnWidth = width;
            return this;
        }
        
        public Builder headerBackgroundColor(String color) {
            config.headerBackgroundColor = color;
            return this;
        }
        
        public Builder titleBackgroundColor(String color) {
            config.titleBackgroundColor = color;
            return this;
        }
        
        public Builder borderStyle(BorderStyle style) {
            config.borderStyle = style;
            return this;
        }
        
        public Builder headerAlignment(HorizontalAlignment alignment) {
            config.headerAlignment = alignment;
            return this;
        }
        
        public Builder dataAlignment(HorizontalAlignment alignment) {
            config.dataAlignment = alignment;
            return this;
        }
        
        public Builder verticalAlignment(VerticalAlignment alignment) {
            config.verticalAlignment = alignment;
            return this;
        }
        
        public ExportConfig build() {
            return config;
        }
    }

    // ==================== Getters ====================
    
    public int getRowAccessWindowSize() { return rowAccessWindowSize; }
    public boolean isCompressTempFiles() { return compressTempFiles; }
    public int getBatchWriteSize() { return batchWriteSize; }
    public ExportFormat getExportFormat() { return exportFormat; }
    public boolean isIncludeSummarySheet() { return includeSummarySheet; }
    public boolean isIncludeCaseAnalysisSheets() { return includeCaseAnalysisSheets; }
    public boolean isIncludeIncomeExpenseSheet() { return includeIncomeExpenseSheet; }
    public short getTitleFontSize() { return titleFontSize; }
    public short getHeaderFontSize() { return headerFontSize; }
    public short getDataFontSize() { return dataFontSize; }
    public boolean isBoldTitle() { return boldTitle; }
    public boolean isBoldHeader() { return boldHeader; }
    public boolean isAutoSizeColumns() { return autoSizeColumns; }
    public int getMaxColumnWidth() { return maxColumnWidth; }
    public int getMinColumnWidth() { return minColumnWidth; }
    public String getHeaderBackgroundColor() { return headerBackgroundColor; }
    public String getTitleBackgroundColor() { return titleBackgroundColor; }
    public BorderStyle getBorderStyle() { return borderStyle; }
    public HorizontalAlignment getHeaderAlignment() { return headerAlignment; }
    public HorizontalAlignment getDataAlignment() { return dataAlignment; }
    public VerticalAlignment getVerticalAlignment() { return verticalAlignment; }
}
