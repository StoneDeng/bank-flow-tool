package com.bankflow.analysis;

import com.bankflow.exception.AnalysisException;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.config.ConfigUtils;
import com.bankflow.util.KeywordMatcher;
import com.bankflow.util.DataParser;
import com.bankflow.util.ColumnIndexFinder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class BasicFlowAnalyzer implements BankFlowAnalyzer {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(BasicFlowAnalyzer.class);

    // 分析结果存储
    private Map<String, Map<String, Object>> analysisResult = new LinkedHashMap<>();
    private Map<String, NameAllStats> nameAllStatsMap = new LinkedHashMap<>();
    private GlobalSummary globalSummary = new GlobalSummary();
    private BigDecimal amountThreshold = BigDecimal.valueOf(10000.0);

    // 明细数据（资金流向、关联人、异常检测由其他分析器管理）
    private List<List<String>> fundFlowResult;
    private List<List<String>> relationshipResult;
    private List<List<String>> anomalyResult;

    // 进度更新器
    private BiConsumer<Integer, String> progressUpdater;

    // 从配置文件加载存取现关键字（配置化管理）
    private static final Set<String> DEPOSIT_CASH_KEYWORDS = ConfigUtils.getDepositCashKeywords();
    private static final Set<String> WITHDRAW_CASH_KEYWORDS = ConfigUtils.getWithdrawCashKeywords();
    private static final String KEYWORD_MATCH_MODE = ConfigUtils.getKeywordMatchMode();

    // 时间解析缓存相关配置（parallelStream 并发读写，必须用线程安全 Map）
    private Map<String, String> timeParseCache = new ConcurrentHashMap<>(1000);
    
    @Override
    public void clear() {
        analysisResult.clear();
        nameAllStatsMap.clear();
        globalSummary = new GlobalSummary();
        fundFlowResult = null;
        relationshipResult = null;
        anomalyResult = null;
        timeParseCache.clear();
        progressUpdater = null;
    }

    // ==================== 对象复用优化 ====================
    // ThreadLocal 复用 StringBuilder，减少对象创建
    private static final ThreadLocal<StringBuilder> STRING_BUILDER_THREAD_LOCAL = 
        ThreadLocal.withInitial(() -> new StringBuilder(128));
    
    // ThreadLocal 复用 List<String>，减少对象创建
    private static final ThreadLocal<List<String>> ROW_LIST_THREAD_LOCAL = 
        ThreadLocal.withInitial(() -> new ArrayList<>(32));

    // 预编译年月格式器（避免逐行重复创建 DateTimeFormatter）
    private static final DateTimeFormatter YEAR_MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    // 常量定义，避免魔法字符串
    private static final String DIRECTION_IN = "进";
    private static final String DIRECTION_OUT = "出";
    private static final String CASH_FLAG_YES = "是";
    private static final String CASH_TYPE_DEPOSIT = "存现";
    private static final String CASH_TYPE_WITHDRAW = "取现";

    // BigDecimal 常量
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal ONE_THOUSAND = new BigDecimal("1000");
    private static final BigDecimal FIVE_THOUSAND = new BigDecimal("5000");
    private static final BigDecimal TEN_THOUSAND = new BigDecimal("10000");

    static {
        logger.debug("=== 关键字配置信息 ===");
        logger.debug("存现关键字数量：" + DEPOSIT_CASH_KEYWORDS.size() + "个");
        logger.debug("取现关键字数量：" + WITHDRAW_CASH_KEYWORDS.size() + "个");
        logger.debug("关键字匹配模式：" + KEYWORD_MATCH_MODE);
        logger.debug("=== 去重配置信息 ===");
        logger.debug("固定去重字段：" + ConfigUtils.getDeduplicationFields());
    }

    @Override
    public void setAmountThreshold(double amountThreshold) {
        this.amountThreshold = BigDecimal.valueOf(amountThreshold);
        logger.debug("已设置大额筛选阈值：" + this.amountThreshold + "元");
    }
    


    @Override
    public void setFundFlowResult(List<List<String>> fundFlowResult) {
        this.fundFlowResult = fundFlowResult;
        logger.debug("资金流向分析结果已设置，记录数：" + (fundFlowResult != null ? fundFlowResult.size() : 0));
    }

    @Override
    public List<List<String>> getFundFlowResult() {
        return fundFlowResult;
    }
    
    @Override
    public List<FundFlowAnalyzer.FundPath> getFundPaths() {
        return new ArrayList<>();
    }
    
    @Override
    public void setRelationshipResult(List<List<String>> relationshipResult) {
        this.relationshipResult = relationshipResult;
        logger.debug("关联人分析结果已设置，记录数：" + (relationshipResult != null ? relationshipResult.size() : 0));
    }

    @Override
    public List<List<String>> getRelationshipResult() {
        return relationshipResult;
    }

    @Override
    public void setAnomalyResult(List<List<String>> anomalyResult) {
        this.anomalyResult = anomalyResult;
        logger.debug("异常交易检测结果已设置，记录数：" + (anomalyResult != null ? anomalyResult.size() : 0));
    }

    @Override
    public List<List<String>> getAnomalyResult() {
        return anomalyResult;
    }

    @Override
    public List<List<String>> getIncomeSourceSheet() {
        return new ArrayList<>();
    }

    @Override
    public List<List<String>> getExpenseSheet() {
        return new ArrayList<>();
    }

    @Override
    public List<List<String>> getIncomeExpenseCombinedSheet() {
        return new ArrayList<>();
    }

    @Override
    public void setIncomeExpenseResult(Map<String, BigDecimal> incomeSourceMap, Map<String, BigDecimal> expenseMap) {
    }

    @Override
    public void setProgressUpdater(BiConsumer<Integer, String> updater) {
        this.progressUpdater = updater;
    }

    /**
     * 核心分析入口（优化后）
     * 将原有的超大方法拆分为多个职责单一的小方法
     */
    @Override
    public void analyzeWithProgress(List<List<String>> mergedData) {
        long startTime = System.currentTimeMillis();
        
        // 步骤1：初始化
        initializeAnalysis();
        
        // 步骤2：数据校验和去重
        List<List<String>> deduplicatedData = validateAndDeduplicate(mergedData);
        if (deduplicatedData == null) return;
        
        // 步骤3：解析表头
        HeaderInfo headerInfo = parseHeader(deduplicatedData.get(0));
        if (headerInfo == null) return;
        
        // 步骤4：并行处理数据行
        processDataRowsParallel(deduplicatedData, headerInfo);
        
        // 步骤5：整合结果
        buildAnalysisResult();
        
        long endTime = System.currentTimeMillis();
        logger.info("分析完成，耗时：" + (endTime - startTime) + "ms");
    }

    /**
     * 核心分析入口（TransactionRecord 版本）
     * 直接消费已解析的强类型交易记录，避免重复解析 rawData。
     */
    public void analyzeFromRecords(List<TransactionRecord> records) {
        long startTime = System.currentTimeMillis();

        initializeAnalysis();

        if (records == null || records.isEmpty()) {
            logger.error("分析数据为空");
            updateProgress(-1, "分析数据为空");
            return;
        }

        processRecordsParallel(records);

        buildAnalysisResult();

        long endTime = System.currentTimeMillis();
        logger.info("分析完成（TransactionRecord），耗时：" + (endTime - startTime) + "ms");
    }

    /**
     * 并行处理 TransactionRecord 列表
     */
    private void processRecordsParallel(List<TransactionRecord> records) {
        int totalDataRows = records.size();
        logger.debug("待分析数据行数：" + totalDataRows);
        updateProgress(10, "待分析数据" + totalDataRows + "行");

        final Object globalLock = new Object();

        // 周期性进度上报：每约 1/8 行数发一次，避免大数据处理期间进度条长时间不动
        final int totalRows = totalDataRows;
        final AtomicInteger processedCount = new AtomicInteger(0);
        final int reportStep = Math.max(1, totalRows / 8);

        Map<String, RowStats> parallelStats = records.parallelStream()
            .map(record -> {
                int done = processedCount.incrementAndGet();
                if (done % reportStep == 0) {
                    updateProgress(10 + (int) (done * 78L / totalRows), "已分析" + done + "/" + totalRows + "行");
                }
                return processRecordParallel(record, globalLock);
            })
            .filter(Optional::isPresent)
            .map(Optional::get)
            .collect(Collectors.toMap(
                RowStats::getName,
                stats -> stats,
                this::mergeRowStats
            ));

        parallelStats.forEach((name, rowStats) ->
            nameAllStatsMap.merge(name, rowStats.getNameStats(), this::mergeNameStats));

        updateProgress(90, "数据行处理完成");
    }

    /**
     * 处理单条 TransactionRecord（并行版本）
     * 字段映射：record.summary=交易摘要（原 tradeType 变量），record.tradeType=交易类型（原 tradeTypeCategory）
     */
    private Optional<RowStats> processRecordParallel(TransactionRecord record, Object globalLock) {
        try {
            RowStats stats = new RowStats();

            String name = cleanData(record.name);
            if (name.isEmpty()) {
                return Optional.empty();
            }

            String debitCreditFlag = cleanData(record.debitCredit);
            String summary = cleanData(record.summary);              // 交易摘要（原 tradeType）
            String tradeTypeCategory = cleanData(record.tradeType);  // 交易类型（原 tradeTypeCategory）
            String cashFlag = cleanData(record.cashFlag);

            BigDecimal originalAmount = record.amount;
            if (originalAmount == null) {
                return Optional.empty();
            }

            BigDecimal correctedAmount = correctAmount(originalAmount, debitCreditFlag);

            NameAllStats nameStats = new NameAllStats(name);
            stats.setName(name);
            stats.setNameStats(nameStats);

            updateBasicStatsParallel(nameStats, debitCreditFlag, correctedAmount, globalLock);

            if (record.time != null) {
                String yearMonth = record.time.format(YEAR_MONTH_FORMATTER);
                applyTimeStats(nameStats, yearMonth, debitCreditFlag, correctedAmount);
            }

            updateRangeStats(nameStats, originalAmount, debitCreditFlag);

            processCashTransactionParallel(nameStats, tradeTypeCategory, summary, cashFlag,
                debitCreditFlag, correctedAmount, globalLock);

            processLargeAmountParallel(nameStats, correctedAmount, globalLock);

            return Optional.of(stats);
        } catch (Exception e) {
            logger.debug("处理行时发生异常：" + e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 步骤1：初始化分析器
     */
    private void initializeAnalysis() {
        nameAllStatsMap.clear();
        globalSummary = new GlobalSummary();
        analysisResult.clear();
        timeParseCache.clear();
        logger.debug("分析器初始化完成");
        updateProgress(2, "分析器初始化完成");
    }

    /**
     * 步骤2：数据校验和准备
     * 数据已在Controller层完成去重和曾用账号列添加
     */
    private List<List<String>> validateAndDeduplicate(List<List<String>> mergedData) {
        if (mergedData == null || mergedData.size() <= 1) {
            logger.error("分析数据为空或只有表头");
            updateProgress(-1, "分析数据为空或只有表头");
            return null;
        }

        logger.debug("数据准备完成：行数" + mergedData.size());
        updateProgress(5, "数据准备完成，待分析数据" + (mergedData.size() - 1) + "行");
        
        return mergedData;
    }

    /**
     * 步骤3：解析表头信息
     */
    private HeaderInfo parseHeader(List<String> header) {
        HeaderInfo info = new HeaderInfo();
        
        info.nameIndex = ColumnIndexFinder.findColumnIndex(header, "名称");
        info.feedbackUnitIndex = ColumnIndexFinder.findColumnIndex(header, "反馈单位");
        info.amountIndex = ColumnIndexFinder.findColumnIndex(header, "交易金额");
        info.debitCreditIndex = ColumnIndexFinder.findColumnIndex(header, "借贷标志");
        info.tradeTypeIndex = ColumnIndexFinder.findColumnIndex(header, "交易摘要");
        info.tradeTypeCategoryIndex = ColumnIndexFinder.findColumnIndex(header, "交易类型");
        info.cashFlagIndex = ColumnIndexFinder.findColumnIndex(header, "现金标志");
        info.timeIndex = ColumnIndexFinder.findColumnIndex(header, "交易时间");
        info.accountIndex = ColumnIndexFinder.findColumnIndex(header, "查询卡号");
        info.counterpartyAccountIndex = ColumnIndexFinder.findColumnIndex(header, "交易对方账号");
        
        logger.debug("关键列索引 -> 名称：" + info.nameIndex + "，反馈单位：" + info.feedbackUnitIndex + 
            "，金额：" + info.amountIndex + "，借贷标志：" + info.debitCreditIndex + 
            "，交易类型：" + info.tradeTypeIndex + "，现金标志：" + info.cashFlagIndex + 
            "，时间：" + info.timeIndex + "，查询卡号：" + info.accountIndex + 
            "，交易对方账号：" + info.counterpartyAccountIndex);

        // 校验必要列
        if (info.nameIndex == -1 || info.amountIndex == -1 || 
            info.debitCreditIndex == -1 || info.timeIndex == -1) {
            logger.error("未找到必要列：名称/交易金额/借贷标志/交易时间");
            updateProgress(-1, "未找到必要列：名称/交易金额/借贷标志/交易时间");
            return null;
        }
        if (info.feedbackUnitIndex == -1) {
            logger.warn("未找到「反馈单位」列，去重时该字段按空值处理");
        }
        
        return info;
    }

    /**
     * 步骤4：并行处理数据行（核心性能优化）
     */
    private void processDataRowsParallel(List<List<String>> deduplicatedData, HeaderInfo headerInfo) {
        int totalDataRows = deduplicatedData.size() - 1;
        logger.debug("待分析数据行数（去表头+去重后）：" + totalDataRows);
        updateProgress(10, "表头解析完成，待分析数据" + totalDataRows + "行");

        // 使用并行流处理数据行
        List<List<String>> dataRows = deduplicatedData.subList(1, deduplicatedData.size());
        
        // 创建线程安全的全局统计对象
        final Object globalLock = new Object();
        
        // 进度分配：数据处理占 80% (10% → 90%)
        // 细粒度进度：大额筛选(10%→40%)、存取现分析(40%→70%)、汇总统计(70%→90%)

        // 周期性进度上报：每约 1/8 行数发一次，避免大数据处理期间进度条长时间不动
        final int totalRows = totalDataRows;
        final AtomicInteger processedCount = new AtomicInteger(0);
        final int reportStep = Math.max(1, totalRows / 8);

        // 并行处理，收集统计结果（保留完整的 RowStats 对象）
        Map<String, RowStats> parallelStats = dataRows.parallelStream()
            .map(row -> {
                int done = processedCount.incrementAndGet();
                if (done % reportStep == 0) {
                    updateProgress(10 + (int) (done * 78L / totalRows), "已分析" + done + "/" + totalRows + "行");
                }
                return processRowParallel(row, headerInfo, globalLock);
            })
            .filter(Optional::isPresent)
            .map(Optional::get)
            .collect(Collectors.toMap(
                RowStats::getName,
                stats -> stats,
                this::mergeRowStats
            ));

        // 合并并行结果到主统计Map
        parallelStats.forEach((name, rowStats) -> 
            nameAllStatsMap.merge(name, rowStats.getNameStats(), this::mergeNameStats));

        updateProgress(90, "数据行处理完成");
    }

    /**
     * 处理单行数据（并行版本）
     */
    private Optional<RowStats> processRowParallel(List<String> row, HeaderInfo headerInfo, Object globalLock) {
        try {
            RowStats stats = new RowStats();
            
            // 解析核心字段
            String name = cleanData(DataParser.getValue(row, headerInfo.nameIndex));
            
            // 过滤名称为空的行
            if (name.isEmpty()) {
                return Optional.empty();
            }
            
            String debitCreditFlag = cleanData(DataParser.getValue(row, headerInfo.debitCreditIndex));
            String tradeType = cleanData(DataParser.getValue(row, headerInfo.tradeTypeIndex));
            String tradeTypeCategory = cleanData(DataParser.getValue(row, headerInfo.tradeTypeCategoryIndex));
            String cashFlag = cleanData(DataParser.getValue(row, headerInfo.cashFlagIndex));
            String amountStr = cleanData(DataParser.getValue(row, headerInfo.amountIndex)).replace(",", "").replace("元", "");
            String transTimeStr = cleanData(DataParser.getValue(row, headerInfo.timeIndex));

            // 金额解析
            BigDecimal originalAmount = DataParser.parseAmount(amountStr);
            if (originalAmount == null) {
                return Optional.empty();
            }

            // 金额正负修正
            BigDecimal correctedAmount = correctAmount(originalAmount, debitCreditFlag);

            // 创建名称统计对象
            NameAllStats nameStats = new NameAllStats(name);
            stats.setName(name);
            stats.setNameStats(nameStats);

            // 基础收支统计（线程安全）
            updateBasicStatsParallel(nameStats, debitCreditFlag, correctedAmount, globalLock);

            // 时间维度统计
            if (!transTimeStr.isEmpty()) {
                updateTimeStats(nameStats, transTimeStr, debitCreditFlag, correctedAmount);
            }

            // 金额区间统计
            updateRangeStats(nameStats, originalAmount, debitCreditFlag);

            // 存取现判断与统计（线程安全）
            processCashTransactionParallel(nameStats, tradeTypeCategory, tradeType, cashFlag,
                debitCreditFlag, correctedAmount, globalLock);

            // 大额统计（线程安全）
            processLargeAmountParallel(nameStats, correctedAmount, globalLock);

            return Optional.of(stats);
        } catch (Exception e) {
            logger.debug("处理行时发生异常：" + e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 步骤5：整合分析结果
     */
    private void buildAnalysisResult() {
        // 未覆盖现金交易类型警告
        if (!globalSummary.unknownCashTradeTypes.isEmpty()) {
            logger.warn("发现未覆盖的现金交易类型（建议补充关键字）：" + globalSummary.unknownCashTradeTypes);
        } else {
            logger.debug("✅ 所有现金交易类型均已覆盖");
        }

        // 构建每个名称的分析结果
        for (Map.Entry<String, NameAllStats> entry : nameAllStatsMap.entrySet()) {
            String name = entry.getKey();
            NameAllStats nameStats = entry.getValue();
            Map<String, Object> nameResult = new LinkedHashMap<>();
            nameResult.put("1. 基础收支汇总", buildNameIncomeExpense(nameStats));
            nameResult.put("2. 时间维度统计（YYYY-MM）", buildNameTimeStats(nameStats.timeStats));
            nameResult.put("3. 金额区间统计", buildNameRangeStats(nameStats.rangeStats));
            nameResult.put("4. 存取现统计", buildNameCashStats(nameStats.cashStats));
            nameResult.put("5. 大额交易统计", buildNameLargeAmountStats(nameStats.largeAmountStats, amountThreshold));
            analysisResult.put(name, nameResult);
        }

        analysisResult.put("全局汇总", buildGlobalSummary());
        
        // 输出统计日志
        logger.info("分析完成 -> 共" + nameAllStatsMap.size() + "个名称分类，总交易笔数：" + globalSummary.totalTradeCount);
        logger.info("大额交易 -> 阈值：" + amountThreshold + "元，大额交易笔数：" + globalSummary.totalLargeCount + "，大额交易金额：" + formatAmount(globalSummary.totalLargeAmount));
        logger.info("存取现统计 -> 存款笔数：" + globalSummary.totalDepositCount + "，取款笔数：" + globalSummary.totalWithdrawCount);
        
        updateProgress(100, "分析完成！共" + nameAllStatsMap.size() + "个名称分类");
    }

    // ==================== 辅助方法 ====================

    /**
     * 金额正负修正
     */
    private BigDecimal correctAmount(BigDecimal originalAmount, String debitCreditFlag) {
        if ("进".equals(debitCreditFlag)) {
            return originalAmount.abs();
        } else if ("出".equals(debitCreditFlag)) {
            return originalAmount.abs().negate();
        }
        return originalAmount;
    }


    /**
     * 更新基础收支统计（并行版本，线程安全）
     */
    private void updateBasicStatsParallel(NameAllStats nameStats, String debitCreditFlag, 
                                          BigDecimal correctedAmount, Object globalLock) {
        // 名称统计不需要同步（每个线程处理独立的数据）
        if (DIRECTION_IN.equals(debitCreditFlag)) {
            nameStats.incomeCount++;
            nameStats.incomeAmount = nameStats.incomeAmount.add(correctedAmount);
        } else if (DIRECTION_OUT.equals(debitCreditFlag)) {
            nameStats.expenseCount++;
            nameStats.expenseAmount = nameStats.expenseAmount.add(correctedAmount.abs());
        }
        nameStats.totalTradeCount++;
        nameStats.totalTradeAmount = nameStats.totalTradeAmount.add(correctedAmount.abs());
        
        // 全局统计需要同步
        synchronized (globalLock) {
            if (DIRECTION_IN.equals(debitCreditFlag)) {
                globalSummary.totalIncomeCount++;
                globalSummary.totalIncomeAmount = globalSummary.totalIncomeAmount.add(correctedAmount);
            } else if (DIRECTION_OUT.equals(debitCreditFlag)) {
                globalSummary.totalExpenseCount++;
                globalSummary.totalExpenseAmount = globalSummary.totalExpenseAmount.add(correctedAmount.abs());
            }
            globalSummary.totalTradeCount++;
            globalSummary.totalTradeAmount = globalSummary.totalTradeAmount.add(correctedAmount.abs());
        }
    }

    /**
     * 更新时间维度统计
     */
    private void updateTimeStats(NameAllStats nameStats, String transTimeStr, 
                                  String debitCreditFlag, BigDecimal correctedAmount) {
        String yearMonth = getYearMonthFromCache(transTimeStr);
        if (yearMonth != null) {
            applyTimeStats(nameStats, yearMonth, debitCreditFlag, correctedAmount);
        }
    }

    /** 直接按年月更新时间维度统计（供 TransactionRecord 路径复用，避免字符串往返解析） */
    private void applyTimeStats(NameAllStats nameStats, String yearMonth,
                                String debitCreditFlag, BigDecimal correctedAmount) {
        if ("进".equals(debitCreditFlag)) {
            nameStats.timeStats.incomeByMonth.merge(yearMonth, correctedAmount, BigDecimal::add);
        } else if ("出".equals(debitCreditFlag)) {
            nameStats.timeStats.expenseByMonth.merge(yearMonth, correctedAmount.abs(), BigDecimal::add);
        }
    }

    /**
     * 更新金额区间统计
     */
    private void updateRangeStats(NameAllStats nameStats, BigDecimal originalAmount, String debitCreditFlag) {
        String amountRange = getAmountRange(originalAmount);
        if ("进".equals(debitCreditFlag)) {
            nameStats.rangeStats.incomeByRange.put(amountRange, 
                nameStats.rangeStats.incomeByRange.getOrDefault(amountRange, 0) + 1);
        } else if ("出".equals(debitCreditFlag)) {
            nameStats.rangeStats.expenseByRange.put(amountRange, 
                nameStats.rangeStats.expenseByRange.getOrDefault(amountRange, 0) + 1);
        }
    }

    
    /**
     * 处理现金交易（并行版本，线程安全）
     */
    private void processCashTransactionParallel(NameAllStats nameStats, String tradeTypeCategory, String tradeType, String cashFlag,
                                                String debitCreditFlag, BigDecimal correctedAmount,
                                                Object globalLock) {
        boolean isDeposit;
        boolean isWithdraw;
        boolean isCashTrade;
        
        if ("现金".equals(tradeTypeCategory) || (tradeTypeCategory != null && tradeTypeCategory.trim().contains("现金"))) {
            // 交易类型列明确标注“现金”，通过借贷标志判断存取方向
            isDeposit = "进".equals(debitCreditFlag);
            isWithdraw = "出".equals(debitCreditFlag);
            isCashTrade = true;
            logger.debug("现金交易(类型列) -> 交易类型：" + tradeTypeCategory + "，借贷标志：" + debitCreditFlag + "，存现：" + isDeposit + "，取现：" + isWithdraw);
        } else {
            // 通过交易摘要关键词判断
            isDeposit = KeywordMatcher.matches(tradeType, DEPOSIT_CASH_KEYWORDS, KEYWORD_MATCH_MODE);
            isWithdraw = KeywordMatcher.matches(tradeType, WITHDRAW_CASH_KEYWORDS, KEYWORD_MATCH_MODE);
            isCashTrade = isDeposit || isWithdraw || "是".equals(cashFlag) || (cashFlag != null && cashFlag.contains("现金交易"));
            
            // 信用卡相关交易不属于现金交易（如"信用卡存款"实为还款/转账）
            if (tradeType != null && tradeType.contains("信用卡")) {
                isDeposit = false;
                isWithdraw = false;
                isCashTrade = false;
            }
            // 通知存款相关操作不属于现金交易（如"通知存款开户"、"通知存款自动转存"）
            if (tradeType != null && tradeType.contains("通知存款")) {
                isDeposit = false;
                isWithdraw = false;
                isCashTrade = false;
            }
            
            // 关键词冲突校验
            if (isDeposit && isWithdraw) {
                logger.warn("交易摘要存在关键字冲突：" + tradeType + "（同时匹配存现和取现）");
                if ("进".equals(debitCreditFlag)) {
                    isWithdraw = false;
                } else if ("出".equals(debitCreditFlag)) {
                    isDeposit = false;
                } else {
                    isCashTrade = false;
                }
            }
        }

        // 未覆盖监控（线程安全）
        if ("是".equals(cashFlag) && !isCashTrade) {
            synchronized (globalLock) {
                globalSummary.unknownCashTradeTypes.add(tradeType);
            }
        }

        // 存取现统计
        if (isCashTrade) {
            // 名称统计不需要同步
            nameStats.cashStats.cashTradeCount++;
            nameStats.cashStats.cashTradeAmount = nameStats.cashStats.cashTradeAmount.add(correctedAmount.abs());

            if (isDeposit) {
                nameStats.cashStats.depositCount++;
                nameStats.cashStats.depositAmount = nameStats.cashStats.depositAmount.add(correctedAmount);
            } else if (isWithdraw) {
                nameStats.cashStats.withdrawCount++;
                nameStats.cashStats.withdrawAmount = nameStats.cashStats.withdrawAmount.add(correctedAmount.abs());
            }

            // 全局统计需要同步
            synchronized (globalLock) {
                globalSummary.totalCashTradeCount++;
                globalSummary.totalCashTradeAmount = globalSummary.totalCashTradeAmount.add(correctedAmount.abs());

                if (isDeposit) {
                    globalSummary.totalDepositCount++;
                    globalSummary.totalDepositAmount = globalSummary.totalDepositAmount.add(correctedAmount);
                } else if (isWithdraw) {
                    globalSummary.totalWithdrawCount++;
                    globalSummary.totalWithdrawAmount = globalSummary.totalWithdrawAmount.add(correctedAmount.abs());
                }
            }
        }
    }


    /**
     * 处理大额交易（并行版本，线程安全）
     */
    private void processLargeAmountParallel(NameAllStats nameStats, BigDecimal correctedAmount,
                                            Object globalLock) {
        // 使用绝对值比较，因为 correctedAmount 可能为负数（支出）
        if (correctedAmount.abs().compareTo(amountThreshold) > 0) {
            logger.debug("大额交易匹配成功 -> 金额：" + correctedAmount.abs() + "，阈值：" + amountThreshold);
            // 名称统计不需要同步
            nameStats.largeAmountStats.largeCount++;
            nameStats.largeAmountStats.largeAmount = nameStats.largeAmountStats.largeAmount.add(correctedAmount.abs());

            // 全局统计需要同步
            synchronized (globalLock) {
                globalSummary.totalLargeCount++;
                globalSummary.totalLargeAmount = globalSummary.totalLargeAmount.add(correctedAmount.abs());
            }
        }
    }

    /**
     * 合并两个名称统计对象
     */
    private NameAllStats mergeNameStats(NameAllStats existing, NameAllStats incoming) {
        existing.incomeCount += incoming.incomeCount;
        existing.incomeAmount = existing.incomeAmount.add(incoming.incomeAmount);
        existing.expenseCount += incoming.expenseCount;
        existing.expenseAmount = existing.expenseAmount.add(incoming.expenseAmount);
        existing.totalTradeCount += incoming.totalTradeCount;
        existing.totalTradeAmount = existing.totalTradeAmount.add(incoming.totalTradeAmount);
        
        // 合并时间统计
        incoming.timeStats.incomeByMonth.forEach((month, amount) -> 
            existing.timeStats.incomeByMonth.merge(month, amount, BigDecimal::add));
        incoming.timeStats.expenseByMonth.forEach((month, amount) -> 
            existing.timeStats.expenseByMonth.merge(month, amount, BigDecimal::add));
        
        // 合并区间统计
        incoming.rangeStats.incomeByRange.forEach((range, count) -> 
            existing.rangeStats.incomeByRange.merge(range, count, Integer::sum));
        incoming.rangeStats.expenseByRange.forEach((range, count) -> 
            existing.rangeStats.expenseByRange.merge(range, count, Integer::sum));
        
        // 合并现金统计
        existing.cashStats.cashTradeCount += incoming.cashStats.cashTradeCount;
        existing.cashStats.cashTradeAmount = existing.cashStats.cashTradeAmount.add(incoming.cashStats.cashTradeAmount);
        existing.cashStats.depositCount += incoming.cashStats.depositCount;
        existing.cashStats.depositAmount = existing.cashStats.depositAmount.add(incoming.cashStats.depositAmount);
        existing.cashStats.withdrawCount += incoming.cashStats.withdrawCount;
        existing.cashStats.withdrawAmount = existing.cashStats.withdrawAmount.add(incoming.cashStats.withdrawAmount);
        
        // 合并大额统计
        existing.largeAmountStats.largeCount += incoming.largeAmountStats.largeCount;
        existing.largeAmountStats.largeAmount = existing.largeAmountStats.largeAmount.add(incoming.largeAmountStats.largeAmount);
        
        return existing;
    }


    /**
     * 查找列索引
     */
    private int findColumnIndex(List<String> header, String targetColumn) {
        return ColumnIndexFinder.findColumnIndex(header, targetColumn);
    }

    /**
     * 从缓存获取年月
     */
    private String getYearMonthFromCache(String timeStr) {
        if (timeParseCache.containsKey(timeStr)) {
            return timeParseCache.get(timeStr);
        }

        String yearMonth = parseYearMonth(timeStr);
        if (yearMonth != null) {
            timeParseCache.put(timeStr, yearMonth);
        }
        return yearMonth;
    }

    /**
     * 多格式兼容解析年月
     */
    private String parseYearMonth(String timeStr) {
        LocalDateTime dateTime = DataParser.parseTime(timeStr);
        if (dateTime != null) {
            return dateTime.format(YEAR_MONTH_FORMATTER);
        }

        if (timeStr != null && timeStr.length() >= 7) {
            String potentialYearMonth = timeStr.substring(0, 7);
            if (potentialYearMonth.contains("-") || potentialYearMonth.contains("/")) {
                return potentialYearMonth.replace("/", "-");
            }
        }

        logger.debug("无法解析时间格式，无法提取年月：" + timeStr);
        return null;
    }

    // 金额区间常量
    private static final String RANGE_0_1000 = "0-1000元";
    private static final String RANGE_1000_5000 = "1000-5000元";
    private static final String RANGE_5000_10000 = "5000-10000元";
    private static final String RANGE_10000_PLUS = "10000元以上";

    /**
     * 获取金额区间（优化后：使用预定义常量，避免重复创建 BigDecimal）
     */
    private String getAmountRange(BigDecimal amount) {
        BigDecimal absAmount = amount.abs();
        if (absAmount.compareTo(ONE_THOUSAND) < 0) {
            return RANGE_0_1000;
        } else if (absAmount.compareTo(FIVE_THOUSAND) < 0) {
            return RANGE_1000_5000;
        } else if (absAmount.compareTo(TEN_THOUSAND) < 0) {
            return RANGE_5000_10000;
        } else {
            return RANGE_10000_PLUS;
        }
    }



    // 纯数字（含千分位/小数点）判定，预编译避免逐行重复编译正则
    private static final Pattern NUMERIC_DATA_PATTERN = Pattern.compile("^[\\d,\\.]+$");

    /**
     * 清理数据
     */
    private String cleanData(String data) {
        if (data == null) {
            return "";
        }
        String cleaned = data.trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        if (NUMERIC_DATA_PATTERN.matcher(cleaned).matches()) {
            cleaned = cleaned.replace(",", "").replace(" ", "");
        }
        return cleaned;
    }

    /**
     * 格式化金额
     */
    private String formatAmount(BigDecimal amount) {
        return amount != null ? amount.setScale(2, RoundingMode.HALF_UP).toString() : "0.00";
    }

    /**
     * 更新进度
     */
    private void updateProgress(int progress, String message) {
        if (progressUpdater != null) {
            progressUpdater.accept(progress, message);
        }
    }

    /**
     * 合并两个 RowStats 对象（用于并行结果合并）
     */
    private RowStats mergeRowStats(RowStats existing, RowStats incoming) {
        // 合并 NameAllStats（包含所有统计信息）
        mergeNameStats(existing.getNameStats(), incoming.getNameStats());
        return existing;
    }

    // ==================== 结果获取方法 ====================

    @Override
    public Map<String, Object> getAnalysisResult() {
        // 将嵌套Map转换为单层Map返回
        Map<String, Object> result = new LinkedHashMap<>();
        analysisResult.forEach((key, value) -> result.put(key, value));
        return result;
    }

    @Override
    public Map<String, Object> getDepositWithdrawalAnalysis() {
        return buildGlobalCashStats();
    }

    public Map<String, Object> getGlobalSummary() {
        return buildGlobalSummary();
    }

    /**
     * 构建全局汇总
     */
    private Map<String, Object> buildGlobalSummary() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("1. 总收支汇总", buildGlobalIncomeExpense());
        result.put("2. 存取现汇总", buildGlobalCashStats());
        result.put("3. 大额交易汇总", buildGlobalLargeAmountStats());
        return result;
    }

    private Map<String, Object> buildGlobalIncomeExpense() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("总交易笔数", globalSummary.totalTradeCount);
        result.put("总交易金额（元）", formatAmount(globalSummary.totalTradeAmount));
        result.put("入账笔数", globalSummary.totalIncomeCount);
        result.put("入账金额（元）", formatAmount(globalSummary.totalIncomeAmount));
        result.put("出账笔数", globalSummary.totalExpenseCount);
        result.put("出账金额（元）", formatAmount(globalSummary.totalExpenseAmount));
        result.put("净收支（元）", formatAmount(globalSummary.totalIncomeAmount.subtract(globalSummary.totalExpenseAmount)));
        return result;
    }

    private Map<String, Object> buildGlobalCashStats() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("现金交易总笔数", globalSummary.totalCashTradeCount);
        result.put("现金交易总金额（元）", formatAmount(globalSummary.totalCashTradeAmount));
        result.put("存现笔数", globalSummary.totalDepositCount);
        result.put("存现金额（元）", formatAmount(globalSummary.totalDepositAmount));
        result.put("取现笔数", globalSummary.totalWithdrawCount);
        result.put("取现金额（元）", formatAmount(globalSummary.totalWithdrawAmount));
        result.put("现金净流量（元）", formatAmount(globalSummary.totalDepositAmount.subtract(globalSummary.totalWithdrawAmount)));
        return result;
    }

    private Map<String, Object> buildGlobalLargeAmountStats() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("大额阈值（元）", formatAmount(amountThreshold));
        result.put("大额交易笔数", globalSummary.totalLargeCount);
        result.put("大额交易金额（元）", formatAmount(globalSummary.totalLargeAmount));
        result.put("大额占总金额比例", globalSummary.totalTradeAmount.compareTo(BigDecimal.ZERO) > 0 
                ? String.format("%.1f%%", globalSummary.totalLargeAmount.divide(globalSummary.totalTradeAmount, 4, RoundingMode.HALF_UP).multiply(new BigDecimal(100))) 
                : "0.0%");
        return result;
    }

    // 构建名称维度统计方法（保持不变）
    private Map<String, Object> buildNameIncomeExpense(NameAllStats stats) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("总交易笔数", stats.totalTradeCount);
        result.put("总交易金额（元）", formatAmount(stats.totalTradeAmount));
        result.put("平均每笔金额（元）", stats.totalTradeCount > 0 
                ? formatAmount(stats.totalTradeAmount.divide(new BigDecimal(stats.totalTradeCount), 2, RoundingMode.HALF_UP)) 
                : "0.00");
        result.put("入账笔数", stats.incomeCount);
        result.put("入账金额（元）", formatAmount(stats.incomeAmount));
        result.put("出账笔数", stats.expenseCount);
        result.put("出账金额（元）", formatAmount(stats.expenseAmount));
        result.put("净收支（元）", formatAmount(stats.incomeAmount.subtract(stats.expenseAmount)));
        return result;
    }

    private Map<String, Object> buildNameTimeStats(NameTimeStats stats) {
        Map<String, Object> result = new LinkedHashMap<>();
        Set<String> allMonths = new TreeSet<>(stats.incomeByMonth.keySet());
        allMonths.addAll(stats.expenseByMonth.keySet());
        for (String month : allMonths) {
            Map<String, Object> monthStats = new LinkedHashMap<>();
            monthStats.put("入账金额（元）", formatAmount(stats.incomeByMonth.getOrDefault(month, BigDecimal.ZERO)));
            monthStats.put("出账金额（元）", formatAmount(stats.expenseByMonth.getOrDefault(month, BigDecimal.ZERO)));
            result.put(month, monthStats);
        }
        return result;
    }

    private Map<String, Object> buildNameRangeStats(NameRangeStats stats) {
        Map<String, Object> result = new LinkedHashMap<>();
        String[] ranges = {"0-1000元", "1000-5000元", "5000-10000元", "10000元以上"};
        for (String range : ranges) {
            Map<String, Object> rangeStats = new LinkedHashMap<>();
            rangeStats.put("入账笔数", stats.incomeByRange.getOrDefault(range, 0));
            rangeStats.put("出账笔数", stats.expenseByRange.getOrDefault(range, 0));
            result.put(range, rangeStats);
        }
        return result;
    }

    private Map<String, Object> buildNameCashStats(NameCashStats stats) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("现金交易总笔数", stats.cashTradeCount);
        result.put("现金交易总金额（元）", formatAmount(stats.cashTradeAmount));
        result.put("存现笔数", stats.depositCount);
        result.put("存现金额（元）", formatAmount(stats.depositAmount));
        result.put("取现笔数", stats.withdrawCount);
        result.put("取现金额（元）", formatAmount(stats.withdrawAmount));
        result.put("现金净流量（元）", formatAmount(stats.depositAmount.subtract(stats.withdrawAmount)));
        return result;
    }

    private Map<String, Object> buildNameLargeAmountStats(NameLargeAmountStats stats, BigDecimal threshold) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("大额阈值（元）", formatAmount(threshold));
        result.put("大额交易笔数", stats.largeCount);
        result.put("大额交易金额（元）", formatAmount(stats.largeAmount));
        
        BigDecimal totalAmount = nameAllStatsMap.get(stats.name).totalTradeAmount;
        result.put("大额占总金额比例", totalAmount.compareTo(BigDecimal.ZERO) > 0 
                ? String.format("%.1f%%", stats.largeAmount.divide(totalAmount, 4, RoundingMode.HALF_UP).multiply(new BigDecimal(100))) 
                : "0.0%");
        return result;
    }

    // ==================== 内部类 ====================

    /**
     * 表头信息封装
     */
    private static class HeaderInfo {
        int nameIndex = -1;
        int feedbackUnitIndex = -1;
        int amountIndex = -1;
        int debitCreditIndex = -1;
        int tradeTypeIndex = -1;
        int tradeTypeCategoryIndex = -1; // 交易类型列索引（如"现金"、"转账"）
        int cashFlagIndex = -1;
        int timeIndex = -1;
        int accountIndex = -1;        // 查询卡号（当前账户卡号）
        int counterpartyAccountIndex = -1;  // 交易对方账号
    }

    /**
     * 单行处理结果封装
     */
    private static class RowStats {
        private String name;
        private NameAllStats nameStats;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public NameAllStats getNameStats() { return nameStats; }
        public void setNameStats(NameAllStats nameStats) { this.nameStats = nameStats; }
    }

    // ... 其他内部类保持不变（NameAllStats, GlobalSummary等）

    // ============ 数据统计内部类 ============
    public static class NameAllStats {
        public String name;
        public int incomeCount;
        public BigDecimal incomeAmount = BigDecimal.ZERO;
        public int expenseCount;
        public BigDecimal expenseAmount = BigDecimal.ZERO;
        public int totalTradeCount;
        public BigDecimal totalTradeAmount = BigDecimal.ZERO;
        public NameTimeStats timeStats = new NameTimeStats();
        public NameRangeStats rangeStats = new NameRangeStats();
        public NameCashStats cashStats = new NameCashStats();
        public NameLargeAmountStats largeAmountStats;

        public NameAllStats(String name) {
            this.name = name;
            this.largeAmountStats = new NameLargeAmountStats(name);
        }
    }

    public static class NameTimeStats {
        public Map<String, BigDecimal> incomeByMonth = new LinkedHashMap<>();
        public Map<String, BigDecimal> expenseByMonth = new LinkedHashMap<>();
    }

    public static class NameRangeStats {
        public Map<String, Integer> incomeByRange = new LinkedHashMap<>();
        public Map<String, Integer> expenseByRange = new LinkedHashMap<>();
    }

    public static class NameCashStats {
        public int cashTradeCount;
        public BigDecimal cashTradeAmount = BigDecimal.ZERO;
        public int depositCount;
        public BigDecimal depositAmount = BigDecimal.ZERO;
        public int withdrawCount;
        public BigDecimal withdrawAmount = BigDecimal.ZERO;
    }

    public static class NameLargeAmountStats {
        public String name;
        public int largeCount;
        public BigDecimal largeAmount = BigDecimal.ZERO;

        public NameLargeAmountStats(String name) {
            this.name = name;
        }
    }

    public static class GlobalSummary {
        public int totalTradeCount;
        public BigDecimal totalTradeAmount = BigDecimal.ZERO;
        public int totalIncomeCount;
        public BigDecimal totalIncomeAmount = BigDecimal.ZERO;
        public int totalExpenseCount;
        public BigDecimal totalExpenseAmount = BigDecimal.ZERO;
        public int totalCashTradeCount;
        public BigDecimal totalCashTradeAmount = BigDecimal.ZERO;
        public int totalDepositCount;
        public BigDecimal totalDepositAmount = BigDecimal.ZERO;
        public int totalWithdrawCount;
        public BigDecimal totalWithdrawAmount = BigDecimal.ZERO;
        public int totalLargeCount;
        public BigDecimal totalLargeAmount = BigDecimal.ZERO;
        public Set<String> unknownCashTradeTypes = new HashSet<>();
    }
}