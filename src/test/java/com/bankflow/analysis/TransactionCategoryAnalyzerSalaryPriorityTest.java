package com.bankflow.analysis;

import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 工资薪酬与家庭往来的优先级：家庭名单里混入企业名时，工资仍要落工资薪酬，
 * 资金往来不得吞掉工资收入。
 */
class TransactionCategoryAnalyzerSalaryPriorityTest {

    private static final String COMPANY = "北京华信投资集团有限公司";

    @Test
    void salaryWinsOverCompanyInFamilySetAndFundFlowStaysAt1141000() {
        List<TransactionRecord> records = new ArrayList<>();
        // 70 笔工资：60 笔月工资 22,000 + 5 笔年终奖 80,000 + 5 笔绩效 60,000 = 2,020,000
        LocalDateTime base = LocalDateTime.of(2021, 1, 8, 9, 0);
        for (int i = 0; i < 60; i++) {
            records.add(rec(COMPANY, "工资", "贷", "22000", base.plusMonths(i)));
        }
        for (int i = 0; i < 5; i++) {
            records.add(rec(COMPANY, "工资", "贷", "80000", base.plusYears(1).plusMonths(i)));
        }
        for (int i = 0; i < 5; i++) {
            records.add(rec(COMPANY, "工资", "贷", "60000", base.plusYears(2).plusMonths(i)));
        }
        // 其余资金往来：自然人净流入 1,141,000
        records.add(rec("刘洋", "转账", "贷", "1300000", base.plusYears(3)));
        records.add(rec("周敏", "转账", "借", "159000", base.plusYears(3).plusDays(1)));

        // 真实多源关系里企业名被误标成「家庭关系」，校验脚本/应用都必须不把它当家庭往来
        Set<String> family = new LinkedHashSet<>(Arrays.asList(COMPANY, "李静"));
        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Collections.emptyList(), family, records, "张伟", null);

        TransactionCategoryAnalyzer.SubStat salary =
                summary.getSub(TransactionCategoryAnalyzer.SUB_SALARY);
        assertEquals(70, salary.transactionCount, "工资笔数应为 70");
        assertMoney("2020000.00", salary.income, "工资转入应为 202 万");

        TransactionCategoryAnalyzer.MajorStat transfer =
                summary.get(TransactionCategoryAnalyzer.MAJOR_TRANSFER);
        assertMoney("1141000.00", transfer.net, "资金往来净额应为 114.1 万");

        TransactionCategoryAnalyzer.SubStat familySub =
                summary.getSub(TransactionCategoryAnalyzer.SUB_FAMILY);
        assertEquals(0, familySub.transactionCount, "企业名不得进入家庭往来");
        assertMoney("0.00", familySub.income, "家庭往来不得吞掉工资");
    }

    @Test
    void salaryRelationshipTypeWinsOverFamilyEvenWithoutSalaryText() {
        Relationship salaryRel = rel(COMPANY, "2020000", "0", TransactionCategoryAnalyzer.SUB_SALARY);
        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Collections.singletonList(salaryRel),
                new LinkedHashSet<>(Collections.singletonList(COMPANY)));

        assertMoney("2020000.00",
                summary.getSub(TransactionCategoryAnalyzer.SUB_SALARY).income,
                "关系类型已判工资时不得被家庭名单覆盖");
        assertMoney("0.00",
                summary.getSub(TransactionCategoryAnalyzer.SUB_FAMILY).income,
                "企业名不得进入家庭往来");
    }

    @Test
    void realFamilyMemberStillFallsIntoFamilyTransfer() {
        Relationship familyRel = rel("李静", "0", "100000", null);
        TransactionCategoryAnalyzer.Summary summary = TransactionCategoryAnalyzer.analyze(
                Collections.singletonList(familyRel),
                new LinkedHashSet<>(Collections.singletonList("李静")));

        assertMoney("100000.00",
                summary.getSub(TransactionCategoryAnalyzer.SUB_FAMILY).expense,
                "自然人家庭成员仍应归家庭往来");
    }

    private static void assertMoney(String expected, BigDecimal actual, String message) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), message + "，实际 " + actual);
    }

    private static Relationship rel(String name, String income, String expense, String type) {
        Relationship r = new Relationship();
        r.setName(name);
        r.setIncomeAmount(new BigDecimal(income));
        r.setExpenseAmount(new BigDecimal(expense));
        r.setTotalAmount(new BigDecimal(income).add(new BigDecimal(expense)));
        r.setTransactionCount(1);
        r.setRelationshipType(type);
        return r;
    }

    private static TransactionRecord rec(String counterparty, String summary,
                                         String debitCredit, String amount, LocalDateTime time) {
        TransactionRecord r = new TransactionRecord();
        r.name = "张伟";
        r.counterparty = counterparty;
        r.summary = summary;
        r.tradeType = summary;
        r.debitCredit = debitCredit;
        r.amount = new BigDecimal(amount);
        r.time = time;
        return r;
    }
}
