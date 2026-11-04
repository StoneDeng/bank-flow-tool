package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 表驱动验证 FundPath.isCircular：
 * 1) 三段环路：张三→王五→赵六→张三（回到起点账号）→ 循环
 * 2) 自环（两段折返）：张三→王五→张三 → 循环
 * 3) 无环路：张三→王五→赵六→钱七 → 不循环
 */
class FundFlowAnalyzerCircularTest {

    private static final String TARGET = "张三";
    private static final BigDecimal ANCHOR_THRESHOLD = new BigDecimal("100000");

    private static final List<String> HEADERS = Arrays.asList(
            ("名称,反馈单位,查询卡号,本方账号,本方卡号,交易类型,借贷标志,币种,交易金额,交易余额,"
                    + "交易时间,交易对方名称,交易对方账号,交易对方账号开户行,交易摘要,交易网点名称,"
                    + "现金标志,商户名称,交易柜员号,备注,曾用账号").split(","));

    private TransactionRecord rec(String name, String counterparty, String debitCredit,
                                  String time, String account, String counterpartyAccount) {
        TransactionRecord r = new TransactionRecord();
        r.name = name;
        r.counterparty = counterparty;
        r.amount = new BigDecimal("100000");
        r.debitCredit = debitCredit;
        r.time = LocalDateTime.parse(time);
        r.tradeType = "转账";
        r.account = account;
        r.counterpartyAccount = counterpartyAccount;
        r.previousAccounts = new ArrayList<>();
        r.computeCleanFields();
        return r;
    }

    private List<FundFlowAnalyzer.FundPath> analyze(List<TransactionRecord> records) {
        FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
        analyzer.init(HEADERS);
        return analyzer.analyzeFullChainFromRecords(records, TARGET, 3, ANCHOR_THRESHOLD);
    }

    private boolean hasCircularPath(List<FundFlowAnalyzer.FundPath> paths) {
        return paths.stream().anyMatch(FundFlowAnalyzer.FundPath::isCircular);
    }

    /** 锚点：张三收到李四 10 万；下游由各场景补充 */
    private List<TransactionRecord> baseRecords() {
        List<TransactionRecord> records = new ArrayList<>();
        records.add(rec(TARGET, "李四", "进", "2026-01-01T10:00", "T1", "L1"));
        return records;
    }

    @Test
    void testThreeNodeCycle_marksCircular() {
        List<TransactionRecord> records = baseRecords();
        records.add(rec(TARGET, "王五", "出", "2026-01-02T10:00", "T1", "W1"));
        records.add(rec("王五", "赵六", "出", "2026-01-03T10:00", "W1", "Z1"));
        records.add(rec("赵六", TARGET, "出", "2026-01-04T10:00", "Z1", "T1"));

        List<FundFlowAnalyzer.FundPath> paths = analyze(records);
        assertFalse(paths.isEmpty(), "三段环路应产出至少一条资金链路");
        assertTrue(hasCircularPath(paths), "资金回流到起点账号应标记为循环路径");
    }

    @Test
    void testSelfLoop_marksCircular() {
        List<TransactionRecord> records = baseRecords();
        records.add(rec(TARGET, "王五", "出", "2026-01-02T10:00", "T1", "W1"));
        records.add(rec("王五", TARGET, "出", "2026-01-03T10:00", "W1", "T1"));

        List<FundFlowAnalyzer.FundPath> paths = analyze(records);
        assertFalse(paths.isEmpty(), "两段折返应产出至少一条资金链路");
        assertTrue(hasCircularPath(paths), "直接折返到起点账号应标记为循环路径");
    }

    @Test
    void testNoCycle_doesNotMarkCircular() {
        List<TransactionRecord> records = baseRecords();
        records.add(rec(TARGET, "王五", "出", "2026-01-02T10:00", "T1", "W1"));
        records.add(rec("王五", "赵六", "出", "2026-01-03T10:00", "W1", "Z1"));
        records.add(rec("赵六", "钱七", "出", "2026-01-04T10:00", "Z1", "Q1"));

        List<FundFlowAnalyzer.FundPath> paths = analyze(records);
        assertFalse(paths.isEmpty(), "无环路场景仍应产出资金链路");
        assertFalse(hasCircularPath(paths), "资金未回流起点账号时不应标记循环路径");
    }
}
