package com.bankflow.util;

import org.apache.poi.ss.usermodel.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 表头解析工具类
 * 负责查找表头行、构建表头映射、提取行数据
 * 匹配逻辑统一委托给 HeaderMatcher
 */
public class HeaderResolver {

    private final CellValueExtractor cellExtractor;
    private final Consumer<String> logger;

    // 最多检查的行数
    private static final int MAX_CHECK_ROWS = 20;
    // 表头匹配的最小列数
    private static final int MIN_HEADER_MATCH_COUNT = 2;

    public HeaderResolver(CellValueExtractor cellExtractor, Consumer<String> logger) {
        this.cellExtractor = cellExtractor;
        this.logger = logger;
    }

    /**
     * 查找表头行
     * @param sheet Excel工作表
     * @param targetHeaders 目标表头列表
     * @return 表头行索引，未找到返回 -1
     */
    public int findHeaderRow(Sheet sheet, List<String> targetHeaders) {
        int maxCheckRows = Math.min(MAX_CHECK_ROWS, sheet.getLastRowNum() + 1);
        for (int i = 0; i < maxCheckRows; i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            int matchCount = 0;
            for (int j = 0; j < row.getLastCellNum(); j++) {
                String cellValue = cellExtractor.getCleanValue(row.getCell(j));
                if (cellValue == null || cellValue.isEmpty()) continue;
                if (HeaderMatcher.matchTarget(cellValue, targetHeaders) != null) {
                    matchCount++;
                    if (matchCount >= MIN_HEADER_MATCH_COUNT) {
                        log("找到表头行：第" + (i + 1) + "行");
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    /**
     * 构建表头列索引映射
     * 对每个源列名，先精确匹配targetHeaders，找不到再用ColumnNameConfig变体列表模糊匹配
     * @param headerRow 表头行
     * @param targetHeaders 目标表头列表
     * @return 表头名称到列索引的映射
     */
    public Map<String, Integer> buildHeaderMap(Row headerRow, List<String> targetHeaders) {
        Map<String, Integer> headerMap = new HashMap<>();
        for (int i = 0; i < headerRow.getLastCellNum(); i++) {
            String cellValue = cellExtractor.getCleanValue(headerRow.getCell(i));
            if (cellValue == null || cellValue.isEmpty()) continue;

            String matchedTarget = HeaderMatcher.matchTarget(cellValue, targetHeaders);
            if (matchedTarget != null && !headerMap.containsKey(matchedTarget)) {
                headerMap.put(matchedTarget, i);
                if (cellValue.equals(matchedTarget)) {
                    log("映射表头：" + cellValue + " -> 列" + (i + 1));
                } else {
                    log("模糊映射表头：" + cellValue + " -> " + matchedTarget + " -> 列" + (i + 1));
                }
            }
            // 名称兜底列：只记录源列号（键不在 targetHeaders 中），名称列为空时按行取该列的值
            if (HeaderMatcher.NAME_FALLBACK_COLUMN.equals(cellValue)
                    && !headerMap.containsKey(HeaderMatcher.NAME_FALLBACK_COLUMN)) {
                headerMap.put(HeaderMatcher.NAME_FALLBACK_COLUMN, i);
                log("映射名称兜底列：" + cellValue + " -> 列" + (i + 1));
            }
        }

        // 输出未找到的列警告
        for (String col : targetHeaders) {
            if (!headerMap.containsKey(col)) {
                log("警告：原始表头未找到目标列：" + col + "（提取时留空）");
            }
        }

        return headerMap;
    }

    /**
     * 从指定行提取目标列数据
     * @param row Excel行
     * @param headerMap 表头映射
     * @param targetHeaders 目标表头列表
     * @param workbook 工作簿
     * @return 提取的数据列表
     */
    public List<String> extractRowData(Row row, Map<String, Integer> headerMap,
                                        List<String> targetHeaders, Workbook workbook) {
        List<String> rowData = new java.util.ArrayList<>();
        for (String col : targetHeaders) {
            Integer colIndex = headerMap.get(col);
            String cellValue = "";

            if (colIndex != null && colIndex < row.getLastCellNum()) {
                Cell cell = row.getCell(colIndex);
                if (cellExtractor.isNoScientificField(col)) {
                    cellValue = cellExtractor.getNonScientificValue(cell, workbook);
                } else {
                    cellValue = cellExtractor.getCleanValue(cell);
                }
            }

            // 备用逻辑：如果"本方账号"为空，尝试从"查询卡号"获取
            if ("本方账号".equals(col) && (cellValue == null || cellValue.trim().isEmpty())) {
                Integer queryCardIndex = headerMap.get("查询卡号");
                if (queryCardIndex != null && queryCardIndex < row.getLastCellNum()) {
                    Cell queryCardCell = row.getCell(queryCardIndex);
                    if (queryCardCell != null) {
                        String queryCardValue = cellExtractor.isNoScientificField("查询卡号")
                            ? cellExtractor.getNonScientificValue(queryCardCell, workbook)
                            : cellExtractor.getCleanValue(queryCardCell);
                        if (queryCardValue != null && !queryCardValue.trim().isEmpty()) {
                            cellValue = queryCardValue;
                        }
                    }
                }
            }

            // 备用逻辑：如果"本方卡号"为空，尝试从"查询卡号"或"本方账号"获取
            if ("本方卡号".equals(col) && (cellValue == null || cellValue.trim().isEmpty())) {
                Integer queryCardIndex = headerMap.get("查询卡号");
                if (queryCardIndex != null && queryCardIndex < row.getLastCellNum()) {
                    Cell queryCardCell = row.getCell(queryCardIndex);
                    if (queryCardCell != null) {
                        String queryCardValue = cellExtractor.isNoScientificField("查询卡号")
                            ? cellExtractor.getNonScientificValue(queryCardCell, workbook)
                            : cellExtractor.getCleanValue(queryCardCell);
                        if (queryCardValue != null && !queryCardValue.trim().isEmpty()) {
                            cellValue = queryCardValue;
                        }
                    }
                }
                if (cellValue == null || cellValue.trim().isEmpty()) {
                    Integer ownAccountIndex = headerMap.get("本方账号");
                    if (ownAccountIndex != null && ownAccountIndex < row.getLastCellNum()) {
                        Cell ownAccountCell = row.getCell(ownAccountIndex);
                        if (ownAccountCell != null) {
                            String ownAccountValue = cellExtractor.isNoScientificField("本方账号")
                                ? cellExtractor.getNonScientificValue(ownAccountCell, workbook)
                                : cellExtractor.getCleanValue(ownAccountCell);
                            if (ownAccountValue != null && !ownAccountValue.trim().isEmpty()) {
                                cellValue = ownAccountValue;
                            }
                        }
                    }
                }
            }

            // 名称列兜底：名称归一化后为空时，取「查询对象名称」列的原始值（同样做归一化在提取阶段完成）
            if (HeaderMatcher.NAME_COLUMN.equals(col) && HeaderMatcher.isBlankName(cellValue)) {
                Integer fallbackIndex = headerMap.get(HeaderMatcher.NAME_FALLBACK_COLUMN);
                String fallbackValue = "";
                if (fallbackIndex != null && fallbackIndex < row.getLastCellNum()) {
                    fallbackValue = cellExtractor.getCleanValue(row.getCell(fallbackIndex));
                }
                cellValue = HeaderMatcher.preferName(cellValue, fallbackValue);
            }

            rowData.add(cellValue);
        }
        return rowData;
    }

    /**
     * 判断是否为表头行
     * @param rowData 行数据
     * @param targetHeaders 目标表头列表
     * @return 是否为表头行
     */
    public boolean isHeaderRow(List<String> rowData, List<String> targetHeaders) {
        int matchCount = 0;
        for (String cellValue : rowData) {
            if (cellValue == null || cellValue.isEmpty()) continue;
            if (HeaderMatcher.matchTarget(cellValue, targetHeaders) != null) {
                matchCount++;
                if (matchCount >= MIN_HEADER_MATCH_COUNT) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 构建表头映射（从行数据列表）
     * @param rowData 行数据
     * @param targetHeaders 目标表头列表
     * @return 表头名称到列索引的映射
     */
    public Map<String, Integer> buildHeaderMapFromRowData(List<String> rowData, List<String> targetHeaders) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < rowData.size(); i++) {
            String cellValue = rowData.get(i);
            if (cellValue == null || cellValue.isEmpty()) continue;
            String matchedTarget = HeaderMatcher.matchTarget(cellValue, targetHeaders);
            if (matchedTarget != null && !map.containsKey(matchedTarget)) {
                map.put(matchedTarget, i);
            }
        }
        return map;
    }

    private void log(String msg) {
        if (logger != null) {
            logger.accept("[HeaderResolver] " + msg);
        }
    }
}
