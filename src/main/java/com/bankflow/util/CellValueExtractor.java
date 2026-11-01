package com.bankflow.util;

import com.bankflow.config.ConfigUtils;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Workbook;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 单元格值提取工具类
 * 负责从 Excel Cell 中提取和清理数据
 */
public class CellValueExtractor {

    /**
     * 需要避免科学计数法的字段列表（从配置文件读取）
     */
    public static List<String> getNoScientificFields() {
        return ConfigUtils.getNoScientificFields();
    }

    private final DataFormatter dataFormatter;

    public CellValueExtractor() {
        this.dataFormatter = new DataFormatter();
    }

    /**
     * 获取清理后的单元格值
     * @param cell Excel单元格
     * @return 清理后的字符串值
     */
    public String getCleanValue(Cell cell) {
        if (cell == null) return "";

        String value = "";
        switch (cell.getCellType()) {
            case STRING:
                value = cell.getStringCellValue().trim();
                break;
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDateTime ldt = cell.getLocalDateTimeCellValue();
                    value = ldt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
                } else {
                    value = numericToPlainString(cell.getNumericCellValue());
                }
                break;
            case BOOLEAN:
                value = String.valueOf(cell.getBooleanCellValue()).trim();
                break;
            case FORMULA:
                try {
                    value = cell.getStringCellValue().trim();
                } catch (Exception e) {
                    value = numericToPlainString(cell.getNumericCellValue());
                }
                break;
            default:
                value = "";
        }
        return cleanValue(value);
    }

    /**
     * 数值转字符串：用 BigDecimal 去除无意义的尾零，避免 replace(".0","") 造成的精度破坏
     * （100.05 不能被截成 1005，0.01 不能被截成 01）
     */
    private static String numericToPlainString(double numericValue) {
        return BigDecimal.valueOf(numericValue).stripTrailingZeros().toPlainString();
    }

    /**
     * 获取非科学计数法格式的单元格值（用于长数字字段）
     * @param cell Excel单元格
     * @param workbook 工作簿
     * @return 格式化后的字符串值
     */
    public String getNonScientificValue(Cell cell, Workbook workbook) {
        if (cell == null) return "";

        String value = dataFormatter.formatCellValue(cell, 
            workbook.getCreationHelper().createFormulaEvaluator()).trim();
        value = value.replace(",", "").replace(" ", "");
        return cleanValue(value);
    }

    /**
     * 清理字符串值中的特殊字符
     * @param value 原始字符串
     * @return 清理后的字符串
     */
    public String cleanValue(String value) {
        if (value == null) return "";
        
        // 去除全角空格、不间断空格、换行符等
        return value.replace(String.valueOf((char) 12288), "")  // 全角空格
                   .replace(String.valueOf((char) 8203), "")   // 不间断空格
                   .replace("\n", "")
                   .replace("\r", "")
                   .trim();
    }

    /**
     * 判断行是否为空
     * @param row 行数据
     * @return 是否为空
     */
    public boolean isRowEmpty(List<String> row) {
        if (row == null) return true;
        for (String cell : row) {
            if (cell != null && !cell.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断指定字段是否需要避免科学计数法
     * @param fieldName 字段名
     * @return 是否需要避免科学计数法
     */
    public boolean isNoScientificField(String fieldName) {
        return getNoScientificFields().contains(fieldName);
    }
}
