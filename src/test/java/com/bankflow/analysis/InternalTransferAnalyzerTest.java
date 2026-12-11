package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 本人账户互转：配对成功后被分类器剔除，不得进入任何大类或子类。 */
class InternalTransferAnalyzerTest {

    @Test
    void pairedOwnTransfersAreExcludedFromCategorySummary() {
        LocalDateTime day = LocalDateTime.of(2024, 3, 12, 10, 0);
        TransactionRecord in = rec("A1", "A2", "贷", "50000", day.plusHours(1));
        TransactionRecord out = rec("A2", "A1", "借", "50000", day);
        List<TransactionRecord> records = Arrays.asList(in, out);

        InternalTransferAnalyzer.Result result = InternalTransferAnalyzer.analyze("张伟", records);
        assertEquals(1, result.getPairs().size(), "同日同额、对手账号互指应配对");
        assertTrue(result.internalInflowSet().contains(in));
        assertTrue(result.internalOutflowSet().contains(out));

        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Collections.emptyList(), null, records, "张伟", result);
        assertEquals(1, summary.excludedInflowCount, "互转流入腿应单独记账");
        assertEquals(1, summary.excludedOutflowCount, "互转流出腿应单独记账");
        assertMoney("50000.00", summary.excludedInflow);
        assertMoney("50000.00", summary.excludedOutflow);
        // 互转不得进入资金往来
        assertMoney("0.00", summary.get(TransactionCategoryAnalyzer.MAJOR_TRANSFER).net);
        assertEquals(0,
                summary.getSub(TransactionCategoryAnalyzer.SUB_NATURAL).transactionCount,
                "互转不得进入自然人往来");
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "实际 " + actual);
    }

    private static TransactionRecord rec(String account, String counterpartyAccount,
                                         String debitCredit, String amount, LocalDateTime time) {
        TransactionRecord r = new TransactionRecord();
        r.name = "张伟";
        r.account = account;
        r.counterparty = "张伟";
        r.counterpartyAccount = counterpartyAccount;
        r.debitCredit = debitCredit;
        r.summary = "本人账户互转";
        r.tradeType = "转账";
        r.amount = new BigDecimal(amount);
        r.time = time;
        return r;
    }
}
