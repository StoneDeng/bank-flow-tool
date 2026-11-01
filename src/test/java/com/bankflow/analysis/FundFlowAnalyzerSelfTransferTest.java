package com.bankflow.analysis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证 FundFlowAnalyzer.isSelfTransfer 的回退逻辑：
 * 1) 账号齐全：走账号比较路径
 * 2) 账号缺失：回退到姓名比较，并打 warning 日志
 *
 * 因 isSelfTransfer 为 private 方法，使用反射调用。
 */
class FundFlowAnalyzerSelfTransferTest {

    private FundFlowAnalyzer analyzer;
    private Method isSelfTransfer;

    @BeforeEach
    void setUp() throws Exception {
        analyzer = new FundFlowAnalyzer();
        isSelfTransfer = FundFlowAnalyzer.class.getDeclaredMethod(
                "isSelfTransfer", FundFlowAnalyzer.Transaction.class);
        isSelfTransfer.setAccessible(true);
    }

    /** 构造一笔交易，简化字段填充 */
    private FundFlowAnalyzer.Transaction tx(String name, String counterparty,
                                            String account, String counterpartyAccount) {
        return new FundFlowAnalyzer.Transaction(
                name, counterparty, new BigDecimal("100.00"),
                "出", LocalDateTime.now(), "转账",
                account, "银行A", "",
                counterpartyAccount, "银行B");
    }

    private boolean callSelfTransfer(FundFlowAnalyzer.Transaction t) throws Exception {
        return (boolean) isSelfTransfer.invoke(analyzer, t);
    }

    @Test
    void testAccountSame_isSelfTransfer() throws Exception {
        // 本方/对方账号一致 → 走账号路径，判定为自转账
        FundFlowAnalyzer.Transaction t = tx("张三", "张三", "6228 0001", "62280001");
        assertTrue(callSelfTransfer(t), "账号相同应判定为自转账");
    }

    @Test
    void testAccountDifferent_notSelfTransfer() throws Exception {
        // 账号不同 → 走账号路径，非自转账（即使姓名相同）
        FundFlowAnalyzer.Transaction t = tx("张三", "张三", "62280001", "62280002");
        assertFalse(callSelfTransfer(t), "账号不同不应判定为自转账");
    }

    @Test
    void testLocalAccountMissing_fallbackToName_sameName_isSelfTransfer() throws Exception {
        // 本方账号缺失，姓名相同 → 触发回退路径，判定为自转账
        FundFlowAnalyzer.Transaction t = tx("张三", "张三", null, "62280002");
        assertTrue(callSelfTransfer(t), "账号缺失且回退姓名相同时应判定为自转账");
    }

    @Test
    void testCounterpartyAccountMissing_fallbackToName_diffName_notSelfTransfer() throws Exception {
        // 对方账号为空字符串，姓名不同 → 触发回退路径，非自转账
        FundFlowAnalyzer.Transaction t = tx("张三", "李四", "62280001", "   ");
        assertFalse(callSelfTransfer(t), "账号缺失且姓名不同时不应判定为自转账");
    }

    @Test
    void testBothAccountsMissing_fallbackToName_sameName_isSelfTransfer() throws Exception {
        // 双方账号都缺失，姓名相同 → 回退路径
        FundFlowAnalyzer.Transaction t = tx("张三", "张三", "", "");
        assertTrue(callSelfTransfer(t), "双方账号均缺失且姓名相同时应判定为自转账");
    }

    @Test
    void testWhitespaceAccount_normalization() throws Exception {
        // 账号含空格但归一化后相同 → 自转账（验证 replaceAll("\\s+","") 生效）
        FundFlowAnalyzer.Transaction t = tx("张三", "李四", "6228 0001 2345", "6228 0001 2345");
        assertTrue(callSelfTransfer(t), "仅空格差异的账号应判定为自转账");
    }
}
