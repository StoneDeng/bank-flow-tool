package com.bankflow.util;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * 数据解析工具类
 * 统一处理金额、时间等数据类型的解析
 */
public final class DataParser {
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(DataParser.class);
    
    private DataParser() {
        // 私有构造函数，防止实例化
    }
    
    /**
     * 支持的日期格式列表（按常用程度排序）
     */
    public static final List<DateTimeFormatter> DATE_FORMATTERS = Arrays.asList(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd"),
        DateTimeFormatter.ofPattern("MM/dd/yyyy"),
        DateTimeFormatter.ofPattern("dd-MM-yyyy"),
        DateTimeFormatter.ofPattern("yyyy年MM月dd日")
    );
    
    /**
     * 安全解析金额
     * @param amountStr 金额字符串
     * @return 解析后的 BigDecimal，解析失败返回 null
     */
    public static BigDecimal parseAmount(String amountStr) {
        if (amountStr == null || amountStr.isEmpty()) {
            return null;
        }
        try {
            String cleaned = amountStr.replace(",", "").replace("元", "").trim();
            if (cleaned.isEmpty()) {
                return null;
            }
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            logger.debug("金额解析失败: " + amountStr);
            return null;
        }
    }
    
    /**
     * 安全解析时间
     * @param timeStr 时间字符串
     * @return 解析后的 LocalDateTime，解析失败返回 null
     */
    public static LocalDateTime parseTime(String timeStr) {
        if (timeStr == null || timeStr.isEmpty()) {
            return null;
        }
        
        String cleanTime = timeStr.trim();
        
        for (DateTimeFormatter formatter : DATE_FORMATTERS) {
            try {
                return LocalDateTime.parse(cleanTime, formatter);
            } catch (DateTimeParseException e) {
                // 尝试下一种格式
            }
        }
        
        // 尝试仅日期格式（补全时间为00:00:00）
        try {
            return LocalDateTime.parse(cleanTime + " 00:00:00", 
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            logger.debug("时间解析失败: " + timeStr);
            return null;
        }
    }
    
    /**
     * 安全获取列表元素
     * @param row 行数据
     * @param index 索引
     * @return 元素值，索引无效返回空字符串
     */
    public static String getValue(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index).trim() : "";
    }
    
    /**
     * 安全获取列表元素（带默认值）
     * @param row 行数据
     * @param index 索引
     * @param defaultValue 默认值
     * @return 元素值，索引无效返回默认值
     */
    public static String getValue(List<String> row, int index, String defaultValue) {
        String value = getValue(row, index);
        return value.isEmpty() ? defaultValue : value;
    }
}