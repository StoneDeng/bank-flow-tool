package com.bankflow.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * DataParser 金额/时间解析边界测试。
 * 该类是异常检测、关联人提取、基础流水分析的统一入口，此前无任何用例覆盖。
 */
class DataParserTest {

    // ==================== 金额解析 ====================

    @Test
    void parseAmount_keepsPrecisionWithoutRounding() {
        // 金额参与后续求和比较，不能在解析阶段被截断
        assertEquals(0, DataParser.parseAmount("100.005").compareTo(new BigDecimal("100.005")));
        assertEquals(0, DataParser.parseAmount("0.01").compareTo(new BigDecimal("0.01")));
        assertEquals(0, DataParser.parseAmount("100.05").compareTo(new BigDecimal("100.05")));
    }

    @Test
    void parseAmount_stripsThousandSeparatorAndYuanSuffix() {
        assertEquals(0, DataParser.parseAmount("1,234.56").compareTo(new BigDecimal("1234.56")));
        assertEquals(0, DataParser.parseAmount("12,345,678.90").compareTo(new BigDecimal("12345678.90")));
        assertEquals(0, DataParser.parseAmount("100元").compareTo(new BigDecimal("100")));
        assertEquals(0, DataParser.parseAmount("1,000元").compareTo(new BigDecimal("1000")));
    }

    @Test
    void parseAmount_handlesSignAndZero() {
        assertEquals(0, DataParser.parseAmount("-100").compareTo(new BigDecimal("-100")));
        assertEquals(0, DataParser.parseAmount("+100").compareTo(new BigDecimal("100")));
        assertEquals(0, DataParser.parseAmount("0").compareTo(BigDecimal.ZERO));
        assertEquals(0, DataParser.parseAmount("0.00").compareTo(BigDecimal.ZERO));
    }

    @Test
    void parseAmount_acceptsScientificNotationAsNumeric() {
        // 部分导出文件用科学计数法表示大额金额
        assertEquals(0, DataParser.parseAmount("1e3").compareTo(new BigDecimal("1000")));
        assertEquals(0, DataParser.parseAmount("1.5E7").compareTo(new BigDecimal("15000000")));
    }

    @Test
    void parseAmount_returnsNullForBlankOrUnparsableInput() {
        assertNull(DataParser.parseAmount(null), "null 输入应返回 null");
        assertNull(DataParser.parseAmount(""), "空串应返回 null");
        assertNull(DataParser.parseAmount("   "), "纯空白应返回 null");
        assertNull(DataParser.parseAmount("元"), "仅单位没有数字应返回 null");
        assertNull(DataParser.parseAmount("abc"), "非数字应返回 null");
        assertNull(DataParser.parseAmount("100.00.00"), "多位小数点应返回 null");
    }

    @Test
    void parseAmount_ignoresCurrencyUnitAnywhere() {
        // 单位只是被剔除，不参与数值判断；避免脏数据直接抛异常
        assertEquals(0, DataParser.parseAmount("元100").compareTo(new BigDecimal("100")));
    }

    // ==================== 时间解析 ====================

    @Test
    void parseTime_supportsDateTimeWithSlashAndDash() {
        LocalDateTime expected = LocalDateTime.of(2024, 1, 5, 12, 30, 45);
        assertEquals(expected, DataParser.parseTime("2024-01-05 12:30:45"));
        assertEquals(expected, DataParser.parseTime("2024/01/05 12:30:45"));
        assertEquals(expected, DataParser.parseTime("  2024-01-05 12:30:45  "), "首尾空白应先 trim");
    }

    @Test
    void parseTime_dateOnlyFallsBackToMidnight() {
        assertEquals(LocalDateTime.of(2024, 1, 5, 0, 0), DataParser.parseTime("2024-01-05"));
    }

    @Test
    void parseTime_supportsFourteenDigitNumericFormat() {
        assertEquals(LocalDateTime.of(2020, 7, 25, 16, 15, 52),
                DataParser.parseTime("20200725161552"));
        assertEquals(LocalDateTime.of(2020, 7, 25, 16, 15, 52),
                DataParser.parseTime("  20200725161552  "), "首尾空白应先 trim");
    }

    @Test
    void parseTime_rejectsInvalidFourteenDigitDates() {
        assertNull(DataParser.parseTime("20201325161552"), "13 月应返回 null");
        assertNull(DataParser.parseTime("20200732161552"), "32 日应返回 null");
        assertNull(DataParser.parseTime("20200230161552"), "2 月 30 日应返回 null");
    }

    @Test
    void parseTime_returnsNullForBlankOrInvalidInput() {
        assertNull(DataParser.parseTime(null));
        assertNull(DataParser.parseTime(""), "空串应返回 null，而不是当前时间");
        assertNull(DataParser.parseTime("   "));
        assertNull(DataParser.parseTime("abc"));
        assertNull(DataParser.parseTime("2024-13-45"), "非法月日应返回 null");
    }

    // ==================== 取值 ====================

    @Test
    void getValue_returnsEmptyForOutOfRangeIndex() {
        assertEquals("100", DataParser.getValue(Arrays.asList("3号", "100"), 1));
        assertEquals("", DataParser.getValue(Arrays.asList("3号", "100"), 2), "越界应返回空串");
        assertEquals("", DataParser.getValue(Arrays.asList("3号", "100"), -1), "负数下标应返回空串");
        assertEquals("", DataParser.getValue(Collections.<String>emptyList(), 0));
    }

    @Test
    void getValue_usesDefaultOnlyForEmptyValue() {
        assertEquals("缺省", DataParser.getValue(Arrays.asList("3号", ""), 1, "缺省"));
        assertEquals("有值", DataParser.getValue(Arrays.asList("3号", "有值"), 1, "缺省"));
        assertEquals("缺省", DataParser.getValue(Arrays.asList("3号"), 5, "缺省"));
    }
}
