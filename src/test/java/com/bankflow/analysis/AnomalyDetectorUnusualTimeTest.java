package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 非常规时间检测的系统类交易排除规则。
 * 只覆盖本次范围：利息、贷款类、银行内部户/账户类、现有费用类；
 * 理财、生活缴费、工资薪酬不应被误伤。
 */
class AnomalyDetectorUnusualTimeTest {

    private static final LocalDateTime NIGHT = LocalDateTime.of(2025, 3, 1, 23, 30);

    @Test
    void normalNightTransferIsStillFlagged() {
        assertEquals(1, unusualTimeCount(record("跨行转账", "张三", "李四")));
    }

    @Test
    void interestIsExcluded() {
        assertEquals(0, unusualTimeCount(record("活期结息", "张三", "某银行")));
    }

    @Test
    void loanDisbursementIsExcluded() {
        assertEquals(0, unusualTimeCount(record("贷款发放", "张三", "某银行")));
    }

    @Test
    void loanRepaymentIsExcluded() {
        assertEquals(0, unusualTimeCount(record("个人贷款还款", "张三", "某银行")));
    }

    @Test
    void bankInternalAccountIsExcluded() {
        assertEquals(0, unusualTimeCount(record("内部转账", "张三", "银行内部户")));
    }

    @Test
    void accountFeeIsExcluded() {
        assertEquals(0, unusualTimeCount(record("账户管理费", "张三", "某银行")));
    }

    @Test
    void salaryAndWealthAreNotExcluded() {
        assertEquals(1, unusualTimeCount(record("工资代发", "张三", "某公司")));
        assertEquals(1, unusualTimeCount(record("基金申购", "张三", "某基金公司")));
    }

    private int unusualTimeCount(TransactionRecord record) {
        AnomalyDetector detector = new AnomalyDetector();
        detector.init(null);
        AnomalyDetector.AnomalyResult result =
                detector.detectFromRecords(Collections.singletonList(record));
        List<AnomalyDetector.AnomalyTransaction> anomalies = result.getUnusualTimeTransactions();
        return anomalies.size();
    }

    private TransactionRecord record(String summary, String name, String counterparty) {
        return TransactionRecord.builder()
                .name(name)
                .counterparty(counterparty)
                .amount(new BigDecimal("500000"))
                .debitCredit("出")
                .time(NIGHT)
                .tradeType(summary)
                .summary(summary)
                .build();
    }
}
