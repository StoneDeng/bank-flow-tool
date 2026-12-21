package com.bankflow.util;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DateTimeParser 时间窗口与排序边界测试。
 * isInTimeRange 的闭区间语义、sortRowsByTime 的坏值排序与 LRU 缓存上限此前无用例覆盖。
 */
class DateTimeParserTest {

    private static final int TIME_COL = 4;

    private static DateTimeParser parser() {
        return new DateTimeParser(null);
    }

    private static List<String> row(String time) {
        return Arrays.asList("3号", "李四", "100.00", "出", time);
    }

    // ==================== 时间窗口（闭区间） ====================

    @Test
    void timeRange_isClosedIntervalOnBothEnds() {
        DateTimeParser p = parser();
        LocalDateTime start = LocalDateTime.of(2024, 1, 5, 0, 0);
        LocalDateTime end = LocalDateTime.of(2024, 1, 5, 23, 59, 59);

        assertTrue(p.isInTimeRange(row("2024-01-05 00:00:00"), TIME_COL, start, end), "左端点应命中");
        assertTrue(p.isInTimeRange(row("2024-01-05 23:59:59"), TIME_COL, start, end), "右端点应命中");
        assertTrue(p.isInTimeRange(row("2024-01-05 12:00:00"), TIME_COL, start, end));
    }

    @Test
    void timeRange_rejectsOneSecondOutside() {
        DateTimeParser p = parser();
        LocalDateTime start = LocalDateTime.of(2024, 1, 5, 0, 0, 0);
        LocalDateTime end = LocalDateTime.of(2024, 1, 5, 23, 59, 59);

        assertFalse(p.isInTimeRange(row("2024-01-04 23:59:59"), TIME_COL, start, end), "早 1 秒应排除");
        assertFalse(p.isInTimeRange(row("2024-01-06 00:00:00"), TIME_COL, start, end), "晚 1 秒应排除");
    }

    @Test
    void timeRange_singleInstantWindow() {
        DateTimeParser p = parser();
        LocalDateTime instant = LocalDateTime.of(2024, 1, 5, 12, 0, 0);

        assertTrue(p.isInTimeRange(row("2024-01-05 12:00:00"), TIME_COL, instant, instant),
                "起止相同的窗口应命中该时刻");
        assertFalse(p.isInTimeRange(row("2024-01-05 12:00:01"), TIME_COL, instant, instant));
    }

    @Test
    void timeRange_openEndsWhenBoundIsNull() {
        DateTimeParser p = parser();
        LocalDateTime bound = LocalDateTime.of(2024, 1, 5, 0, 0);

        assertTrue(p.isInTimeRange(row("2030-01-01 00:00:00"), TIME_COL, bound, null), "只设开始时间时上限不限");
        assertTrue(p.isInTimeRange(row("2000-01-01 00:00:00"), TIME_COL, null, bound), "只设结束时间时下限不限");
        assertTrue(p.isInTimeRange(row("任意脏时间"), TIME_COL, null, null), "两端都不限时直接放行，不做解析");
    }

    @Test
    void timeRange_rejectsShortRowAndUnparsableTime() {
        DateTimeParser p = parser();
        LocalDateTime start = LocalDateTime.of(2024, 1, 1, 0, 0);

        assertFalse(p.isInTimeRange(Arrays.asList("3号", "李四"), TIME_COL, start, null),
                "列数不足无法判定时间，应按排除处理");
        assertFalse(p.isInTimeRange(row(""), TIME_COL, start, null), "空时间应排除");
        assertFalse(p.isInTimeRange(row("abc"), TIME_COL, start, null), "不可解析时间应排除");
    }

    // ==================== 时间比较 ====================

    @Test
    void compare_ordersParsedTimesAndPutsUnparsableFirst() {
        DateTimeParser p = parser();

        assertTrue(p.compare("2024-01-01", "2024-01-02") < 0);
        assertTrue(p.compare("2024-01-02", "2024-01-01") > 0);
        assertEquals(0, p.compare("2024-01-01 00:00:00", "2024-01-01"), "同一时刻的不同写法应判定相等");
        assertTrue(p.compare("abc", "2024-01-01") > 0, "不可解析值排在可解析值之后");
        assertTrue(p.compare("2024-01-01", "abc") < 0);
        assertTrue(p.compare("abc", "abd") < 0, "两者都不可解析时按原字符串比较");
    }

