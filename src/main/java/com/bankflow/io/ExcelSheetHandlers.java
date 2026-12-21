package com.bankflow.io;

import com.bankflow.config.ColumnNameConfig;
import com.bankflow.util.CellValueExtractor;
import com.bankflow.util.HeaderMatcher;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

/**
 * Excel 事件处理器包
 * 包含所有 SAX 事件处理器实现
 */
public class ExcelSheetHandlers {

    // ==================== 常量定义 ====================
    private static final String TRANSACTION_TIME_COL = "交易时间";
    private static final int MAX_CHECK_ROWS = 20;

    // ==================== MockCell 实现 ====================
    /**
     * 用于事件处理中的模拟单元格
     */
    public static class MockCell implements Cell {
        private final String cellValue;

        public MockCell(String cellValue) {
            this.cellValue = cellValue;
        }

        @Override
        public CellType getCellType() {
            try {
                new BigDecimal(cellValue);
                return CellType.STRING;
            } catch (Exception e) {
                return CellType.STRING;
            }
        }

        @Override
        public String getStringCellValue() {
            return cellValue;
        }

        @Override
        public double getNumericCellValue() {
            try {
                return Double.parseDouble(cellValue);
            } catch (Exception e) {
                return 0.0;
            }
        }

        @Override
        public LocalDateTime getLocalDateTimeCellValue() {
            return null;
        }

        @Override
        public CellType getCachedFormulaResultType() {
            return CellType.BLANK;
        }

        // 以下方法在事件处理中不会被调用
        @Override public void setCellType(CellType cellType) {}
        @Override public void setCellValue(double v) {}
        @Override public void setCellValue(String s) {}
        @Override public void setCellValue(Date date) {}
        @Override public void setCellValue(Calendar calendar) {}
        @Override public void setCellValue(RichTextString value) {}
        @Override public void setCellFormula(String formula) {}
        @Override public String getCellFormula() { return ""; }
        @Override public void setCellValue(boolean b) {}
        @Override public boolean getBooleanCellValue() { return false; }
        @Override public Date getDateCellValue() { return null; }
        @Override public void setCellStyle(CellStyle style) {}
        @Override public CellStyle getCellStyle() { return null; }
        @Override public void setAsActiveCell() {}
        @Override public int getColumnIndex() { return 0; }
        @Override public Row getRow() { return null; }
        @Override public int getRowIndex() { return 0; }
        @Override public Sheet getSheet() { return null; }
        @Override public RichTextString getRichStringCellValue() { return null; }
        @Override public Comment getCellComment() { return null; }
        @Override public void setCellComment(Comment comment) {}
        @Override public Hyperlink getHyperlink() { return null; }
        @Override public void setHyperlink(Hyperlink link) {}
        @Override public void removeHyperlink() {}
        @Override public boolean isPartOfArrayFormulaGroup() { return false; }
        @Override public void setCellErrorValue(byte errorCode) {}
        @Override public byte getErrorCellValue() { return 0; }
        @Override public void setCellValue(LocalDateTime value) {}
        @Override public void setBlank() {}
        @Override public void removeFormula() throws IllegalStateException {}
        @Override public void removeCellComment() {}
        @Override public CellRangeAddress getArrayFormulaRange() { return null; }
        @Override public CellAddress getAddress() { return null; }
    }

    // ==================== 基础事件处理器 ====================
    /**
     * 基础Sheet事件处理器
     * 读取指定列的数据
     */
    public static class ExcelSheetHandler extends DefaultHandler {
        protected final SharedStrings sharedStrings;
        protected final StylesTable stylesTable;
        protected final List<String> targetHeaders;
        protected final List<List<String>> dataRows = new ArrayList<>();
        protected final CellValueExtractor cellExtractor;
        protected final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

        protected String lastContents;
        protected boolean nextIsString;
        protected int currentRowNum = -1;
        protected Map<Integer, String> currentRowCells = new LinkedHashMap<>();
        protected String currentCellRef;
        protected int currentStyleIndex = -1;
        protected int headerRowIndex = -1;
        protected Map<String, Integer> headerMap = new HashMap<>();

        public ExcelSheetHandler(SharedStrings sharedStrings, StylesTable stylesTable, List<String> targetHeaders) {
            this.sharedStrings = sharedStrings;
            this.stylesTable = stylesTable;
            this.targetHeaders = targetHeaders;
            this.cellExtractor = new CellValueExtractor();
        }

