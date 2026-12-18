package com.bankflow.analysis;

import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.config.ConfigUtils;
import com.bankflow.util.KeywordMatcher;
import com.bankflow.util.DataParser;
import com.bankflow.util.ColumnIndices;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 异常交易检测分析器
 * 用于检测银行流水中的可疑交易模式
 */
public class AnomalyDetector implements Analyzer {
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AnomalyDetector.class);
    
    // 列索引
    private int nameIndex = -1;
    private int accountIndex = -1;
    private int amountIndex = -1;
    private int debitCreditIndex = -1;
    private int timeIndex = -1;
    private int tradeTypeIndex = -1;
    private int cashFlagIndex = -1;
    private int tradeBranchIndex = -1; // 交易网点列索引
    private int tellerIndex = -1; // 交易柜员号列索引
    private int counterpartyNameIndex = -1; // 交易对方名称列索引
    private int tradeTypeCategoryIndex = -1; // 交易类型列索引（如"现金"、"转账"）
    private int feedbackUnitIndex = -1; // 反馈单位（开户行）列索引
    
    // 检测配置
    private BigDecimal largeAmountThreshold;
    private int splittingThreshold; // 拆分交易阈值（分钟）
    private BigDecimal splittingAmountThreshold; // 拆分交易金额阈值
    private BigDecimal cashTransactionThreshold; // 现金交易阈值
    private BigDecimal unusualTimeMinAmount; // 非常规时间最小金额阈值
    private int frequentTransactionThreshold; // 高频交易阈值（笔数/天）
    
    // 缓存的现金交易关键字
    private Set<String> depositKeywords;
    private Set<String> withdrawKeywords;
    
    private String keywordMatchMode;
    
    @Override
    public void clear() {
        nameIndex = -1;
        accountIndex = -1;
        amountIndex = -1;
        debitCreditIndex = -1;
        timeIndex = -1;
        tradeTypeIndex = -1;
        cashFlagIndex = -1;
        tradeBranchIndex = -1;
        tellerIndex = -1;
        counterpartyNameIndex = -1;
        tradeTypeCategoryIndex = -1;
        feedbackUnitIndex = -1;
        depositKeywords = null;
        withdrawKeywords = null;
        keywordMatchMode = null;
    }
    
    /**
     * 初始化分析器
     */
    public void init(List<String> header) {
        ColumnIndices cols = ColumnIndices.fromHeader(header);
        this.nameIndex = cols.nameIndex;
        this.accountIndex = cols.accountIndex;
        this.amountIndex = cols.amountIndex;
        this.debitCreditIndex = cols.debitCreditIndex;
        this.timeIndex = cols.timeIndex;
        this.tradeTypeIndex = cols.tradeSummaryIndex;
        this.cashFlagIndex = cols.cashFlagIndex;
        this.tradeTypeCategoryIndex = cols.tradeTypeIndex;
        this.tradeBranchIndex = cols.tradeBranchIndex;
        this.tellerIndex = cols.tellerIndex;
        this.counterpartyNameIndex = cols.counterpartyNameIndex;
        this.feedbackUnitIndex = cols.feedbackUnitIndex;
        
        // 从配置加载阈值
        this.largeAmountThreshold = BigDecimal.valueOf(ConfigUtils.getAnomalyLargeAmountThreshold());
        this.splittingThreshold = ConfigUtils.getSplittingWindowMinutes();
        this.splittingAmountThreshold = BigDecimal.valueOf(ConfigUtils.getSplittingAmountThreshold());
        this.cashTransactionThreshold = BigDecimal.valueOf(ConfigUtils.getCashAnomalyThreshold());
        this.unusualTimeMinAmount = BigDecimal.valueOf(ConfigUtils.getUnusualTimeMinAmount());
        this.frequentTransactionThreshold = ConfigUtils.getFrequentTransactionThreshold();
        
        // 缓存现金交易关键字
        this.depositKeywords = ConfigUtils.getDepositCashKeywords();
        this.withdrawKeywords = ConfigUtils.getWithdrawCashKeywords();
        this.keywordMatchMode = ConfigUtils.getKeywordMatchMode();
        
        logger.info("异常交易检测分析器初始化完成");
        logger.debug("大额阈值: " + largeAmountThreshold + ", 拆分检测时间窗口: " + splittingThreshold + "分钟, 现金阈值: " + cashTransactionThreshold);
        logger.debug("交易对方名称列索引: " + counterpartyNameIndex);
        logger.debug("交易类型列索引: " + tradeTypeCategoryIndex);
        logger.info("现金交易关键字匹配模式: " + keywordMatchMode);
    }
    
    // ========== 阈值配置方法 ==========
    
    public void setLargeAmountThreshold(BigDecimal threshold) {
        this.largeAmountThreshold = threshold;
    }
    
    public void setSplittingThreshold(int minutes) {
        this.splittingThreshold = minutes;
    }
    
    public void setSplittingAmountThreshold(BigDecimal threshold) {
        this.splittingAmountThreshold = threshold;
    }
    
    public void setCashTransactionThreshold(BigDecimal threshold) {
        this.cashTransactionThreshold = threshold;
    }
    
    public void setFrequentTransactionThreshold(int threshold) {
        this.frequentTransactionThreshold = threshold;
    }
    
    /**
     * 获取交易对方名称列索引
     * @return 列索引
     */
    public int getCounterpartyNameIndex() {
        return counterpartyNameIndex;
    }
    
    /**
     * 获取借贷标志列索引
     * @return 列索引
     */
    public int getDebitCreditIndex() {
        return debitCreditIndex;
    }
    
    /**
     * 获取交易摘要列索引
     * @return 列索引
     */
    public int getTradeTypeIndex() {
        return tradeTypeIndex;
    }
    
    /**
     * 判断是否为现金交易
     * @param tradeTypeCategory 交易类型（如"现金"、"转账"）
     * @param tradeSummary 交易摘要
     * @param cashFlag 现金标志
     * @param bank 交易银行（反馈单位/开户行），用于判断是否采信现金标志列
     * @return true-是现金交易，false-非现金交易
     */
    private boolean isCashTransaction(String tradeTypeCategory, String tradeSummary, String cashFlag, String bank) {
        return isCashTransaction(tradeTypeCategory, tradeSummary, cashFlag, bank,
                depositKeywords, withdrawKeywords, keywordMatchMode);
    }

    /**
     * 现金交易判定的唯一实现：异常交易检测（带 1 万门槛）与交易类型分类（不限金额）共用。
     *
     * @param tradeTypeCategory 交易类型
     * @param tradeSummary      交易摘要
     * @param cashFlag          现金标志
     * @param bank              交易银行（反馈单位/开户行）；命中 cash.ignoreCashFlagBanks 时现金标志分支不生效
     * @param depositKeywords   存现词表（与异常检测同一份配置）
     * @param withdrawKeywords  取现词表（与异常检测同一份配置）
     * @param keywordMatchMode  匹配模式（CONTAINS/EQUALS）
     */
    public static boolean isCashTransaction(String tradeTypeCategory, String tradeSummary, String cashFlag,
                                            String bank, Set<String> depositKeywords, Set<String> withdrawKeywords,
                                            String keywordMatchMode) {
        // 利息类（利息/结息/派息等）是银行付息，不属于现金存取。
        // 前置排除，避免「存款利息」被存现词表「存款」误判；命中后不再走后续任何分支。
        if (containsInterestKeyword(tradeTypeCategory) || containsInterestKeyword(tradeSummary)) {
            return false;
        }
        // 部分银行（如兴业）的现金标志列不可靠，几乎全量标「现金交易」；
        // 命中 cash.ignoreCashFlagBanks 的银行，现金标志分支按不成立处理，其它判定保持原样。
        boolean ignoreCashFlag = isIgnoreCashFlagBank(bank);
        // 交易类型/摘要已写明贷款类文本时，现金标志不作为现金判定依据，交由后续贷款分类识别。
        // 只屏蔽现金标志，存现/取现关键词命中的记录仍按现金处理。
        boolean loanText = containsLoanText(tradeTypeCategory) || containsLoanText(tradeSummary);
        boolean transferTradeType = false;
        // 交易类型列直接标注"现金"（trim + contains 双重保护）
        if (tradeTypeCategory != null) {
            String trimmed = tradeTypeCategory.trim();
            if ("现金".equals(trimmed) || trimmed.contains("现金")) {
                return true;
            }
            // 卡存/卡取：通过ATM/自助设备存取现金，属于现金交易
            if (trimmed.contains("卡存") || trimmed.contains("卡取")) {
                return true;
            }
            // 交易类型写「转账」时不能直接排除：不少银行把现金存取也标成转账，
            // 摘要仍写着「现金支取/现金存入/ATM取款」。这里只记下标记，
            // 等摘要侧的信用卡/通知存款排除做完，再看摘要是否明确是存取现。
            if (trimmed.contains("转账") || trimmed.contains("转帐")) {
                transferTradeType = true;
            }
        }
        // 摘要含"转账/转帐"（如"转帐存入"）时，仅凭现金标志判断，不走关键词匹配
        if (tradeSummary != null && (tradeSummary.contains("转账") || tradeSummary.contains("转帐"))) {
            return !ignoreCashFlag && !loanText && ("是".equals(cashFlag) || (cashFlag != null && cashFlag.contains("现金交易")));
        }
        // 信用卡相关交易不属于现金交易（如"信用卡存款"实为还款/转账）
        if (tradeSummary != null && tradeSummary.contains("信用卡")) {
            return false;
        }
        // 通知存款相关操作不属于现金交易（如"通知存款开户"、"通知存款自动转存"）
        if (tradeSummary != null && tradeSummary.contains("通知存款")) {
            return false;
        }
        // "存入"单独精确匹配（避免"转账存入"等被CONTAINS误命中）
        boolean exactDepositMatch = tradeSummary != null && "存入".equals(tradeSummary.trim());
        if (transferTradeType) {
            // 交易类型写「转账」时，只认摘要里的现金专属字样（现金/现钞/ATM/自助存取设备/柜台/存现/取现/卡存卡取），
            // 不用整张存现词表，避免「转账存款」这类普通转账被误判成现金。
            // 「自助」只认指向现金设备的完整短语，不能用裸词：否则「无卡自助消费」「自助缴费」「自助充值」
            // 这类消费语义会被误判成现金存取。
            boolean cashSpecific = tradeSummary != null && (
                    tradeSummary.contains("现金") || tradeSummary.contains("现钞")
                            || tradeSummary.contains("ATM") || tradeSummary.contains("ＡＴＭ")
                            || tradeSummary.contains("自助存款") || tradeSummary.contains("自助取款")
                            || tradeSummary.contains("自助设备") || tradeSummary.contains("自助柜员机")
                            || tradeSummary.contains("自助终端存款") || tradeSummary.contains("自助存入")
                            || tradeSummary.contains("自助取出")
                            || tradeSummary.contains("柜台")
                            || tradeSummary.contains("柜面") || tradeSummary.contains("存现")
                            || tradeSummary.contains("取现") || tradeSummary.contains("取款")
                            || tradeSummary.contains("卡存") || tradeSummary.contains("卡取")
                            || ((tradeSummary.contains("支取")) && (tradeSummary.contains("现金")
                                    || tradeSummary.contains("ATM") || tradeSummary.contains("ＡＴＭ"))));
            return cashSpecific
                    || (!ignoreCashFlag && !loanText && ("是".equals(cashFlag)
                            || (cashFlag != null && cashFlag.contains("现金交易"))));
        }
        return exactDepositMatch ||
               KeywordMatcher.matches(tradeSummary, depositKeywords, keywordMatchMode) ||
               KeywordMatcher.matches(tradeSummary, withdrawKeywords, keywordMatchMode) ||
               (!ignoreCashFlag && !loanText && ("是".equals(cashFlag)
                       || (cashFlag != null && cashFlag.contains("现金交易"))));
    }

    /** 该笔交易银行是否命中 cash.ignoreCashFlagBanks（银行名关键词包含匹配，空名单恒为 false） */
    private static boolean isIgnoreCashFlagBank(String bank) {
        if (bank == null || bank.trim().isEmpty()) return false;
        String text = bank.trim().toLowerCase();
        for (String keyword : ConfigUtils.getCashIgnoreFlagBanks()) {
            if (!keyword.isEmpty() && text.contains(keyword.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    /** 交易类型/摘要是否命中利息类排除词表（前置排除利息，避免「存款利息」被存现关键词误判） */
    private static boolean containsInterestKeyword(String text) {
        return KeywordMatcher.matches(text, ConfigUtils.getInterestExcludeKeywords());
    }

    /** 交易类型/摘要是否写明贷款类文本（用于屏蔽不可靠的现金标志） */
    private static boolean containsLoanText(String text) {
        if (text == null || text.isEmpty()) return false;
        return text.contains("贷款") || text.contains("放款")
                || text.contains("按揭") || text.contains("还贷");
    }
    
    /**
     * 检测所有异常交易
     * @param data 交易数据（不含表头）
     * @return 异常交易结果
     */
    public AnomalyResult detectAllAnomalies(List<List<String>> data) {
        AnomalyResult result = new AnomalyResult();
        
        // 预解析一次，多次使用
        List<TransactionRecord> parsedRecords = new ArrayList<>();
        Map<String, List<TransactionRecord>> transactionsByAccount = new HashMap<>();
        Map<String, Map<String, Integer>> dailyCounts = new HashMap<>();
        
        int _sampleCount = 0;
        int _cashCount = 0;
        for (int i = 0; i < data.size(); i++) {
            List<String> row = data.get(i);
            if (i == 0) continue; // 跳过表头
            try {
                String name = getValue(row, nameIndex);
                String accountNumber = getValue(row, accountIndex);
                BigDecimal amount = parseAmount(row);
                LocalDateTime time = parseTime(getValue(row, timeIndex));
                String tradeType = getValue(row, tradeTypeIndex);
                String cashFlag = getValue(row, cashFlagIndex);
                String tradeTypeCategory = getValue(row, tradeTypeCategoryIndex);
                String tradeBranch = getValue(row, tradeBranchIndex);
                String teller = getValue(row, tellerIndex);
                String counterparty = getValue(row, counterpartyNameIndex);
                String debitCreditFlag = getValue(row, debitCreditIndex);
                String bank = getValue(row, feedbackUnitIndex);

                // 采样日志：前10行打印交易类型列值，帮助排查
                if (_sampleCount < 10) {
                    logger.debug("采样[" + _sampleCount + "] 交易类型='" + tradeTypeCategory + "', 交易摘要='" + tradeType + "', 现金标志='" + cashFlag + "'");
                    _sampleCount++;
                }

                if (name != null && !name.trim().isEmpty() && amount != null && time != null) {
                    boolean isCash = isCashTransaction(tradeTypeCategory, tradeType, cashFlag, bank);
                    if (isCash) _cashCount++;

                    TransactionRecord record = TransactionRecord.builder()
                            .name(name)
                            .accountNumber(accountNumber)
                            .counterparty(counterparty)
                            .amount(amount)
                            .time(time)
                            .tradeType(tradeType)
                            .tradeBranch(tradeBranch)
                            .teller(teller)
                            .debitCredit(debitCreditFlag)
                            .isCashTransaction(isCash)
                            .originalRow(row)
                            .sourceRowIndex(i - 1)
                            .build();
                    
                    parsedRecords.add(record);
                    
                    // 为拆分交易检测准备数据
                    if (!isCash) {
                        String groupKey = (accountNumber != null && !accountNumber.trim().isEmpty()) 
                            ? accountNumber.trim() 
                            : name;
                        transactionsByAccount.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(record);
                    }
                    
                    // 为高频交易检测准备数据
                    if (!isCash) {
                        String date = time.toLocalDate().toString();
                        dailyCounts.computeIfAbsent(name, k -> new HashMap<>())
                            .merge(date, 1, Integer::sum);
                    }
                }
            } catch (Exception e) {
                logger.debug("交易解析失败: " + e.getMessage());
            }
        }
        
        logger.info("解析完成: 总记录数=" + parsedRecords.size() + ", 现金交易数=" + _cashCount + ", 交易类型列索引=" + tradeTypeCategoryIndex);

        return runDetection(parsedRecords, transactionsByAccount, dailyCounts);
    }

    /**
     * 直接消费已解析的 TransactionRecord 列表（来自 DataPreprocessingPipeline），跳过 rawData 解析。
     * 适用于 store 已缓存 deduplicatedTransactions 的场景。
     */
    public AnomalyResult detectFromRecords(List<TransactionRecord> records) {
        List<TransactionRecord> parsedRecords = new ArrayList<>();
        Map<String, List<TransactionRecord>> transactionsByAccount = new HashMap<>();
        Map<String, Map<String, Integer>> dailyCounts = new HashMap<>();

        int cashCount = 0;
        for (TransactionRecord record : records) {
            if (record == null || record.name == null || record.name.trim().isEmpty()
                    || record.amount == null || record.time == null) continue;

            // 重新计算现金标志（Pipeline 产出的 record 不含业务判断）
            record.isCashTransaction = isCashTransaction(record.tradeType, record.summary, record.cashFlag, record.bank);
            if (record.isCashTransaction) cashCount++;

            parsedRecords.add(record);

            // 拆分交易分组
            if (!record.isCashTransaction) {
                String groupKey = (record.accountNumber != null && !record.accountNumber.trim().isEmpty())
                        ? record.accountNumber.trim() : record.name;
                transactionsByAccount.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(record);
            }

            // 高频交易统计
            if (!record.isCashTransaction) {
                String dayKey = record.time.toLocalDate().toString();
                dailyCounts.computeIfAbsent(record.name, k -> new HashMap<>())
                        .merge(dayKey, 1, Integer::sum);
            }
        }

        logger.info("从 TransactionRecord 构建完成: 总记录数=" + parsedRecords.size() + ", 现金交易数=" + cashCount);
        return runDetection(parsedRecords, transactionsByAccount, dailyCounts);
    }

    /** 执行五大异常检测逻辑（解析阶段与检测阶段分离后的共用入口） */
    private AnomalyResult runDetection(List<TransactionRecord> parsedRecords,
                                       Map<String, List<TransactionRecord>> transactionsByAccount,
                                       Map<String, Map<String, Integer>> dailyCounts) {
        AnomalyResult result = new AnomalyResult();

        // 1. 检测大额交易
        List<AnomalyTransaction> largeAmountAnomalies = detectLargeAmountTransactionsOptimized(parsedRecords);
        result.getLargeAmountTransactions().addAll(largeAmountAnomalies);

        // 2. 检测拆分交易
        List<AnomalyTransaction> splittingAnomalies = detectSplittingTransactionsOptimized(transactionsByAccount);
        result.getSplittingTransactions().addAll(splittingAnomalies);

        // 3. 检测非常规时间交易
        List<AnomalyTransaction> unusualTimeAnomalies = detectUnusualTimeTransactionsOptimized(parsedRecords);
        result.getUnusualTimeTransactions().addAll(unusualTimeAnomalies);

        // 4. 检测现金交易
        List<AnomalyTransaction> cashAnomalies = detectCashTransactionAnomaliesOptimized(parsedRecords);
        result.getCashTransactionAnomalies().addAll(cashAnomalies);

        // 5. 检测高频交易
        List<AnomalyTransaction> frequentAnomalies = detectFrequentTransactionsOptimized(parsedRecords, dailyCounts);
        result.getFrequentTransactions().addAll(frequentAnomalies);

        logger.info("异常检测完成，共发现 " + result.getTotalAnomalyCount() + " 条异常交易");
        return result;
    }
    
    // ========== 优化后的检测方法（使用预解析数据） ==========
    
    private List<AnomalyTransaction> detectLargeAmountTransactionsOptimized(List<TransactionRecord> records) {
        List<AnomalyTransaction> anomalies = new ArrayList<>();
        
        for (TransactionRecord record : records) {
            if (!record.isCashTransaction() && record.getAmount().abs().compareTo(largeAmountThreshold) > 0) {
                AnomalyTransaction anomaly = createAnomalyFromRecord(record, "大额交易", 
                    "非现金交易金额超过阈值：" + largeAmountThreshold + "元");
                if (anomaly != null) {
                    anomalies.add(anomaly);
                }
            }
        }
        
        anomalies.sort((a, b) -> b.getAmount().abs().compareTo(a.getAmount().abs()));
        logger.debug("大额交易检测完成，发现 " + anomalies.size() + " 条");
        return anomalies;
    }
    
    private List<AnomalyTransaction> detectSplittingTransactionsOptimized(Map<String, List<TransactionRecord>> transactionsByAccount) {
        List<AnomalyTransaction> anomalies = new ArrayList<>();

        for (Map.Entry<String, List<TransactionRecord>> entry : transactionsByAccount.entrySet()) {
            List<TransactionRecord> records = entry.getValue();
            records.sort(Comparator.comparing(r -> r.getTime()));

            // 已报告窗口覆盖的源数据行：固定步长滑窗下相邻窗口高度重叠，靠它避免重复报告
            Set<Integer> reportedRowIndices = new HashSet<>();

            for (int i = 0; i < records.size(); i++) {
                TransactionRecord firstRecord = records.get(i);
                String targetCounterparty = firstRecord.getCounterparty();
                
                // 对方为空时不做拆分检测（无法确定是否为同一对方，容易误判）
                if (targetCounterparty == null || targetCounterparty.trim().isEmpty()) {
                    continue;
                }
                
                LocalDateTime windowStart = firstRecord.getTime();
                LocalDateTime windowEnd = windowStart.plusMinutes(splittingThreshold);
                boolean isIncome = firstRecord.isIncome();
                
                BigDecimal windowTotal = BigDecimal.ZERO;
                List<TransactionRecord> windowTransactions = new ArrayList<>();
                
                for (int j = i; j < records.size(); j++) {
                    TransactionRecord r = records.get(j);
                    if (r.getTime().isBefore(windowEnd)) {
                        String rCounterparty = r.getCounterparty();
                        boolean rIsIncome = r.isIncome();
                        
                        if (targetCounterparty.equals(rCounterparty) && isIncome == rIsIncome) {
                            windowTotal = windowTotal.add(r.getAmount().abs());
                            windowTransactions.add(r);
                        }
                    } else {
                        break;
                    }
                }
                
                if (windowTransactions.size() >= 2 && windowTotal.compareTo(splittingAmountThreshold) > 0) {
                    // 窗口内交易全部已被上次窗口报告过则跳过，否则相邻窗口会把同一组交易反复上报
                    boolean allReported = true;
                    for (TransactionRecord r : windowTransactions) {
                        if (!reportedRowIndices.contains(r.getSourceRowIndex())) { allReported = false; break; }
                    }
                    if (allReported) {
                        continue;
                    }
                    AnomalyTransaction anomaly = new AnomalyTransaction();
                    anomaly.setAmount(windowTotal);
                    anomaly.setTime(windowStart);
                    anomaly.setName(windowTransactions.get(0).getName());
                    anomaly.setCounterparty(targetCounterparty);
                    anomaly.setDebitCredit(firstRecord.getDebitCredit());
                    anomaly.setAnomalyType("拆分交易");
                    anomaly.setDescription("在" + splittingThreshold + "分钟内向同一对方" + 
                        (targetCounterparty != null ? "(" + targetCounterparty + ")" : "") + 
                        "发生" + windowTransactions.size() + "笔交易，累计金额" + windowTotal + 
                        "元，疑似拆分规避大额监控");
                    anomaly.setRelatedTransactions(windowTransactions.stream()
                        .map(TransactionRecord::getOriginalRow)
                        .collect(Collectors.toList()));
                    anomaly.setRelatedSourceRowIndices(windowTransactions.stream()
                        .map(TransactionRecord::getSourceRowIndex)
                        .collect(Collectors.toList()));
                    if (!windowTransactions.isEmpty()) {
                        anomaly.setOriginalRow(windowTransactions.get(0).getOriginalRow());
                        anomaly.setSourceRowIndex(windowTransactions.get(0).getSourceRowIndex());
                    }
                    anomalies.add(anomaly);
                    // 固定步长滑窗（每次 i++），记录本次窗口已覆盖的行，供后续窗口去重
                    for (TransactionRecord r : windowTransactions) {
                        reportedRowIndices.add(r.getSourceRowIndex());
                    }
                }
            }
        }
        
        anomalies.sort((a, b) -> b.getAmount().compareTo(a.getAmount()));
        logger.debug("拆分交易检测完成，发现 " + anomalies.size() + " 组");
        return anomalies;
    }
    
    private List<AnomalyTransaction> detectUnusualTimeTransactionsOptimized(List<TransactionRecord> records) {
        List<AnomalyTransaction> anomalies = new ArrayList<>();
        
        for (TransactionRecord record : records) {
            if (record.isCashTransaction()) {
                continue;
            }
            
            LocalDateTime time = record.getTime();
            if (time.getHour() == 0 && time.getMinute() == 0 && time.getSecond() == 0) {
                continue;
            }
            
            if (isSystemAutoTransaction(record)) {
                continue;
            }
            
            int hour = time.getHour();
            if (hour >= 22 || hour < 6) {
                if (record.getAmount().abs().compareTo(unusualTimeMinAmount) >= 0) {
                    String reason = "深夜交易（" + hour + ":00-" + (hour + 1) + ":00）";
                    AnomalyTransaction anomaly = createAnomalyFromRecord(record, "非常规时间交易", reason);
                    if (anomaly != null) {
                        anomalies.add(anomaly);
                    }
                }
            }
        }
        
        logger.debug("非常规时间交易检测完成，发现 " + anomalies.size() + " 条");
        return anomalies;
    }
    
    /**
     * 系统类交易识别：仅用于非常规时间检测。
     * 原有规则只读交易类型，现增量补充摘要/备注/商户/对手方，覆盖利息、贷款、银行内部户与账户类。
     * 理财类、生活缴费、工资薪酬不在排除范围内。
     */
    private boolean isSystemAutoTransaction(TransactionRecord record) {
        if (record == null) {
            return false;
        }
        String text = (safeText(record.getTradeType()) + "|"
                + safeText(record.getSummary()) + "|"
                + safeText(record.getRemark()) + "|"
                + safeText(record.merchant) + "|"
                + safeText(record.getCounterparty())).toLowerCase();
        // 原有规则保持不变
        return text.contains("利息") ||
               text.contains("结息") ||
               text.contains("股息") ||
               text.contains("分红") ||
               text.contains("手续费") ||
               text.contains("年费") ||
               text.contains("管理费") ||
               text.contains("代扣") ||
               text.contains("自动") ||
               text.contains("清算") ||
               text.contains("结算") ||
               text.contains("转账费") ||
               text.contains("工本费") ||
               text.contains("服务费") ||
               // 利息类增量
               text.contains("红利") ||
               text.contains("派息") ||
               // 贷款类六个子类（含发放与还本付息）
               text.contains("贷款") ||
               text.contains("放款") ||
               text.contains("还款") ||
               text.contains("还本") ||
               text.contains("还息") ||
               text.contains("付息") ||
               text.contains("按揭") ||
               text.contains("房贷") ||
               text.contains("车贷") ||
               text.contains("经营贷") ||
               text.contains("消费贷") ||
               text.contains("信用卡还款") ||
               // 银行内部户 / 账户类增量
               text.contains("内部户") ||
               text.contains("过渡户") ||
               text.contains("账户管理费") ||
               text.contains("账户维护费") ||
               text.contains("短信费");
    }

    private static String safeText(String value) {
        return value == null ? "" : value;
    }
    
    private List<AnomalyTransaction> detectCashTransactionAnomaliesOptimized(List<TransactionRecord> records) {
        List<AnomalyTransaction> anomalies = new ArrayList<>();
        
        // 1. 先构建多笔现金分组，找出会被合并检测覆盖的交易
        Map<String, List<TransactionRecord>> dailyCashDeposits = new HashMap<>();
        Map<String, List<TransactionRecord>> dailyCashWithdrawals = new HashMap<>();
        for (TransactionRecord record : records) {
            if (record.isCashTransaction() && record.getTime() != null) {
                String key = record.getName() + "_" + record.getTime().toLocalDate();
                if (record.isIncome()) {
                    dailyCashDeposits.computeIfAbsent(key, k -> new ArrayList<>()).add(record);
                } else if (record.isExpense()) {
                    dailyCashWithdrawals.computeIfAbsent(key, k -> new ArrayList<>()).add(record);
                }
            }
        }
        
        // 收集会被合并检测覆盖的交易（同一人同一天≥2笔且合计超阈值）
        // 使用IdentityHashMap避免TransactionRecord.equals基于未赋值的recordId导致所有记录被视为相同
        Set<TransactionRecord> coveredByMultiCash = Collections.newSetFromMap(new IdentityHashMap<>());
        collectCoveredRecords(dailyCashDeposits, coveredByMultiCash);
        collectCoveredRecords(dailyCashWithdrawals, coveredByMultiCash);
        
        // 2. 单笔大额现金交易检测（跳过已被合并检测覆盖的交易）
        for (TransactionRecord record : records) {
            if (record.isCashTransaction() && record.getAmount().abs().compareTo(cashTransactionThreshold) > 0) {
                // 如果该交易属于一个多笔合并组，跳过单笔检测（由合并检测统一报告）
                if (coveredByMultiCash.contains(record)) {
                    continue;
                }
                AnomalyTransaction anomaly = createAnomalyFromRecord(record, "现金交易", 
                    "现金交易金额超过阈值: " + cashTransactionThreshold + "元");
                if (anomaly != null) {
                    anomalies.add(anomaly);
                }
            }
        }
        
        // 3. 多笔现金存取检测（包含所有交易，包括超单笔阈值的）
        detectMultiCashAnomalies(dailyCashDeposits, anomalies, "存款");
        detectMultiCashAnomalies(dailyCashWithdrawals, anomalies, "取款");
        
        anomalies.sort((a, b) -> b.getAmount().abs().compareTo(a.getAmount().abs()));
        logger.debug("现金交易检测完成，发现 " + anomalies.size() + " 条");
        return anomalies;
    }
    
    /**
     * 收集会被合并检测覆盖的交易记录
     */
    private void collectCoveredRecords(Map<String, List<TransactionRecord>> dailyCashMap, Set<TransactionRecord> covered) {
        for (List<TransactionRecord> dailyRecords : dailyCashMap.values()) {
            if (dailyRecords.size() >= 2) {
                BigDecimal totalAmount = dailyRecords.stream()
                    .map(r -> r.getAmount().abs())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (totalAmount.compareTo(cashTransactionThreshold) > 0) {
                    covered.addAll(dailyRecords);
                }
            }
        }
    }
    
    /**
     * 多笔现金存取检测公共方法
     * @param dailyCashMap 按“姓名_日期”分组的每日现金交易
     * @param anomalies 异常结果列表（直接追加）
     * @param cashType 现金类型描述（"存款"或"取款"）
     */
    private void detectMultiCashAnomalies(Map<String, List<TransactionRecord>> dailyCashMap,
                                          List<AnomalyTransaction> anomalies, String cashType) {
        for (Map.Entry<String, List<TransactionRecord>> entry : dailyCashMap.entrySet()) {
            List<TransactionRecord> dailyRecords = entry.getValue();
            if (dailyRecords.size() >= 2) {
                BigDecimal totalAmount = dailyRecords.stream()
                    .map(r -> r.getAmount().abs())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (totalAmount.compareTo(cashTransactionThreshold) > 0) {
                    // 每组只创建一个汇总 AnomalyTransaction
                    TransactionRecord first = dailyRecords.get(0);
                    AnomalyTransaction anomaly = new AnomalyTransaction();
                    anomaly.setName(first.getName());
                    anomaly.setAmount(totalAmount); // 金额设为合计金额
                    anomaly.setTime(first.getTime());
                    anomaly.setAnomalyType("现金交易");
                    anomaly.setDescription("当日" + dailyRecords.size() + "笔现金" + cashType + "，合计" + totalAmount + "元，疑似拆分" + cashType);
                    anomaly.setCounterparty(first.getCounterparty());
                    anomaly.setDebitCredit(first.getDebitCredit());
                    anomaly.setTradeBranch(first.getTradeBranch());
                    anomaly.setTeller(first.getTeller());
                    anomaly.setOriginalRow(first.getOriginalRow());
                    anomaly.setSourceRowIndex(first.getSourceRowIndex());
                    // 存储每笔明细的原始数据，用于双击查看详情
                    anomaly.setRelatedTransactions(dailyRecords.stream()
                        .map(TransactionRecord::getOriginalRow)
                        .collect(Collectors.toList()));
                    anomaly.setRelatedSourceRowIndices(dailyRecords.stream()
                        .map(TransactionRecord::getSourceRowIndex)
                        .collect(Collectors.toList()));
                    // 设置合计金额，用于风险等级计算
                    anomaly.setGroupTotalAmount(totalAmount);
                    anomalies.add(anomaly);
                }
            }
        }
    }
    
    private List<AnomalyTransaction> detectFrequentTransactionsOptimized(List<TransactionRecord> records, Map<String, Map<String, Integer>> dailyCounts) {
        List<AnomalyTransaction> anomalies = new ArrayList<>();
        
        Map<String, Map<String, BigDecimal>> dailyAmounts = new HashMap<>();
        for (TransactionRecord record : records) {
            if (record.isCashTransaction()) {
                continue;
            }
            String name = record.getName();
            LocalDateTime time = record.getTime();
            if (name != null && time != null) {
                String date = time.toLocalDate().toString();
                dailyAmounts.computeIfAbsent(name, k -> new HashMap<>())
                    .merge(date, record.getAmount() != null ? record.getAmount().abs() : BigDecimal.ZERO, BigDecimal::add);
            }
        }
        
        for (Map.Entry<String, Map<String, Integer>> entry : dailyCounts.entrySet()) {
            String name = entry.getKey();
            Map<String, BigDecimal> amounts = dailyAmounts.get(name);
            for (Map.Entry<String, Integer> dateEntry : entry.getValue().entrySet()) {
                if (dateEntry.getValue() > frequentTransactionThreshold) {
                    AnomalyTransaction anomaly = new AnomalyTransaction();
                    anomaly.setName(name);
                    anomaly.setAnomalyType("高频交易");
                    BigDecimal totalAmount = amounts != null ? amounts.getOrDefault(dateEntry.getKey(), BigDecimal.ZERO) : BigDecimal.ZERO;
                    anomaly.setAmount(totalAmount);
                    anomaly.setDescription("在" + dateEntry.getKey() + "当天发生" + 
                        dateEntry.getValue() + "笔交易，交易频率异常");
                    anomalies.add(anomaly);
                }
            }
        }
        
        logger.debug("高频交易检测完成，发现 " + anomalies.size() + " 条");
        return anomalies;
    }
    
    private AnomalyTransaction createAnomalyFromRecord(TransactionRecord record, String type, String description) {
        try {
            AnomalyTransaction anomaly = new AnomalyTransaction();
            anomaly.setName(record.getName());
            anomaly.setAmount(record.getAmount());
            anomaly.setTime(record.getTime());
            anomaly.setAnomalyType(type);
            anomaly.setDescription(description);
            anomaly.setCounterparty(record.getCounterparty());
            anomaly.setDebitCredit(record.getDebitCredit());
            anomaly.setTradeBranch(record.getTradeBranch());
            anomaly.setTeller(record.getTeller());
            anomaly.setOriginalRow(record.getOriginalRow());
            anomaly.setSourceRowIndex(record.getSourceRowIndex());
            return anomaly;
        } catch (Exception e) {
            return null;
        }
    }
    
    
    private BigDecimal parseAmount(List<String> row) {
        return DataParser.parseAmount(DataParser.getValue(row, amountIndex));
    }
    
    private LocalDateTime parseTime(String timeStr) {
        return DataParser.parseTime(timeStr);
    }
    
    private String getValue(List<String> row, int index) {
        return DataParser.getValue(row, index);
    }
    
    /**
     * 异常交易结果
     */
    public static class AnomalyResult {
        private List<AnomalyTransaction> largeAmountTransactions = new ArrayList<>();
        private List<AnomalyTransaction> splittingTransactions = new ArrayList<>();
        private List<AnomalyTransaction> unusualTimeTransactions = new ArrayList<>();
        private List<AnomalyTransaction> cashTransactionAnomalies = new ArrayList<>();
        private List<AnomalyTransaction> frequentTransactions = new ArrayList<>();
        
        public int getTotalAnomalyCount() {
            return largeAmountTransactions.size() + splittingTransactions.size() + 
                   unusualTimeTransactions.size() + cashTransactionAnomalies.size() +
                   frequentTransactions.size();
        }
        
        // Getters
        public List<AnomalyTransaction> getLargeAmountTransactions() { return largeAmountTransactions; }
        public List<AnomalyTransaction> getSplittingTransactions() { return splittingTransactions; }
        public List<AnomalyTransaction> getUnusualTimeTransactions() { return unusualTimeTransactions; }
        public List<AnomalyTransaction> getCashTransactionAnomalies() { return cashTransactionAnomalies; }
        public List<AnomalyTransaction> getFrequentTransactions() { return frequentTransactions; }
    }
    
    /**
     * 异常交易
     */
    public static class AnomalyTransaction {
        private String name;
        private BigDecimal amount;
        private LocalDateTime time;
        private String anomalyType;
        private String description;
        private List<String> originalRow;
        private List<List<String>> relatedTransactions;
        private String riskLevel;
        private String counterparty;
        private String debitCredit; // 借贷标志（进/出），用于叠加层方向展示与筛选
        private String tradeBranch; // 交易网点（现金交易时展示）
        private String teller; // 交易柜员号（现金交易时展示）
        private BigDecimal groupTotalAmount; // 多笔合并时的合计金额（用于风险等级计算）
        private int sourceRowIndex = -1; // 在 deduplicatedData 中的行号（0基，不含表头），-1表示未知
        private List<Integer> relatedSourceRowIndices; // 拆分交易等场景下所有相关行的局部行号列表

        // Getters and Setters
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public BigDecimal getAmount() { return amount; }
        public void setAmount(BigDecimal amount) { this.amount = amount; }
        public LocalDateTime getTime() { return time; }
        public void setTime(LocalDateTime time) { this.time = time; }
        public String getAnomalyType() { return anomalyType; }
        public void setAnomalyType(String anomalyType) { this.anomalyType = anomalyType; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<String> getOriginalRow() { return originalRow; }
        public void setOriginalRow(List<String> originalRow) { this.originalRow = originalRow; }
        public List<List<String>> getRelatedTransactions() { return relatedTransactions; }
        public void setRelatedTransactions(List<List<String>> relatedTransactions) { this.relatedTransactions = relatedTransactions; }
        public String getRiskLevel() { return riskLevel; }
        public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
        public String getCounterparty() { return counterparty; }
        public void setCounterparty(String counterparty) { this.counterparty = counterparty; }
        public String getDebitCredit() { return debitCredit; }
        public void setDebitCredit(String debitCredit) { this.debitCredit = debitCredit; }
        public String getTradeBranch() { return tradeBranch; }
        public void setTradeBranch(String tradeBranch) { this.tradeBranch = tradeBranch; }
        public String getTeller() { return teller; }
        public void setTeller(String teller) { this.teller = teller; }
        public BigDecimal getGroupTotalAmount() { return groupTotalAmount; }
        public void setGroupTotalAmount(BigDecimal groupTotalAmount) { this.groupTotalAmount = groupTotalAmount; }
        public int getSourceRowIndex() { return sourceRowIndex; }
        public void setSourceRowIndex(int sourceRowIndex) { this.sourceRowIndex = sourceRowIndex; }
        public List<Integer> getRelatedSourceRowIndices() { return relatedSourceRowIndices; }
        public void setRelatedSourceRowIndices(List<Integer> relatedSourceRowIndices) { this.relatedSourceRowIndices = relatedSourceRowIndices; }
    }

    @Override
    public String getName() {
        return "异常交易检测";
    }

    @Override
    public AnalysisResult analyze(List<List<String>> data, AnalysisContext context) {
        AnalysisResult result = new AnalysisResult("异常交易检测");
        
        if (context != null) {
            if (context.getAmountThreshold() != null) {
                this.largeAmountThreshold = context.getAmountThreshold();
            }
            if (context.getCashThreshold() != null) {
                this.cashTransactionThreshold = context.getCashThreshold();
            }
            if (context.getSplittingTimeThreshold() > 0) {
                this.splittingThreshold = context.getSplittingTimeThreshold();
            }
            if (context.getSplittingAmountThreshold() != null) {
                this.splittingAmountThreshold = context.getSplittingAmountThreshold();
            }
        }
        
        AnomalyResult anomalyResult = detectAllAnomalies(data);
        result.setRecordCount(anomalyResult.getTotalAnomalyCount());
        
        List<List<String>> exportData = new ArrayList<>();
        exportData.add(Arrays.asList(
            "异常类型", "风险等级", "交易金额", "借贷标志", "交易时间", "关键信息", "描述"
        ));
        
        result.setExportData(exportData);
        
        StringBuilder summary = new StringBuilder();
        summary.append("【异常交易检测】\n");
        summary.append("  发现异常：").append(anomalyResult.getTotalAnomalyCount()).append(" 条\n");
        result.setSummary(summary.toString());
        
        return result;
    }

    @Override
    public List<List<String>> getExportData() {
        return new ArrayList<>();
    }
}
