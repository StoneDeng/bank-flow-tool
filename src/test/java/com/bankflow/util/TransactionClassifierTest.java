package com.bankflow.util;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TransactionClassifier 方向/现金/金额口径边界测试。
 * 该类是借贷标志与现金交易的唯一出口，此前无用例覆盖。
 */
class TransactionClassifierTest {

    @Test
    void inflowAndOutflowKeywords() {
        assertTrue(TransactionClassifier.isInflow("进"));
        assertTrue(TransactionClassifier.isInflow("收入"));
        assertTrue(TransactionClassifier.isInflow("转入"));
        assertTrue(TransactionClassifier.isInflow("贷"));
        assertTrue(TransactionClassifier.isInflow("存入"));

        assertTrue(TransactionClassifier.isOutflow("出"));
        assertTrue(TransactionClassifier.isOutflow("支出"));
        assertTrue(TransactionClassifier.isOutflow("转出"));
        assertTrue(TransactionClassifier.isOutflow("借"));
        assertTrue(TransactionClassifier.isOutflow("取出"));
    }

    @Test
    void directionIsMutuallyExclusiveForCommonBankValues() {
        assertFalse(TransactionClassifier.isOutflow("收入"), "收入不应被判为流出");
        assertFalse(TransactionClassifier.isInflow("支出"), "支出不应被判为流入");
        assertFalse(TransactionClassifier.isOutflow("贷"), "贷方不应被判为流出");
        assertFalse(TransactionClassifier.isInflow("借"), "借方不应被判为流入");
        assertFalse(TransactionClassifier.isInflow("转出"), "转出不应被判为流入");
        assertFalse(TransactionClassifier.isOutflow("转入"), "转入不应被判为流出");
    }

    @Test
    void blankAndNullDirectionAreNeitherInflowNorOutflow() {
        for (String dc : new String[]{null, "", "   "}) {
            assertFalse(TransactionClassifier.isInflow(dc), "空方向不应判为流入: " + dc);
            assertFalse(TransactionClassifier.isOutflow(dc), "空方向不应判为流出: " + dc);
        }
    }

    @Test
    void directionStringIsTrimmedBeforeMatching() {
        assertTrue(TransactionClassifier.isInflow("  收入  "));
        assertTrue(TransactionClassifier.isOutflow("\t支出\t"));
    }

    @Test
    void debitCreditOfPrefersCleanField() {
        TransactionRecord record = TransactionRecord.builder()
                .debitCredit("  原始方向 ")
                .build();
        assertEquals("原始方向", TransactionClassifier.debitCreditOf(record), "无清洗字段时应回退原始值并 trim");

        record.debitCreditClean = "收入";
        assertEquals("收入", TransactionClassifier.debitCreditOf(record), "存在清洗字段时应优先使用");

        assertEquals("", TransactionClassifier.debitCreditOf(null));
    }

    @Test
    void isCashByFlagTypeAndPreprocessedMarker() {
        assertTrue(TransactionClassifier.isCash(recordWithCashFlag("现金")));
        assertTrue(TransactionClassifier.isCash(recordWithCashFlag("是")));
        assertFalse(TransactionClassifier.isCash(recordWithCashFlag("否")), "现金标志为否不算现金");
        assertFalse(TransactionClassifier.isCash(recordWithCashFlag("")), "空现金标志不算现金");
        assertFalse(TransactionClassifier.isCash(null));
    }

    @Test
    void isCashWhenCashTypeOrMarkerPresent() {
        TransactionRecord byType = TransactionRecord.builder().cashType("取款").build();
        assertTrue(TransactionClassifier.isCash(byType));

        TransactionRecord byMarker = TransactionRecord.builder().isCashTransaction(true).build();
        assertTrue(TransactionClassifier.isCash(byMarker));

        TransactionRecord blankType = TransactionRecord.builder().cashType("   ").build();
        assertFalse(TransactionClassifier.isCash(blankType), "空白现金类型不算现金");
    }

    @Test
    void amountAbsUsesAbsoluteValueAndPreprocessedField() {
        TransactionRecord negative = TransactionRecord.builder().amount(new BigDecimal("-100.50")).build();
        assertEquals(0, TransactionClassifier.amountAbs(negative).compareTo(new BigDecimal("100.50")));

        TransactionRecord noAmount = TransactionRecord.builder().build();
        assertEquals(0, TransactionClassifier.amountAbs(noAmount).compareTo(BigDecimal.ZERO));
        assertEquals(0, TransactionClassifier.amountAbs(null).compareTo(BigDecimal.ZERO));

        TransactionRecord withAbs = TransactionRecord.builder()
                .amount(new BigDecimal("-100"))
                .build();
        withAbs.amountAbs = new BigDecimal("88.88");
        assertEquals(0, TransactionClassifier.amountAbs(withAbs).compareTo(new BigDecimal("88.88")),
                "预处理绝对值应优先");
    }

    private static TransactionRecord recordWithCashFlag(String flag) {
        return TransactionRecord.builder()
                .debitCredit("出")
                .cashFlag(flag)
                .build();
    }
}
