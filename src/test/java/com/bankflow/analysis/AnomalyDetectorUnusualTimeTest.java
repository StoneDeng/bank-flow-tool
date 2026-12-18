package com.bankflow.analysis;

import com.bankflow.config.ConfigUtils;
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

    // ==================== 时间窗口边界（22:00 ~ 次日 06:00） ====================

    @Test
    void windowStartsAt2200Inclusive() {
        assertEquals(0, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 21, 59, 59)),
                "21:59:59 不在窗口内");
        assertEquals(1, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 22, 0, 0)),
                "22:00:00 是窗口左端点，应命中");
    }

    @Test
    void windowEndsAt0600Exclusive() {
        assertEquals(1, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 5, 59, 59)),
                "05:59:59 仍在窗口内");
        assertEquals(0, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 6, 0, 0)),
                "06:00:00 已出窗口");
    }

    @Test
    void midnightZeroTimestampIsTreatedAsUnknownTime() {
        assertEquals(0, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 0, 0, 0)),
                "00:00:00 视为缺失时间，是常见补零值，不应报异常");
        assertEquals(1, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 0, 0, 1)),
                "00:00:01 是真实时间，应命中窗口");
    }

    @Test
    void cashTransactionIsExcludedFromUnusualTime() {
        // 现金存取另有专门检测，避免同一笔重复计入两类异常
        assertEquals(0, unusualTimeCountAt(LocalDateTime.of(2025, 3, 1, 23, 0, 0), "ATM取现"));
    }

    // ==================== 金额阈值边界 ====================

    @Test
    void amountThresholdBoundary() {
        BigDecimal threshold = BigDecimal.valueOf(ConfigUtils.getUnusualTimeMinAmount());
        LocalDateTime night = LocalDateTime.of(2025, 3, 1, 23, 0);

        assertEquals(1, unusualTimeCountAt(night, threshold.toPlainString(), "跨行转账"),
                "金额等于阈值应命中");
        assertEquals(0, unusualTimeCountAt(night, threshold.subtract(new BigDecimal("0.01")).toPlainString(), "跨行转账"),
                "金额低于阈值 1 分钱不应命中");
    }

    private int unusualTimeCountAt(LocalDateTime time) {
        return unusualTimeCountAt(time, "500000", "跨行转账");
    }

    private int unusualTimeCountAt(LocalDateTime time, String tradeType) {
        return unusualTimeCountAt(time, "500000", tradeType);
    }

    private int unusualTimeCountAt(LocalDateTime time, String amount, String tradeType) {
        TransactionRecord record = TransactionRecord.builder()
                .name("张三")
                .counterparty("李四")
                .amount(new BigDecimal(amount))
                .debitCredit("出")
                .time(time)
                .tradeType(tradeType)
                .summary(tradeType)
                .build();
        AnomalyDetector detector = new AnomalyDetector();
        detector.init(null);
        return detector.detectFromRecords(Collections.singletonList(record))
                .getUnusualTimeTransactions().size();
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
