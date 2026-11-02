package com.bankflow.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Formats 金额格式化测试（第 0 期 0-5）：正/负/零、万元换算边界、null 输入 */
class FormatsTest {

    // ---- 正/负/零 ----

    @Test
    void money_positive_negative_zero() {
        assertEquals("1234.50", Formats.money(new BigDecimal("1234.5")));
        assertEquals("-1234.50", Formats.money(new BigDecimal("-1234.5")));
        assertEquals("0.00", Formats.money(BigDecimal.ZERO));
    }

    @Test
    void money_rounds_half_up() {
        assertEquals("0.01", Formats.money(new BigDecimal("0.005")));
        assertEquals("-0.01", Formats.money(new BigDecimal("-0.005")));
    }

    @Test
    void signedMoney_prefix() {
        assertEquals("+100.00", Formats.signedMoney(new BigDecimal("100")));
        assertEquals("-100.00", Formats.signedMoney(new BigDecimal("-100")));
        assertEquals("0.00", Formats.signedMoney(BigDecimal.ZERO));
    }

    // ---- 万元换算边界 ----

    @Test
    void moneyWan_boundary() {
        assertEquals("1.00", Formats.moneyWan(new BigDecimal("10000")));
        assertEquals("0.00", Formats.moneyWan(new BigDecimal("1")));
        assertEquals("12345.68", Formats.moneyWan(new BigDecimal("123456789")));
        assertEquals("-1.00", Formats.moneyWan(new BigDecimal("-10000")));
    }

    @Test
    void moneyAuto_units() {
        assertEquals("¥500", Formats.moneyAuto(new BigDecimal("500")));
        assertEquals("¥1.23万", Formats.moneyAuto(new BigDecimal("12345")));
        assertEquals("¥2.00亿", Formats.moneyAuto(new BigDecimal("200000000")));
        assertEquals("¥-1.00万", Formats.moneyAuto(new BigDecimal("-10000")));
    }

    /** 逐字符对齐 FundFlowAnalyzer/PathRiskScorer 旧实现：null→""、≥1万→"X.XX万"、否则 toPlainString */
    @Test
    void moneyWanOrPlain_matches_legacy() {
        assertEquals("", Formats.moneyWanOrPlain(null));
        assertEquals("9999.99", Formats.moneyWanOrPlain(new BigDecimal("9999.99")));
        assertEquals("1.00万", Formats.moneyWanOrPlain(new BigDecimal("10000")));
        assertEquals("1.23万", Formats.moneyWanOrPlain(new BigDecimal("12345")));
        assertEquals("-12345", Formats.moneyWanOrPlain(new BigDecimal("-12345")));
    }

    // ---- null 输入 ----

    @Test
    void null_input_returns_placeholder() {
        assertEquals("—", Formats.money(null));
        assertEquals("—", Formats.moneyYuan(null));
        assertEquals("—", Formats.moneyWan(null));
        assertEquals("—", Formats.signedMoney(null));
    }
}
