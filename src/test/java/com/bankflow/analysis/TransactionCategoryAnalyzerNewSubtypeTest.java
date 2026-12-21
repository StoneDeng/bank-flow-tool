package com.bankflow.analysis;

import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.DateTimeParser;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransactionCategoryAnalyzerNewSubtypeTest {

    @Test
    void newIncomeAndLoanInterestSubtypesAreRecognizedByTextAndDirection() {
        assertEquals(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME,
                subtype("XX银行", false, "结息"));
        assertEquals(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME,
                subtype("XX银行", false, "存款利息"));
        // 投资收益子类已移除：能识别证券/基金/信托机构的回落理财类
        assertEquals(TransactionCategoryAnalyzer.SUB_SECURITIES,
                subtype("XX证券", false, "分红"));
        assertEquals(TransactionCategoryAnalyzer.SUB_SECURITIES,
                subtype("XX基金", false, "基金收益"));
        assertEquals(TransactionCategoryAnalyzer.MAJOR_PENDING,
                TransactionCategoryAnalyzer.majorOf(subtype("XX银行", false, "理财收益")));
        assertEquals(TransactionCategoryAnalyzer.SUB_RENT_INCOME,
                subtype("XX物业", false, "租金"));
        assertEquals(TransactionCategoryAnalyzer.SUB_OPERATING_INCOME,
                subtype("XX公司", false, "货款"));
        assertEquals(TransactionCategoryAnalyzer.SUB_LOAN_INTEREST,
                subtype("XX银行", true, "贷款利息"));
        assertEquals(TransactionCategoryAnalyzer.SUB_LOAN_INTEREST,
                subtype("XX银行", true, "罚息"));
    }

    @Test
    void reverseOrPrincipalKeywordsDoNotLeakIntoIncomeOrInterest() {
        assertNotEquals(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME,
                subtype("XX银行", true, "利息支出"));
        assertNotEquals(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME,
                subtype("XX银行", false, "贷款利息"));
        assertEquals(TransactionCategoryAnalyzer.SUB_SECURITIES,
                subtype("XX证券", false, "赎回款"));
        assertNotEquals(TransactionCategoryAnalyzer.SUB_RENT_INCOME,
                subtype("XX公司", true, "租金支出"));
        assertNotEquals(TransactionCategoryAnalyzer.SUB_OPERATING_INCOME,
                subtype("XX公司", true, "经营贷"));
        assertNotEquals(TransactionCategoryAnalyzer.SUB_LOAN_INTEREST,
                subtype("XX银行", false, "贷款利息"));
    }

    @Test
    void livingConsumptionExcludesAssetPurchaseAndOtherInflowExcludesLegalIncome() {
        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Arrays.asList(
                        rel("XX置业有限公司", "0", "200000"),
                        rel("超市", "0", "50000"),
                        rel("XX银行", "0", "8000"),
                        rel("XX银行", "5000", "0"),
                        rel("XX公司", "4000", "0"),
                        rel("某公司", "7000", "0")),
                null,
                Arrays.asList(
                        rec("XX置业有限公司", "购房款", "借", "200000"),
                        rec("超市", "日常消费", "借", "50000"),
                        rec("XX银行", "贷款利息", "借", "8000"),
                        rec("XX银行", "结息", "贷", "5000"),
                        rec("XX公司", "货款", "贷", "4000"),
                        rec("某公司", "转账", "贷", "7000")),
                "张三",
                null);

        TransactionCategoryAnalyzer.PeriodStat year = summary.yearStats.get(0);
        // 生活消费只算 5 万，房产 20 万进资产购置，不进 consumeExpense
        assertEquals(new BigDecimal("50000"), year.consumeExpense);
        assertEquals(new BigDecimal("200000"),
                year.subCells.get(TransactionCategoryAnalyzer.SUB_HOUSING).expense);
        assertEquals(new BigDecimal("5000"),
                year.subCells.get(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME).income);
        assertEquals(new BigDecimal("8000"),
                year.subCells.get(TransactionCategoryAnalyzer.SUB_LOAN_INTEREST).expense);
        assertEquals(new BigDecimal("4000"),
                year.subCells.get(TransactionCategoryAnalyzer.SUB_OPERATING_INCOME).income);
        // 利息/经营收入是合法收入，不应再被当成“其他流入”；只剩机构 7000 属其他流入
        assertEquals(new BigDecimal("7000"), year.otherInflow());
    }

    @Test
    void emptyCounterpartyTextKeywordsBeatMissingBucket() {
        // 空对手方先按摘要文本定性；尾随空格、全角空格、制表符、字符间全角空格都要能命中
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "", "年终奖                              0");
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "", "  年终奖  ");
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "", "\u3000年终奖\u3000");
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "", "\t年终奖\t");
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "", "年\u3000终\u3000奖");
        assertClassified(TransactionCategoryAnalyzer.SUB_SALARY, "京:金融街储蓄所", "年终奖                              0");
        // 文本认不出时才落「对手方缺失」
        assertClassified(TransactionCategoryAnalyzer.SUB_MISSING_PARTY, "", "普通转账");
    }

    @Test
    void fourteenDigitNumericTimeFeedsPerRecordCategoryAmounts() {
        TransactionRecord record = rec("高欣", "转账", "贷", "465000");
        record.time = new DateTimeParser(null).parse("20200725161552");
        assertEquals(LocalDateTime.of(2020, 7, 25, 16, 15, 52), record.time,
                "14 位纯数字时间应能解析为逐笔记录时间");

        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Collections.emptyList(), null, Collections.singletonList(record));

        assertTrue(summary.totalIncome.signum() > 0, "时间可解析后逐笔分类应产生非 0 金额");
        assertEquals(new BigDecimal("465000"), summary.totalIncome);
        assertTrue(summary.majors.stream().anyMatch(m -> m.income.signum() > 0),
                "六类中应至少有一类累计到非 0 收入");
    }

    private static void assertClassified(String expected, String counterparty, String summary) {
        TransactionCategoryAnalyzer.Summary result = TransactionCategoryAnalyzer.analyze(
                Collections.emptyList(), null,
                Collections.singletonList(rec(counterparty, summary, "贷", "88750.2")));
        assertEquals(expected, result.yearStats.get(0).records.get(0).sub);
    }

    private static String subtype(String name, boolean outflow, String text) {
        return TransactionCategoryAnalyzer.subTypeOf(name, null, outflow,
                null, null, false, false, false, text);
    }

    private static Relationship rel(String name, String income, String expense) {
        Relationship r = new Relationship();
        r.setName(name);
        r.setIncomeAmount(new BigDecimal(income));
        r.setExpenseAmount(new BigDecimal(expense));
        r.setTotalAmount(new BigDecimal(income).add(new BigDecimal(expense)));
        r.setTransactionCount(1);
        return r;
    }

    private static TransactionRecord rec(String counterparty, String summary,
                                         String debitCredit, String amount) {
        TransactionRecord r = new TransactionRecord();
        r.name = "张三";
        r.counterparty = counterparty;
        r.summary = summary;
        r.tradeType = summary;
        r.debitCredit = debitCredit;
        r.amount = new BigDecimal(amount);
        r.time = LocalDateTime.of(2021, 6, 1, 0, 0);
        return r;
    }
}
