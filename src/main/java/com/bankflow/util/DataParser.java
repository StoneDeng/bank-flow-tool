package com.bankflow.util;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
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
     * 14 位纯数字时间（yyyyMMddHHmmss，部分银行导出无分隔符）。
     * 严格解析：非法月份/日期直接失败，由调用方继续尝试原格式列表。
     */
    private static final DateTimeFormatter NUMERIC_14_FORMATTER =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);
    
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

        // 14 位纯数字时间先单独尝试；非法日期不抛异常，继续走下面的原格式列表
        if (isNumeric14(cleanTime)) {
            try {
                return LocalDateTime.parse(cleanTime, NUMERIC_14_FORMATTER);
            } catch (DateTimeException e) {
                // 非法日期：保持原有"解析失败返回 null"语义，交给后续格式继续尝试
            }
        }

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

    /** 长度 14 且全为 ASCII 数字 */
    private static boolean isNumeric14(String value) {
        if (value == null || value.length() != 14) return false;
        for (int i = 0; i < 14; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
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