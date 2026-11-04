package com.bankflow.analysis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 表驱动验证 FundFlowAnalyzer.isSuspectedBackflow：
 * 1) 对方账号命中路径中间节点 → 疑似回流
 * 2) 命中中间节点的曾用账号 → 疑似回流
 * 3) 命中起点账号 → 不算疑似回流（循环检测已覆盖）
 * 4) 未命中 / 路径不足 2 步 / 账号为空 → 不算疑似回流
 *
 * 因 isSuspectedBackflow 为 private 方法，使用反射调用。
 */
class FundFlowAnalyzerBackflowTest {

    private FundFlowAnalyzer analyzer;
    private Method isSuspectedBackflow;

    @BeforeEach
    void setUp() throws Exception {
        analyzer = new FundFlowAnalyzer();
        isSuspectedBackflow = FundFlowAnalyzer.class.getDeclaredMethod(
                "isSuspectedBackflow", String.class, FundFlowAnalyzer.FundPath.class);
        isSuspectedBackflow.setAccessible(true);
    }

    private FundFlowAnalyzer.Transaction tx(String name, String counterparty,
                                            String account, String previousAccounts) {
        return new FundFlowAnalyzer.Transaction(
                name, counterparty, new BigDecimal("10000"),
                "出", LocalDateTime.of(2026, 1, 2, 10, 0), "转账",
                account, "银行A", previousAccounts,
                "CP-" + account, "银行B");
    }

    private FundFlowAnalyzer.FundPath path(FundFlowAnalyzer.Transaction... steps) {
        FundFlowAnalyzer.FundPath p = new FundFlowAnalyzer.FundPath();
        for (FundFlowAnalyzer.Transaction step : steps) {
            p.addStep(step);
        }
        return p;
    }

    private boolean call(String cpAccount, FundFlowAnalyzer.FundPath p) throws Exception {
        return (boolean) isSuspectedBackflow.invoke(analyzer, cpAccount, p);
    }

    @Test
    void testHitMiddleNodeAccount_isBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null), tx("乙", "丙", "B1", null));
        assertTrue(call("B1", p), "对方账号命中路径中间节点应标记疑似回流");
    }

    @Test
    void testHitPreviousAccountOfMiddleNode_isBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null),
                tx("乙", "丙", "B1", "OLD-B1"));
        assertTrue(call("OLD-B1", p), "对方账号命中中间节点曾用账号应标记疑似回流");
    }

    @Test
    void testHitStartAccount_isNotBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null), tx("乙", "丙", "B1", null));
        assertFalse(call("A1", p), "起点账号由循环检测处理，不应重复标记疑似回流");
    }

    @Test
    void testNoAccountMatch_isNotBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null), tx("乙", "丙", "B1", null));
        assertFalse(call("C9", p));
    }

    @Test
    void testPathTooShort_isNotBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null));
        assertFalse(call("A1", p), "路径不足 2 步时没有中间节点可命中");
    }

    @Test
    void testNullOrEmptyAccount_isNotBackflow() throws Exception {
        FundFlowAnalyzer.FundPath p = path(tx("甲", "乙", "A1", null), tx("乙", "丙", "B1", null));
        assertFalse(call(null, p));
        assertFalse(call("", p));
    }
}
