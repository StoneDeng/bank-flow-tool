package com.bankflow.util;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 时间解析工具类
 * 负责所有时间相关的解析和比较逻辑
 * 
 * 性能优化：
 * - 使用LRU缓存减少重复解析
 * - 按格式复杂度排序，优先尝试常用格式
 */
public class DateTimeParser {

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
     * 时间解析缓存（LRU）
     */
    private static final int CACHE_SIZE = 1000;
    private final Map<String, LocalDateTime> parseCache;
    private final Consumer<String> logger;

    /**
     * 构造函数
     * @param logger 日志输出接口，传入null则不输出日志
     */
    public DateTimeParser(Consumer<String> logger) {
        this.logger = logger;
        // 使用ConcurrentHashMap实现线程安全的LRU缓存
        this.parseCache = Collections.synchronizedMap(new LinkedHashMap<String, LocalDateTime>(CACHE_SIZE, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, LocalDateTime> eldest) {
                return size() > CACHE_SIZE;
            }
        });
    }

    /**
     * 解析时间字符串为 LocalDateTime（带缓存）
     * @param timeStr 时间字符串
     * @return 解析后的 LocalDateTime，解析失败返回 null
     */
    public LocalDateTime parse(String timeStr) {
        if (timeStr == null || timeStr.trim().isEmpty()) {
            log("警告：交易时间为空");
            return null;
        }
        
        String cleanTime = timeStr.trim();
        
        // 优先从缓存获取
        LocalDateTime cached = parseCache.get(cleanTime);
        if (cached != null) {
            return cached;
        }
        
        // 14 位纯数字时间先单独尝试；非法日期不抛异常，继续走下面的原格式列表
        if (isNumeric14(cleanTime)) {
            try {
                LocalDateTime result = LocalDateTime.parse(cleanTime, NUMERIC_14_FORMATTER);
                parseCache.put(cleanTime, result);
                return result;
            } catch (DateTimeException e) {
                // 非法日期：保持原有"解析失败返回 null"语义，交给后续格式继续尝试
            }
        }

        // 尝试所有支持的格式
        for (DateTimeFormatter formatter : DATE_FORMATTERS) {
            try {
                LocalDateTime result = LocalDateTime.parse(cleanTime, formatter);
                parseCache.put(cleanTime, result);
                return result;
            } catch (DateTimeParseException e) {
                // 该格式解析失败，尝试下一种
            }
        }
        
        // 尝试仅日期格式（补全时间为00:00:00）
        try {
            LocalDateTime result = LocalDateTime.parse(cleanTime + " 00:00:00", 
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            parseCache.put(cleanTime, result);
            return result;
        } catch (Exception e) {
            log("警告：无法解析交易时间格式：" + cleanTime);
            return null;
        }
    }

    /**
     * 清空解析缓存
     */
    public void clearCache() {
        parseCache.clear();
    }

    /**
     * 获取缓存大小
     */
    public int getCacheSize() {
        return parseCache.size();
    }

    /**
     * 判断行数据是否在目标时间范围内
     * @param row 行数据
     * @param timeColIndex 交易时间列索引
     * @param startTime 开始时间（null表示不限制）
     * @param endTime 结束时间（null表示不限制）
     * @return 是否在范围内
     */
    public boolean isInTimeRange(List<String> row, int timeColIndex, 
                                  LocalDateTime startTime, LocalDateTime endTime) {
        // 未设置时间范围，直接返回true
        if (startTime == null && endTime == null) {
            return true;
        }
        
        // 行数据列数不足，返回false
        if (row.size() <= timeColIndex) {
            log("警告：行数据列数不足，无法判断时间范围（跳过该行）");
            return false;
        }
        
        // 解析行数据中的时间
        LocalDateTime rowTime = parse(row.get(timeColIndex));
        if (rowTime == null) {
            return false;
        }
        
        // 时间范围判断
        boolean matchStart = (startTime == null) || !rowTime.isBefore(startTime);
        boolean matchEnd = (endTime == null) || !rowTime.isAfter(endTime);
        return matchStart && matchEnd;
    }

    /**
     * 比较两个时间字符串
     * @param time1 时间字符串1
     * @param time2 时间字符串2
     * @return 比较结果（负数表示time1<time2，正数表示time1>time2，0表示相等）
     */
    public int compare(String time1, String time2) {
        LocalDateTime dt1 = parse(time1);
        LocalDateTime dt2 = parse(time2);

        if (dt1 != null && dt2 != null) {
            return dt1.compareTo(dt2);
        } else if (dt1 != null) {
            return -1;
        } else if (dt2 != null) {
            return 1;
        } else {
            return time1.compareTo(time2);
        }
    }

    /**
     * 按交易时间对数据行排序（性能优化版）
     * 预解析每行时间键后按键排序：每行仅解析一次，避免排序比较过程中反复解析/查缓存，
     * 同时避免大量空时间行在比较中重复触发警告日志。
     * 排序语义与 compare() 一致：可解析时间升序在前，无法解析的行按原字符串排在最后。
     *
     * @param dataRows 待排序的行列表（不含表头），就地排序
     * @param timeColIndex 交易时间列索引
     */
    public void sortRowsByTime(List<List<String>> dataRows, int timeColIndex) {
        if (dataRows == null || dataRows.size() <= 1) return;
        int n = dataRows.size();
        LocalDateTime[] keys = new LocalDateTime[n];
        String[] raws = new String[n];
        for (int i = 0; i < n; i++) {
            List<String> row = dataRows.get(i);
            String raw = (row != null && timeColIndex < row.size()) ? row.get(timeColIndex) : "";
            raws[i] = raw;
            keys[i] = parse(raw);
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> {
            LocalDateTime ka = keys[a], kb = keys[b];
            if (ka != null && kb != null) return ka.compareTo(kb);
            if (ka != null) return -1;
            if (kb != null) return 1;
            String sa = raws[a] == null ? "" : raws[a];
            String sb = raws[b] == null ? "" : raws[b];
            return sa.compareTo(sb);
        });
        List<List<String>> sorted = new ArrayList<>(n);
        for (int i = 0; i < n; i++) sorted.add(dataRows.get(order[i]));
        for (int i = 0; i < n; i++) dataRows.set(i, sorted.get(i));
    }

    /**
     * 输出日志
     */
    private void log(String msg) {
        if (logger != null) {
            logger.accept("[DateTimeParser] " + msg);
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
