package com.bankflow.io;

import com.bankflow.config.ColumnNameConfig;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.ColumnIndices;
import com.bankflow.util.DataDeduplicator;
import com.bankflow.util.DateTimeParser;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.TimingLogger;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据预处理管道：去重 + 按交易时间排序。
 * 从 AnalysisController 抽取，使 Controller 只保留 UI 事件编排；
 * 后续新增预处理步骤（如表头标准化、脏数据清洗）统一在此扩展。
 */
public class DataPreprocessingPipeline {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(DataPreprocessingPipeline.class);
    private final DataDeduplicator deduplicator = new DataDeduplicator();

    /**
     * 执行预处理：先去重，再按交易时间升序排序（无时间列时跳过排序）。
     *
     * @param data 原始数据（首行为表头），调用方需保证非空且至少含表头
     * @return 处理后的数据。注意去重可能新增"曾用账号"列，调用方应重新读取表头
     */
    public List<List<String>> process(List<List<String>> data) {
        TimingLogger.start("dedup");
        List<List<String>> result = deduplicator.deduplicate(data);
        TimingLogger.stop("dedup", "rows=" + (data.size() - 1) + "->" + (result.size() - 1));
        log.info("预处理完成：去重后 " + result.size() + " 行（含表头）");

        int timeColIdx = ColumnNameConfig.findTimeColumnIndex(result.get(0));
        if (timeColIdx >= 0) {
            TimingLogger.start("sort");
            // 预解析时间键排序：每行仅解析一次，避免比较过程中重复解析（性能优化）
            new DateTimeParser(msg -> {}).sortRowsByTime(result.subList(1, result.size()), timeColIdx);
            TimingLogger.stop("sort", "rows=" + (result.size() - 1));
        } else {
            TimingLogger.record("sort", 0, "rows=" + (result.size() - 1) + " skipped(no time column)");
        }
        return result;
    }

    /**
     * 将预处理后的行数据转换为强类型 {@link TransactionRecord} 列表。
     * 必须在 {@link #process(List)} 之后调用，以保证"曾用账号"列已由去重环节写入。
     *
     * @param data 预处理后的数据（首行为表头）
     * @return 交易列表（不含表头）；解析失败的行会被跳过
     */
    public List<TransactionRecord> toTransactions(List<List<String>> data) {
        List<TransactionRecord> transactions = new ArrayList<>(data.size() - 1);
        if (data.size() <= 1) return transactions;

        ColumnIndices cols = ColumnIndices.fromHeader(data.get(0));
        DateTimeParser timeParser = new DateTimeParser(msg -> {});
        int skippedRows = 0;

        for (int i = 1; i < data.size(); i++) {
            List<String> row = data.get(i);
            try {
                TransactionRecord t = parseTransaction(row, cols, timeParser, i - 1);
                if (t != null) transactions.add(t);
            } catch (Exception e) {
                // 单行解析失败不中断整体转换，但需计数并提示，避免脏行静默丢失
                skippedRows++;
            }
        }
        if (skippedRows > 0) {
            log.warn("TransactionRecord 转换跳过 " + skippedRows + " 行（金额/时间等字段解析失败）");
        }
        log.info("TransactionRecord 转换完成：" + transactions.size() + " 条");
        return transactions;
    }

    private TransactionRecord parseTransaction(List<String> row, ColumnIndices cols, DateTimeParser timeParser,
                                               int sourceRowIndex) {
        String name = get(row, cols.nameIndex);
        String counterparty = get(row, cols.counterpartyNameIndex);
        String amountStr = get(row, cols.amountIndex).replace(",", "").replace("元", "");
        String debitCredit = get(row, cols.debitCreditIndex);
        String timeStr = get(row, cols.timeIndex);
        String summary = get(row, cols.tradeSummaryIndex);
        String tradeType = get(row, cols.tradeTypeIndex);

        String account = get(row, cols.accountIndex);
        String counterpartyAccount = get(row, cols.counterpartyAccountIndex);
        String accountBank = get(row, cols.accountBankIndex);
        String counterpartyBank = get(row, cols.counterpartyBankIndex);
        String balanceStr = get(row, cols.balanceIndex);

        BigDecimal amount = new BigDecimal(amountStr);
        java.time.LocalDateTime time = timeParser.parse(timeStr);
        BigDecimal balance = null;
        if (!balanceStr.isEmpty()) {
            try {
                balance = new BigDecimal(balanceStr.replace(",", "").replace("元", ""));
            } catch (NumberFormatException e) {
                balance = null;
            }
        }

        TransactionRecord record = TransactionRecord.builder()
                .name(name)
                .counterparty(counterparty)
                .amount(amount)
                .debitCredit(debitCredit)
                .time(time)
                .summary(summary)
                .remark(get(row, cols.remarkIndex))
                .merchant(get(row, cols.merchantIndex))
                .tradeType(tradeType)
                .bank(get(row, cols.feedbackUnitIndex))
                .cashFlag(get(row, cols.cashFlagIndex))
                .tradeBranch(get(row, cols.tradeBranchIndex))
                .teller(get(row, cols.tellerIndex))
                .account(account)
                .accountNumber(account)
                .card(get(row, cols.cardIndex))
                .ownAccount(get(row, cols.ownAccountIndex))
                .counterpartyAccount(counterpartyAccount)
                .accountBank(accountBank)
                .counterpartyBank(counterpartyBank)
                .balance(balance)
                .sourceRowIndex(sourceRowIndex)
                .originalRow(row)
                .build();
        record.computeCleanFields();
        return record;
    }

    private static String get(List<String> row, int idx) {
        return idx >= 0 && idx < row.size() ? row.get(idx) : "";
    }
}
