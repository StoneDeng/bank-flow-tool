package com.bankflow.analysis;

import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IncomeExpenseAnalyzerTest {

    private IncomeExpenseAnalyzer analyzer;

    @BeforeEach
    void setUp() {
        analyzer = new IncomeExpenseAnalyzer();
    }

    @Test
    void testAnalyze_EmptyRecords() {
        List<TransactionRecord> records = new ArrayList<>();
        assertDoesNotThrow(() -> analyzer.analyze(records));
        
        assertNotNull(analyzer.getIncomeResult());
        assertNotNull(analyzer.getExpenseResult());
        assertEquals(0, analyzer.getIncomeResult().getTotalCount());
        assertEquals(0, analyzer.getExpenseResult().getTotalCount());
        assertEquals(BigDecimal.ZERO, analyzer.getIncomeResult().getTotalAmount());
        assertEquals(BigDecimal.ZERO, analyzer.getExpenseResult().getTotalAmount());
    }

    @Test
    void testAnalyze_NormalRecords() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(createTransaction("张三", "李四", new BigDecimal("1000"), "进", "转账", LocalDateTime.now()));
        records.add(createTransaction("张三", "王五", new BigDecimal("2000"), "进", "转账", LocalDateTime.now()));
        records.add(createTransaction("张三", "超市", new BigDecimal("500"), "出", "消费", LocalDateTime.now()));
        records.add(createTransaction("张三", "餐厅", new BigDecimal("300"), "出", "消费", LocalDateTime.now()));

        assertDoesNotThrow(() -> analyzer.analyze(records));

        IncomeExpenseResult incomeResult = analyzer.getIncomeResult();
        IncomeExpenseResult expenseResult = analyzer.getExpenseResult();

        assertNotNull(incomeResult);
        assertNotNull(expenseResult);
        assertEquals(2, incomeResult.getTotalCount());
        assertEquals(2, expenseResult.getTotalCount());
        assertEquals(new BigDecimal("3000"), incomeResult.getTotalAmount());
        assertEquals(new BigDecimal("800"), expenseResult.getTotalAmount());
    }

    @Test
    void testAnalyze_NullRecord() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(null);
        records.add(createTransaction("张三", "李四", new BigDecimal("1000"), "进", "转账", LocalDateTime.now()));

        assertDoesNotThrow(() -> analyzer.analyze(records));

        assertNotNull(analyzer.getIncomeResult());
        assertEquals(1, analyzer.getIncomeResult().getTotalCount());
    }

    @Test
    void testAnalyze_EmptyTradeType() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(createTransaction("张三", "李四", new BigDecimal("1000"), "进", "", LocalDateTime.now()));
        records.add(createTransaction("张三", "王五", new BigDecimal("2000"), "进", "转账", LocalDateTime.now()));

        assertDoesNotThrow(() -> analyzer.analyze(records));

        IncomeExpenseResult incomeResult = analyzer.getIncomeResult();
        assertNotNull(incomeResult);
        assertEquals(2, incomeResult.getTotalCount());
        assertEquals(1, incomeResult.getTradeTypeStatsMap().size());
        assertTrue(incomeResult.getTradeTypeStatsMap().containsKey("转账"));
    }

    @Test
    void testGetTopNIncomeSources() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(createTransaction("张三", "李四", new BigDecimal("5000"), "进", "转账", LocalDateTime.now()));
        records.add(createTransaction("张三", "王五", new BigDecimal("3000"), "进", "转账", LocalDateTime.now()));
        records.add(createTransaction("张三", "赵六", new BigDecimal("2000"), "进", "转账", LocalDateTime.now()));

        analyzer.analyze(records);

        Map<String, IncomeExpenseResult.CounterpartyStats> top2 = analyzer.getTopNIncomeSources(2);
        assertEquals(2, top2.size());
        assertTrue(top2.containsKey("李四"));
        assertTrue(top2.containsKey("王五"));
    }

    @Test
    void testGetIncomeSourceSheet() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(createTransaction("张三", "李四", new BigDecimal("5000"), "进", "转账", LocalDateTime.now()));
        records.add(createTransaction("张三", "王五", new BigDecimal("3000"), "进", "消费", LocalDateTime.now()));

        analyzer.analyze(records);

        List<List<String>> sheet = analyzer.getIncomeSourceSheet();
        assertNotNull(sheet);
        assertTrue(sheet.size() > 0);
    }

    private TransactionRecord createTransaction(String name, String counterparty, BigDecimal amount, 
            String debitCredit, String tradeType, LocalDateTime time) {
        return TransactionRecord.builder()
                .name(name)
                .counterparty(counterparty)
                .amount(amount)
                .debitCredit(debitCredit)
                .tradeType(tradeType)
                .time(time)
                .build();
    }
}