    // ==================== 排序 ====================

    @Test
    void sortRowsByTime_parsedAscendingAndUnparsableLastByRawText() {
        DateTimeParser p = parser();
        List<List<String>> rows = new ArrayList<>(Arrays.asList(
                row("2024-03-01"), row("abc"), row("2024-01-01"), row("2024-02-01"), row("abd")));

        p.sortRowsByTime(rows, TIME_COL);

        assertEquals(Arrays.asList("2024-01-01", "2024-02-01", "2024-03-01", "abc", "abd"),
                timesOf(rows));
    }

    @Test
    void sortRowsByTime_keepsOriginalOrderForEqualTimes() {
        DateTimeParser p = parser();
        List<String> first = row("2024-01-01 08:00:00");
        List<String> second = row("2024-01-01 08:00:00");
        List<List<String>> rows = new ArrayList<>(Arrays.asList(first, second));

        p.sortRowsByTime(rows, TIME_COL);

        assertTrue(rows.get(0) == first && rows.get(1) == second, "相等时间应保持原始顺序（稳定排序）");
    }

    @Test
    void sortRowsByTime_ignoresEmptyInput() {
        DateTimeParser p = parser();
        List<List<String>> single = new ArrayList<>(Collections.singletonList(row("2024-01-01")));

        p.sortRowsByTime(single, TIME_COL);
        p.sortRowsByTime(null, TIME_COL);

        assertEquals(Collections.singletonList("2024-01-01"), timesOf(single));
    }

    @Test
    void sortRowsByTime_toleratesShortAndNullRows() {
        DateTimeParser p = parser();
        List<List<String>> rows = new ArrayList<>();
        rows.add(Arrays.asList("3号", "李四"));
        rows.add(null);
        rows.add(row("2024-01-01"));

        p.sortRowsByTime(rows, TIME_COL);

        assertEquals("2024-01-01", rows.get(0).get(TIME_COL), "可解析时间应排到最前");
    }

    // ==================== 缓存 ====================

    @Test
    void cacheCapsAtConfiguredSizeAndCanBeCleared() {
        DateTimeParser p = parser();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        LocalDateTime base = LocalDateTime.of(2024, 1, 1, 0, 0);
        for (int i = 0; i < 1001; i++) {
            p.parse(base.plusMinutes(i).format(fmt));
        }
        assertEquals(1000, p.getCacheSize(), "LRU 缓存上限应为 1000，避免无限增长");

        p.clearCache();
        assertEquals(0, p.getCacheSize());
    }

    @Test
    void parse_cachesResultAndDoesNotCacheFailures() {
        DateTimeParser p = parser();
        assertNull(p.parse("abc"));
        assertEquals(0, p.getCacheSize(), "解析失败不应写入缓存");

        LocalDateTime expected = LocalDateTime.of(2024, 1, 1, 0, 0);
        assertEquals(expected, p.parse("2024-01-01"));
        assertEquals(expected, p.parse("2024-01-01"), "第二次命中缓存，结果一致");
        assertEquals(1, p.getCacheSize());
    }

    @Test
    void parse_supportsFourteenDigitNumericFormatAndCachesIt() {
        DateTimeParser p = parser();
        LocalDateTime expected = LocalDateTime.of(2020, 7, 25, 16, 15, 52);
        assertEquals(expected, p.parse("20200725161552"));
        assertEquals(expected, p.parse("20200725161552"), "第二次命中缓存，结果一致");
        assertEquals(1, p.getCacheSize());
    }

    @Test
    void parse_rejectsInvalidFourteenDigitDates() {
        DateTimeParser p = parser();
        assertNull(p.parse("20201325161552"), "13 月应返回 null");
        assertNull(p.parse("20200732161552"), "32 日应返回 null");
        assertNull(p.parse("20200230161552"), "2 月 30 日应返回 null");
        assertEquals(0, p.getCacheSize(), "非法日期不应写入缓存");
    }

    @Test
    void parse_returnsNullForNullEmptyAndBlank() {
        DateTimeParser p = parser();
        assertNull(p.parse(null));
        assertNull(p.parse(""));
        assertNull(p.parse("   "));
    }

    private static List<String> timesOf(List<List<String>> rows) {
        List<String> times = new ArrayList<>();
        for (List<String> r : rows) {
            times.add(r.get(TIME_COL));
        }
        return times;
    }
}