        public List<List<String>> getDataRows() {
            return dataRows;
        }

        /**
         * 判断指定样式索引对应的单元格是否为日期格式（查询StylesTable的numFmt）
         */
        protected boolean isDateFormattedCell(int styleIndex) {
            if (styleIndex < 0 || stylesTable == null) return false;
            try {
                XSSFCellStyle style = stylesTable.getStyleAt(styleIndex);
                if (style == null) return false;
                return DateUtil.isADateFormat(style.getDataFormat(), style.getDataFormatString());
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public void startElement(String uri, String localName, String name, Attributes attrs) {
            if ("c".equals(name)) {
                currentCellRef = attrs.getValue("r");
                nextIsString = "s".equals(attrs.getValue("t"));
                String styleAttr = attrs.getValue("s");
                currentStyleIndex = styleAttr != null ? Integer.parseInt(styleAttr) : -1;
                lastContents = "";
            } else if ("row".equals(name)) {
                currentRowNum = Integer.parseInt(attrs.getValue("r")) - 1;
                currentRowCells.clear();
                currentCellRef = null;
                currentStyleIndex = -1;
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            lastContents += new String(ch, start, length);
        }

        @Override
        public void endElement(String uri, String localName, String name) {
            if ("v".equals(name) || "t".equals(name)) {
                if (currentCellRef == null) return;

                int colIndex = getColumnIndex(currentCellRef);
                String cellValue = lastContents;

                if (nextIsString && "v".equals(name)) {
                    try {
                        int sstIndex = Integer.parseInt(cellValue);
                        RichTextString richText = sharedStrings.getItemAt(sstIndex);
                        cellValue = richText.getString();
                    } catch (Exception e) {
                        // 保留原值
                    }
                    nextIsString = false;
                } else if ("v".equals(name) && isDateFormattedCell(currentStyleIndex)) {
                    // 数值单元格且样式为日期格式：将Excel日期序列号转换为日期时间字符串（与用户模型路径口径一致）
                    try {
                        cellValue = dateFormat.format(DateUtil.getJavaDate(Double.parseDouble(cellValue)));
                    } catch (Exception e) {
                        // 保留原值
                    }
                }

                currentRowCells.put(colIndex, cellValue);
            } else if ("row".equals(name)) {
                List<String> currentRowData = convertRowCellsToList(currentRowCells);
                List<String> cleanedRowData = cleanRowData(currentRowData);

                if (headerRowIndex == -1 && currentRowNum < MAX_CHECK_ROWS) {
                    if (isHeaderRow(cleanedRowData)) {
                        headerRowIndex = currentRowNum;
                        headerMap = buildHeaderMap(cleanedRowData);
                    }
                } else if (headerRowIndex != -1 && currentRowNum > headerRowIndex) {
                    List<String> formattedRow = extractRowData(cleanedRowData);
                    if (!isRowEmpty(formattedRow)) {
                        dataRows.add(formattedRow);
                    }
                }
            }
        }

        protected int getColumnIndex(String cellRef) {
            StringBuilder colSb = new StringBuilder();
            for (char c : cellRef.toCharArray()) {
                if (Character.isLetter(c)) {
                    colSb.append(Character.toUpperCase(c));
                } else {
                    break;
                }
            }
            String colStr = colSb.toString();

            int colIndex = 0;
            for (char c : colStr.toCharArray()) {
                colIndex = colIndex * 26 + (c - 'A' + 1);
            }
            return colIndex - 1;
        }

        protected List<String> convertRowCellsToList(Map<Integer, String> cellMap) {
            if (cellMap.isEmpty()) return new ArrayList<>();

            int maxColIndex = Collections.max(cellMap.keySet());
            List<String> rowList = new ArrayList<>(Collections.nCopies(maxColIndex + 1, ""));

            for (Map.Entry<Integer, String> entry : cellMap.entrySet()) {
                rowList.set(entry.getKey(), entry.getValue());
            }
            return rowList;
        }

        protected List<String> cleanRowData(List<String> rowData) {
            List<String> cleanedRow = new ArrayList<>();
            for (String cellValue : rowData) {
                cleanedRow.add(cellExtractor.cleanValue(cellValue));
            }
            return cleanedRow;
        }

        protected boolean isHeaderRow(List<String> rowData) {
            int matchCount = 0;
            for (String cellValue : rowData) {
                if (cellValue != null && !cellValue.isEmpty() && matchTarget(cellValue) != null) {
                    matchCount++;
                    if (matchCount >= 2) return true;
                }
            }
            return false;
        }

        protected Map<String, Integer> buildHeaderMap(List<String> rowData) {
            Map<String, Integer> map = new HashMap<>();
            for (int i = 0; i < rowData.size(); i++) {
                String cellValue = rowData.get(i);
                if (cellValue == null || cellValue.isEmpty()) continue;
                String matchedTarget = matchTarget(cellValue);
                if (matchedTarget != null && !map.containsKey(matchedTarget)) {
                    map.put(matchedTarget, i);
                }
                // 名称兜底列：只记录源列号（键不在 targetHeaders 中），名称列为空时按行取该列的值
                if (HeaderMatcher.NAME_FALLBACK_COLUMN.equals(cellValue)
                        && !map.containsKey(HeaderMatcher.NAME_FALLBACK_COLUMN)) {
                    map.put(HeaderMatcher.NAME_FALLBACK_COLUMN, i);
                }
            }
            return map;
        }

        /**
         * 匹配源列名到目标表头（委托给 HeaderMatcher 统一入口）
         */
        protected String matchTarget(String sourceHeader) {
            return HeaderMatcher.matchTarget(sourceHeader, targetHeaders);
        }

        protected List<String> extractRowData(List<String> rowData) {
            List<String> formattedRow = new ArrayList<>();
            for (String col : targetHeaders) {
                Integer colIndex = headerMap.get(col);
                String cellValue = (colIndex != null && colIndex < rowData.size()) ? rowData.get(colIndex) : "";
                
                // 备用逻辑：如果"本方账号"为空，尝试从"查询卡号"获取
                if ("本方账号".equals(col) && (cellValue == null || cellValue.trim().isEmpty())) {
                    Integer queryCardIndex = headerMap.get("查询卡号");
                    if (queryCardIndex != null && queryCardIndex < rowData.size()) {
                        String queryCardValue = rowData.get(queryCardIndex);
                        if (queryCardValue != null && !queryCardValue.trim().isEmpty()) {
                            cellValue = queryCardValue;
                        }
                    }
                }
                
                // 备用逻辑：如果"本方卡号"为空，尝试从"查询卡号"或"本方账号"获取
                if ("本方卡号".equals(col) && (cellValue == null || cellValue.trim().isEmpty())) {
                    Integer queryCardIndex = headerMap.get("查询卡号");
                    if (queryCardIndex != null && queryCardIndex < rowData.size()) {
                        String queryCardValue = rowData.get(queryCardIndex);
                        if (queryCardValue != null && !queryCardValue.trim().isEmpty()) {
                            cellValue = queryCardValue;
                        }
                    }
                    if (cellValue == null || cellValue.trim().isEmpty()) {
                        Integer ownAccountIndex = headerMap.get("本方账号");
                        if (ownAccountIndex != null && ownAccountIndex < rowData.size()) {
                            String ownAccountValue = rowData.get(ownAccountIndex);
                            if (ownAccountValue != null && !ownAccountValue.trim().isEmpty()) {
                                cellValue = ownAccountValue;
                            }
                        }
                    }
                }
                
                // 名称列兜底：名称归一化后为空时，取「查询对象名称」列的值
                if (HeaderMatcher.NAME_COLUMN.equals(col) && HeaderMatcher.isBlankName(cellValue)) {
                    Integer fallbackIndex = headerMap.get(HeaderMatcher.NAME_FALLBACK_COLUMN);
                    String fallbackValue = (fallbackIndex != null && fallbackIndex < rowData.size())
                            ? rowData.get(fallbackIndex) : "";
                    cellValue = HeaderMatcher.preferName(cellValue, fallbackValue);
                }

                formattedRow.add(cellValue);
            }
            return formattedRow;
        }

        protected boolean isRowEmpty(List<String> row) {
            for (String cell : row) {
                if (cell != null && !cell.trim().isEmpty()) {
                    return false;
                }
            }
            return true;
        }
    }

    // ==================== 全列读取处理器 ====================
    /**
     * 全列读取事件处理器 - 读取Excel所有列，用于汇总流水导出
     * 继承自 ExcelSheetHandler，使用 targetHeaders 定位表头行，但保留所有列
     */
    public static class AllColumnsSheetHandler extends ExcelSheetHandler {
        private List<String> headerRowData;

        public AllColumnsSheetHandler(SharedStrings sharedStrings, StylesTable stylesTable, List<String> targetHeaders) {
            super(sharedStrings, stylesTable, targetHeaders);
        }

        public List<String> getHeaderRow() {
            return headerRowData;
        }

        @Override
        protected Map<String, Integer> buildHeaderMap(List<String> rowData) {
            // 保存原始完整表头行
            this.headerRowData = new ArrayList<>(rowData);
            // 仍然调用父类构建 targetHeaders 映射（用于父类 isHeaderRow 等）
            return super.buildHeaderMap(rowData);
        }

        @Override
        protected List<String> extractRowData(List<String> rowData) {
            // 返回所有列，不按 targetHeaders 过滤
            return new ArrayList<>(rowData);
        }
    }

    // ==================== 名称+时间筛选处理器 ====================
    /**
     * 名称+时间段组合筛选的事件处理器（快速模式核心）
     */
    public static class ExcelSheetNameTimeFilterHandler extends DefaultHandler {
        private final SharedStrings sharedStrings;
        private final StylesTable stylesTable;
        private final List<String> targetHeaders;
        private final String nameHeader;
        private final Set<String> selectedNames;
        private final LocalDateTime startTime;
        private final LocalDateTime endTime;
        private final List<List<String>> filteredRows = new ArrayList<>();
        private final CellValueExtractor cellExtractor;
        private final List<String> noScientificFields;
        private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

        /** 14 位纯数字时间（yyyyMMddHHmmss），严格解析；非法日期回落到原格式列表 */
        private static final DateTimeFormatter NUMERIC_14_FORMATTER =
                DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);

        private String lastContents;
        private boolean nextIsString;
        private int currentRowNum = -1;
        private Map<Integer, String> currentRowCells = new HashMap<>();
        private String currentCellRef;
        private int currentStyleIndex = -1;

        private int headerRowIndex = -1;
        private Map<String, Integer> headerMap = new HashMap<>();
        private int nameColIndex = -1;
        private int timeColIndex = -1;

        public ExcelSheetNameTimeFilterHandler(SharedStrings sharedStrings, StylesTable stylesTable, List<String> targetHeaders,
                                               String nameHeader, List<String> selectedNames,
                                               LocalDateTime startTime, LocalDateTime endTime) {
            this.sharedStrings = sharedStrings;
            this.stylesTable = stylesTable;
            this.targetHeaders = targetHeaders;
            this.nameHeader = nameHeader;
            this.selectedNames = new HashSet<>(selectedNames);
            this.startTime = startTime;
            this.endTime = endTime;
            this.cellExtractor = new CellValueExtractor();
            this.noScientificFields = CellValueExtractor.getNoScientificFields();
        }

        public List<List<String>> getFilteredRows() {
            return filteredRows;
        }

        /**
         * 判断指定样式索引对应的单元格是否为日期格式（查询StylesTable的numFmt）
         */
        private boolean isDateFormattedCell(int styleIndex) {
            if (styleIndex < 0 || stylesTable == null) return false;
            try {
                XSSFCellStyle style = stylesTable.getStyleAt(styleIndex);
                if (style == null) return false;
                return DateUtil.isADateFormat(style.getDataFormat(), style.getDataFormatString());
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public void startElement(String uri, String localName, String name, Attributes attrs) {
            if ("c".equals(name)) {
                currentCellRef = attrs.getValue("r");
                nextIsString = "s".equals(attrs.getValue("t"));
                String styleAttr = attrs.getValue("s");
                currentStyleIndex = styleAttr != null ? Integer.parseInt(styleAttr) : -1;
                lastContents = "";
            } else if ("row".equals(name)) {
                currentRowNum = Integer.parseInt(attrs.getValue("r")) - 1;
                currentRowCells.clear();
                currentCellRef = null;
                currentStyleIndex = -1;
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            lastContents += new String(ch, start, length);
        }

        @Override
        public void endElement(String uri, String localName, String name) {
            if ("v".equals(name) || "t".equals(name)) {
                if (currentCellRef == null) return;

                int colIndex = getColumnIndex(currentCellRef);
                String cellValue = lastContents;

                if (nextIsString && "v".equals(name)) {
                    try {
                        int sstIndex = Integer.parseInt(cellValue);
                        RichTextString richText = sharedStrings.getItemAt(sstIndex);
                        cellValue = richText.getString();
                    } catch (Exception e) {
                        // 保留原值
                    }
                    nextIsString = false;
                } else if ("v".equals(name) && isDateFormattedCell(currentStyleIndex)) {
                    // 数值单元格且样式为日期格式：将Excel日期序列号转换为日期时间字符串（与用户模型路径口径一致）
                    try {
                        cellValue = dateFormat.format(DateUtil.getJavaDate(Double.parseDouble(cellValue)));
                    } catch (Exception e) {
                        // 保留原值
                    }
                }

                currentRowCells.put(colIndex, cellValue);
            } else if ("row".equals(name)) {
                List<String> currentRowData = convertRowCellsToList(currentRowCells);
                List<String> cleanedRowData = cleanRowData(currentRowData);

                // 1. 识别表头行（确定名称列和时间列索引）
                if (headerRowIndex == -1 && currentRowNum < MAX_CHECK_ROWS) {
                    if (isHeaderRow(cleanedRowData)) {
                        headerRowIndex = currentRowNum;
                        headerMap = buildHeaderMap(cleanedRowData);
                        nameColIndex = headerMap.getOrDefault(nameHeader, -1);
                        timeColIndex = headerMap.getOrDefault(TRANSACTION_TIME_COL, -1);

                        // 校验必要列索引
                        if (nameColIndex == -1) {
                            throw new RuntimeException("表头未找到名称列：" + nameHeader);
                        }
                        if (timeColIndex == -1) {
                            throw new RuntimeException("表头未找到交易时间列：" + TRANSACTION_TIME_COL);
                        }
                    }
                }
                // 2. 筛选数据行（名称+时间）
                else if (headerRowIndex != -1 && currentRowNum > headerRowIndex) {
                    List<String> formattedRow = extractRowData(cleanedRowData);
                    if (isRowEmpty(formattedRow)) {
                        return;
                    }
                    // 名称匹配
                    boolean nameMatch = formattedRow.size() > nameColIndex 
                        && selectedNames.contains(formattedRow.get(nameColIndex).trim());
                    if (!nameMatch) {
                        return;
                    }
                    // 时间匹配
                    boolean timeMatch = isRowInTimeRange(formattedRow, timeColIndex, startTime, endTime);
                    if (timeMatch) {
                        filteredRows.add(formattedRow);
                    }
                }
            }
        }

        private int getColumnIndex(String cellRef) {
            StringBuilder colSb = new StringBuilder();
            for (char c : cellRef.toCharArray()) {
                if (Character.isLetter(c)) {
                    colSb.append(Character.toUpperCase(c));
                } else {
                    break;
                }
            }
            String colStr = colSb.toString();

            int colIndex = 0;
            for (char c : colStr.toCharArray()) {
                colIndex = colIndex * 26 + (c - 'A' + 1);
            }
            return colIndex - 1;
        }

        private List<String> convertRowCellsToList(Map<Integer, String> cellMap) {
            if (cellMap.isEmpty()) return new ArrayList<>();

            int maxColIndex = Collections.max(cellMap.keySet());
            List<String> rowList = new ArrayList<>(Collections.nCopies(maxColIndex + 1, ""));

            for (Map.Entry<Integer, String> entry : cellMap.entrySet()) {
                rowList.set(entry.getKey(), entry.getValue());
            }
            return rowList;
        }

        private List<String> cleanRowData(List<String> rowData) {
            List<String> cleanedRow = new ArrayList<>();
            for (String cellValue : rowData) {
                cleanedRow.add(cellExtractor.cleanValue(cellValue));
            }
            return cleanedRow;
        }

        private boolean isHeaderRow(List<String> rowData) {
            int matchCount = 0;
            for (String cellValue : rowData) {
                if (cellValue != null && !cellValue.isEmpty() && matchTarget(cellValue) != null) {
                    matchCount++;
                    if (matchCount >= 2) return true;
                }
            }
            return false;
        }

        private Map<String, Integer> buildHeaderMap(List<String> rowData) {
            Map<String, Integer> map = new HashMap<>();
            for (int i = 0; i < rowData.size(); i++) {
                String cellValue = rowData.get(i);
                if (cellValue == null || cellValue.isEmpty()) continue;
                String matchedTarget = matchTarget(cellValue);
                if (matchedTarget != null && !map.containsKey(matchedTarget)) {
                    map.put(matchedTarget, i);
                }
                // 名称兜底列：名称列为空时按行取该列的值，保证筛选与名称加载口径一致
                if (HeaderMatcher.NAME_FALLBACK_COLUMN.equals(cellValue)
                        && !map.containsKey(HeaderMatcher.NAME_FALLBACK_COLUMN)) {
                    map.put(HeaderMatcher.NAME_FALLBACK_COLUMN, i);
                }
            }
            return map;
        }

        /**
         * 匹配源列名到目标表头（委托给 HeaderMatcher 统一入口）
         */
        private String matchTarget(String sourceHeader) {
            return HeaderMatcher.matchTarget(sourceHeader, targetHeaders);
        }

        private List<String> extractRowData(List<String> rowData) {
            List<String> formattedRow = new ArrayList<>();
            for (String col : targetHeaders) {
                Integer colIndex = headerMap.get(col);
                String cellValue = (colIndex != null && colIndex < rowData.size()) ? rowData.get(colIndex) : "";

                // 名称列兜底：名称归一化后为空时，取「查询对象名称」列的值
                if (HeaderMatcher.NAME_COLUMN.equals(col) && HeaderMatcher.isBlankName(cellValue)) {
                    Integer fallbackIndex = headerMap.get(HeaderMatcher.NAME_FALLBACK_COLUMN);
                    String fallbackValue = (fallbackIndex != null && fallbackIndex < rowData.size())
                            ? rowData.get(fallbackIndex) : "";
                    cellValue = HeaderMatcher.preferName(cellValue, fallbackValue);
                }

                if (noScientificFields.contains(col)) {
                    String cleaned = cellValue.replace(",", "").replace(" ", "").trim();
                    formattedRow.add(cleaned);
                } else {
                    formattedRow.add(cellValue);
                }
            }
            return formattedRow;
        }

        private boolean isRowEmpty(List<String> row) {
            for (String cell : row) {
                if (cell != null && !cell.trim().isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        private boolean isRowInTimeRange(List<String> row, int timeColIndex,
                                          LocalDateTime startTime, LocalDateTime endTime) {
            if (startTime == null && endTime == null) {
                return true;
            }
            if (row.size() <= timeColIndex) {
                return false;
            }
            LocalDateTime rowTime = parseRowTime(row.get(timeColIndex));
            if (rowTime == null) {
                return false;
            }
            boolean matchStart = (startTime == null) || !rowTime.isBefore(startTime);
            boolean matchEnd = (endTime == null) || !rowTime.isAfter(endTime);
            return matchStart && matchEnd;
        }

        private LocalDateTime parseRowTime(String timeStr) {
            if (timeStr == null || timeStr.trim().isEmpty()) {
                return null;
            }
            String cleanTime = timeStr.trim();
            // 14 位纯数字时间先单独尝试；非法日期不抛异常，继续走原格式列表
            if (isNumeric14(cleanTime)) {
                try {
                    return LocalDateTime.parse(cleanTime, NUMERIC_14_FORMATTER);
                } catch (Exception e) {
                    // 非法日期：继续尝试原格式
                }
            }
            List<java.time.format.DateTimeFormatter> formatters = Arrays.asList(
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"),
                java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd"),
                java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy"),
                java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"),
                java.time.format.DateTimeFormatter.ofPattern("yyyy年MM月dd日"),
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")
            );
            for (java.time.format.DateTimeFormatter formatter : formatters) {
                try {
                    return LocalDateTime.parse(cleanTime, formatter);
                } catch (Exception e) {
                    // 继续尝试其他格式
                }
            }
            try {
                return LocalDateTime.parse(cleanTime + " 00:00:00",
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (Exception e) {
                return null;
            }
        }

        /** 长度 14 且全为 ASCII 数字 */
        private static boolean isNumeric14(String value) {
            if (value == null || value.length() != 14) return false;
            for (int i = 0; i < 14; i++) {
                char c = value.charAt(i);
                if (c < '0' || c > '9') return false;
            }
            return true;
        }
    }
}