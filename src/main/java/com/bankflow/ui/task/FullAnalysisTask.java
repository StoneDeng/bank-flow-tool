package com.bankflow.ui.task;

import com.bankflow.analysis.*;
import com.bankflow.analysis.AnomalyDetector.AnomalyTransaction;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.analysis.StatisticsCalculator;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.ui.AnalysisView;
import com.bankflow.ui.SummaryFlowPanel;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.EntityClassifier;
import com.bankflow.util.TimingLogger;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * 全量分析任务 - 预处理、分析引擎、多源扫描、并行计算每人结果
 * 从 AnalysisController.runAnalysisForAllPersons + computeAllPersonResults 提取
 */
public class FullAnalysisTask {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(FullAnalysisTask.class);

    /** 名称单元格内多人的分隔符（别名表只按完整姓名切分，不做子串匹配） */
    private static final Pattern NAME_SEPARATOR = Pattern.compile("[、,，;；/|]");

    private final TaskContext ctx;
    private final AnalysisService analysisEngine;
    private final int depth;
    private final BigDecimal largeAmountThreshold;
    private final BigDecimal cashTransactionThreshold;
    private final int splittingTimeThreshold;
    private final BigDecimal splittingAmountThreshold;
    private final int frequentTransactionThreshold;
    private final BigDecimal fundFlowAnchorThreshold;

    public FullAnalysisTask(TaskContext ctx, AnalysisService analysisEngine,
                            int depth,
                            BigDecimal largeAmountThreshold, BigDecimal cashTransactionThreshold,
                            int splittingTimeThreshold, BigDecimal splittingAmountThreshold,
                            int frequentTransactionThreshold, BigDecimal fundFlowAnchorThreshold) {
        this.ctx = ctx;
        this.analysisEngine = analysisEngine;
        this.depth = depth;
        this.largeAmountThreshold = largeAmountThreshold;
        this.cashTransactionThreshold = cashTransactionThreshold;
        this.splittingTimeThreshold = splittingTimeThreshold;
        this.splittingAmountThreshold = splittingAmountThreshold;
        this.frequentTransactionThreshold = frequentTransactionThreshold;
        this.fundFlowAnchorThreshold = fundFlowAnchorThreshold;
    }

    /** 分析结果 */
    public static class AnalysisOutcome {
        public List<List<String>> finalData;
        public Map<Integer, String> anomalyRiskMap;
    }

    /**
     * 执行全量分析（原 doInBackground 逻辑）
     */
    public AnalysisOutcome execute() throws Exception {
        AnalysisView view = ctx.view;
        AnalysisResultStore resultStore = ctx.resultStore;

        List<List<String>> rawOriginal = resultStore.getOriginalData();
        if (rawOriginal == null || rawOriginal.size() <= 1) {
            throw new RuntimeException("原始数据为空或仅含表头，无法进行分析");
        }

        if (ctx.isCancelled()) throw new InterruptedException("用户取消了操作");

        // 1. 数据预处理（去重/排序）。去重返回新 List，原始 rawOriginal 待 setDeduplicatedData 后立即释放
        view.updateProgress(5, "正在进行数据预处理（去重/排序）...");
        int originalSize = rawOriginal.size();
        List<List<String>> finalData = ctx.preprocessingPipeline.process(rawOriginal);
        int removedCount = originalSize - finalData.size();
        if (removedCount > 0) {
            view.appendLog("数据去重完成：原" + originalSize + "行 → 去重后" + finalData.size() + "行（移除重复：" + removedCount + "行）\n");
        }

        resultStore.setDeduplicatedData(finalData);
        resultStore.setHeaders(finalData.get(0));
        // 分析期预构建核查标注缓存：此刻去重数据/表头已稳定，把 947k 行 fingerprint 的耗时
        // 藏进 basicFlow 与逐人分析的等待窗口，界面建表时直接复用，避免分析完成后再等 ~30s。
        SummaryFlowPanel.prebuildAnnotationCache(finalData, finalData.get(0));
        // 原始未去重数据已不再需要（去重版已在 deduplicatedData 里），立即释放
        resultStore.setOriginalData(null);
        rawOriginal = null;

        view.updateProgress(8, "正在转换为强类型交易记录...");
        TimingLogger.start("toRecords");
        List<TransactionRecord> records = ctx.preprocessingPipeline.toTransactions(finalData);
        TimingLogger.stop("toRecords", "records=" + records.size());
        resultStore.setDeduplicatedTransactions(records);
        resultStore.prebuildSubjectTransactionIndex();

        // 2. 全局基础统计（BasicFlowAnalyzer）
        TimingLogger.start("basicFlow");
        executeBasicStatistics(finalData, view, resultStore);
        TimingLogger.stop("basicFlow", "records=" + resultStore.getDeduplicatedTransactions().size());

        if (ctx.isCancelled()) throw new InterruptedException("用户取消了操作");

        // 3. 执行案件分析（多源扫描 + 并行计算每人结果）
        String firstName = resultStore.getUniqueNames().iterator().next();
        // originalSize 含表头，线程数规则按“原始数据行数”判断，这里减 1
        executeCaseAnalysis(finalData, firstName, view, resultStore, Math.max(0, originalSize - 1));

        if (ctx.isCancelled()) throw new InterruptedException("用户取消了操作");

        // 4. 预计算异常行风险等级Map
        view.updateProgress(96, "构建异常风险标注...");
        Map<Integer, String> anomalyRiskMap = ctx.riskMapBuilder.buildRiskMap(resultStore);

        AnalysisOutcome outcome = new AnalysisOutcome();
        outcome.finalData = finalData;
        outcome.anomalyRiskMap = anomalyRiskMap;
        return outcome;
    }

    /** 全局基础统计：消费 TransactionRecord 或 rawData，产出基础分析结果存入 ResultHolder */
    private void executeBasicStatistics(List<List<String>> finalData, AnalysisView view, AnalysisResultStore resultStore) {
        view.updateProgress(15, "开始数据分析...");
        if (analysisEngine == null) return;
        analysisEngine.clearResults();
        analysisEngine.setProgressUpdater((progress, msg) -> {
            if (ctx.isCancelled()) return;
            int totalProgress = 15 + (int) (progress * 0.20);
            view.updateProgress(totalProgress, "数据分析中：" + msg);
        });
        List<TransactionRecord> transactions = resultStore.getDeduplicatedTransactions();
        analysisEngine.analyzeFromRecords(transactions);
    }

    private void executeCaseAnalysis(List<List<String>> data, String targetName,
                                      AnalysisView view, AnalysisResultStore resultStore, int rawRowCount) {
        view.updateProgress(35, "执行全局分析...");
        initCaseAnalysis(data);

        // 全局分析：多源关系、碰撞、家庭资产
        MultiSourceIntegrationService.ProgressListener msListener = new MultiSourceIntegrationService.ProgressListener() {
            @Override public void onProgress(int percent, String message) { view.updateProgress(percent, message); }
            @Override public void onLog(String message) { view.appendLog(message); }
        };
        ctx.multiSourceService.setCaseDirs(getEffectiveCaseDirs());
        ctx.multiSourceService.scanMultiSourceRelationships(msListener);
        ctx.multiSourceService.scanAllPersons(msListener);
        ctx.multiSourceService.extractAllCounterparties(data, msListener);
        ctx.multiSourceService.mergeMultiSourceRelationsToCounterparties(msListener);
        ctx.multiSourceService.performCollisionAnalysis(msListener);
        ctx.multiSourceService.scanFamilyAssets(msListener);
        ctx.multiSourceService.scanBankAccountInfos(msListener);
        ctx.multiSourceService.scanCompanyRegistrations(msListener);
        ctx.multiSourceService.scanCompanyAffiliations(msListener);
        // 人企任职索引：依赖人企任职解析结果与企业登记信息（法定代表人），须在此之后构建
        com.bankflow.analysis.AffiliationIndexService.build(resultStore);
        ctx.multiSourceService.analyzeAddressCollisions(getCaseDir(), msListener);
        ctx.multiSourceService.analyzePlateCollisions(getCaseDir(), msListener);

        // 并行计算每人结果
        computeAllPersonResults(data, view, resultStore, rawRowCount);
    }

    private void initCaseAnalysis(List<List<String>> data) {
        if (data == null || data.size() <= 1) return;
        try {
            List<String> header = data.get(0);
            if (analysisEngine != null) {
                analysisEngine.initAnalyzers(header);
            }
        } catch (Exception e) {
            log.warning("初始化办案分析器失败：" + e.getMessage());
        }
    }

    /** 从 Controller 获取 caseDir（通过 TaskContext 的 controller 引用） */
    private java.io.File getCaseDir() {
        return ctx.getCaseDir();
    }

    /**
     * 解析名称单元格中的多个目标人员（如“张三、李四”）。
     * 仅按分隔符切分且要求完整姓名命中，避免子串匹配造成串人。
     */
    private static List<String> resolvePersonAliases(String recordName, Set<String> personNames) {
        String[] tokens = NAME_SEPARATOR.split(recordName);
        if (tokens.length <= 1) {
            return Collections.emptyList();
        }
        List<String> matched = new ArrayList<>(tokens.length);
        for (String token : tokens) {
            String name = token.trim();
            if (!name.isEmpty() && personNames.contains(name) && !matched.contains(name)) {
                matched.add(name);
            }
        }
        return matched;
    }

    /** 从 Controller 获取 effectiveCaseDirs */
    private List<java.io.File> getEffectiveCaseDirs() {
        return ctx.getEffectiveCaseDirs();
    }

    /**
     * 为每个目标人员计算分析结果（资金流向、关联关系、统计、风险评估）
     * 预过滤一次全量 → 并行每人算 filtered records → 统计后处理串行
     */
    private void computeAllPersonResults(List<List<String>> data, AnalysisView view, AnalysisResultStore resultStore,
                                          int rawRowCount) {
        Set<String> persons = resultStore.getUniqueNames();
        if (persons == null || persons.isEmpty()) return;

        List<String> personList = new ArrayList<>(persons);
        int totalPersons = personList.size();
        view.appendLog("\n开始为 " + totalPersons + " 个目标人员计算分析结果（并行模式）...\n");

        List<TransactionRecord> allRecords = resultStore.getDeduplicatedTransactions();
        if (allRecords == null || allRecords.isEmpty()) return;

        // ======== 预过滤：一次全量扫描，为每个人算好两种 records ========
        // targetRelatedRecords：自转账只保留"出"腿（Anomaly/Relationship 用）
        // personAllRecords：保留自转账"进/出"双腿（Statistics 收支用）
        // 替代原来每人各扫一遍全量的 N×3 次 filterTargetRelatedRecords / filterRecordsByName
        // 注意：FundFlowService 继续拿全量 records（ThreadLocal 缓存 transactionMap，全线程只构建一次）
        // 它需要完整的对手链来做多级追踪，扩展桶方案会导致追踪断链，不适用
        view.updateProgress(55, "预过滤目标人员数据...");
        Map<String, List<TransactionRecord>> personTargetRecords = new HashMap<>();
        Map<String, List<TransactionRecord>> personAllRecords = new HashMap<>();
        for (String person : personList) {
            personTargetRecords.put(person, new ArrayList<>());
            personAllRecords.put(person, new ArrayList<>());
        }

        // 姓名精确索引 + 别名表：一次全量扫描完成分组，替代 人数 × 行数 的 contains 扫描。
        // 别名只认分隔符切分后的完整姓名，避免"张三"误命中"张三丰"造成串人。
        Map<String, List<String>> nameAliases = new HashMap<>(personList.size() * 2);
        Set<String> personNames = new HashSet<>(personList);
        for (String person : personList) {
            nameAliases.put(person, Collections.singletonList(person));
        }
        for (TransactionRecord r : allRecords) {
            if (r == null) continue;
            String recordName = r.nameClean != null && !r.nameClean.isEmpty()
                    ? r.nameClean : (r.name != null ? r.name.trim() : "");
            if (recordName.isEmpty()) continue;
            List<String> matchedPersons = nameAliases.get(recordName);
            if (matchedPersons == null) {
                matchedPersons = resolvePersonAliases(recordName, personNames);
                nameAliases.put(recordName, matchedPersons);
            }
            if (matchedPersons.isEmpty()) continue;

            String counterparty = r.counterparty != null ? r.counterparty.trim() : "";
            // 方向判定唯一出口：TransactionClassifier
            boolean isOut = com.bankflow.util.TransactionClassifier.isOutflow(r);
            for (String person : matchedPersons) {
                // personAllRecords：保留自转账双腿
                personAllRecords.get(person).add(r);
                // targetRelatedRecords：自转账只保留"出"腿（姓名去空白后比较）
                boolean isSelfTransfer = !counterparty.isEmpty()
                        && DataFilterUtil.normalizePersonName(counterparty)
                                .equals(DataFilterUtil.normalizePersonName(person));
                if (!isSelfTransfer || isOut) {
                    personTargetRecords.get(person).add(r);
                }
            }
        }
        view.updateProgress(60, "预过滤完成，开始并行计算...");

        List<String> headers = resultStore.getHeaders();
        // 线程数动态决定：小数据默认 4 线程，大数据量下权衡堆内存和加速
        // 每个线程的 FundFlowAnalyzer 会新建一份 Transaction 薄包装对象（包装 TransactionRecord 引用），
        // 不复制数据本身，但 HashMap 索引 + Transaction 对象 × N 线程确实会多占内存。
        // 8GB 堆下 94 万行 × 4 线程 ≈ 500MB 额外开销，完全可控；
        // 2GB 堆下 94 万行 × 4 线程 ≈ 500MB 可能顶不住，所以根据堆上限动态调。
        int maxThreadsByHeap;
        long heapMB = Runtime.getRuntime().maxMemory() / 1024 / 1024;
        if (heapMB >= 6144) {       // ≥ 6GB 堆：全速开
            maxThreadsByHeap = 4;
        } else if (heapMB >= 3072) { // 3~6GB 堆：适度限制
            maxThreadsByHeap = 2;
        } else {                      // < 3GB 堆：保守
            maxThreadsByHeap = 1;
        }
        int threadCount = Math.min(4, totalPersons);
        String threadReason = "默认上限 " + Math.min(4, totalPersons) + "（人数限制）；堆上限 " + heapMB
                + " MB 允许 " + maxThreadsByHeap + " 线程";
        int beforeHeapCap = threadCount;
        threadCount = Math.min(threadCount, maxThreadsByHeap);
        if (threadCount < beforeHeapCap) {
            threadReason += "；堆上限限制为 " + threadCount + " 线程";
        }
        // 数据量兜底必须按“原始行数”判断：去重会砍掉 10%~20%，用去重后行数会让阈值失效。
        // 上一轮实测 1,142,887 行 × 4 线程在 6GB 堆跑完未 OOM，因此废除“>100 万限 2”，
        // 只保留 >200 万行的单线程安全兜底（避免极端数据的换页/GC 抖动）。
        if (rawRowCount > 2_000_000) {
            threadCount = 1;
            threadReason += "；原始行数 " + rawRowCount + " > 2,000,000 强制单线程";
        } else {
            threadReason += "；原始行数 " + rawRowCount + " ≤ 2,000,000，不降级";
        }
        // 每线程索引/薄包装对象按 125 MB 估算（8GB 堆下 94 万行 × 4 线程额外约 500MB 的实测口径）
        long perThreadMB = 125;
        long extraMB = perThreadMB * threadCount;
        long usedMB = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024 / 1024;
        threadReason += "；每线程索引约 " + perThreadMB + " MB × " + threadCount + " = " + extraMB
                + " MB，当前已用 " + usedMB + " MB，堆余量约 " + (heapMB - usedMB) + " MB";
        List<List<String>> dedupData = resultStore.getDeduplicatedData();
        int dedupRowCount = (dedupData == null) ? -1 : Math.max(0, dedupData.size() - 1);
        log.info("进入全量分析：总人数 " + totalPersons
                + "，原始行数 " + rawRowCount
                + "，去重后行数 " + dedupRowCount
                + "（有效流水 " + allRecords.size() + " 条）"
                + "，线程数=" + threadCount
                + "（" + threadReason + "，堆上限 " + heapMB + " MB）");
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        // 手工分类覆盖表按案件根目录读取一次，逐人分类时按去重键指纹命中；
        // 命中记录直接使用手工子类，后续汇总/结余/导出都消费同一份分类结果
        Map<String, String> manualCategorySubs = com.bankflow.io.CategoryOverrideStore.loadSubMap();

        // 每个线程复用一个资金流向分析器：交易索引按数据引用缓存，全量数据只构建一次
        final ThreadLocal<FundFlowAnalyzer> ffAnalyzerTL = ThreadLocal.withInitial(() -> {
            FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
            analyzer.init(headers);
            return analyzer;
        });

        view.updateProgress(62, "并行计算 " + totalPersons + " 个人员的分析结果...");

        List<Future<PersonTaskResult>> futures = new ArrayList<>();
        for (String person : personList) {
            final List<TransactionRecord> preTargetRecords = personTargetRecords.get(person);
            futures.add(pool.submit(() -> {
                AnalysisResultHolder dummyHolder = new AnalysisResultHolder();
                FundFlowService ffService = new FundFlowService(ffAnalyzerTL.get(), dummyHolder);

                RelationshipAnalyzer relAnalyzer = new RelationshipAnalyzer();
                relAnalyzer.init(headers);
                RelationshipService relService = new RelationshipService(relAnalyzer, dummyHolder);

                AnomalyDetector anomalyDetector = new AnomalyDetector();
                anomalyDetector.init(headers);
                AnomalyDetectionService anomalyService = new AnomalyDetectionService(anomalyDetector, dummyHolder);

                PersonTaskResult result = new PersonTaskResult(person);
                try {
                    // FundFlowService 拿全量 allRecords，ThreadLocal 缓存 transactionMap，同线程只构建一次
                    FundFlowService.FundFlowResult ffResult =
                            ffService.analyzeFromRecords(allRecords, person, depth, fundFlowAnchorThreshold);
                    result.fundFlowResult = ffResult;

                    RelationshipService.RelationshipResult relResult =
                            relService.analyzeFromPreFilteredRecords(preTargetRecords, person);
                    result.relationshipResult = relResult;

                    AnomalyDetectionService.AnomalyResult anomalyResult =
                            anomalyService.analyzeFromPreFilteredRecords(
                                    preTargetRecords, person, largeAmountThreshold, cashTransactionThreshold,
                                    splittingTimeThreshold, splittingAmountThreshold, frequentTransactionThreshold
                            );
                    result.anomalyIndicesGlobal = true;
                    result.anomalyResult = anomalyResult;
                } catch (Exception e) {
                    result.error = e;
                    log.warning(person + " 并行分析失败: " + e.getMessage());
                }
                return result;
            }));
        }

        // 串行收集结果并做统计后处理
        Map<String, AnalysisResultStore.PersonAnalysis> personMap = new LinkedHashMap<>();
        for (int i = 0; i < futures.size(); i++) {
            if (ctx.isCancelled()) {
                pool.shutdownNow();
                break;
            }
            String person = personList.get(i);
            int progress = 62 + ((i + 1) * 33 / totalPersons);
            view.updateProgress(progress, "收集 " + person + " 的分析结果 (" + (i + 1) + "/" + totalPersons + ")");

            try {
                Future<PersonTaskResult> future = futures.get(i);
                futures.set(i, null); // 及时释放已完成任务的结果引用，避免全部人员结果同时滞留内存
                PersonTaskResult taskResult = future.get();
                if (taskResult.error != null) {
                    view.appendLog("  " + person + " 分析失败: " + taskResult.error.getMessage() + "\n");
                    continue;
                }

                AnalysisResultStore.PersonAnalysis pa = new AnalysisResultStore.PersonAnalysis();
                FundFlowService.FundFlowResult ffResult = taskResult.fundFlowResult;
                RelationshipService.RelationshipResult relResult = taskResult.relationshipResult;
                AnomalyDetectionService.AnomalyResult anomalyResult = taskResult.anomalyResult;

                pa.setFundFlowResult(ffResult.getExportData());
                pa.setFundPaths(ffResult.getFundPaths());
                pa.setRelationshipResult(relResult.getExportData());
                pa.setRelationships(relResult.getRelationships());
                // 交易类型统计：大类汇总 + 对手方性质在分析层算好，界面只读（家庭往来并入资金往来大类）；
                // 同时逐笔归年/归月，收支缺口新口径（消费类 / 理财类）直接取这份结果。
                // 传入本人互转结果，把「对划 / 同名本人划转」与「空对手方」区分开：前者明示剔除，后者落对手方缺失
                List<TransactionRecord> personAll = personAllRecords.get(person);
                // 留存本主体流水：手工分类调整后就地刷新直接复用，不再扫全量流水
                pa.setSubjectRecords(personAll);
                InternalTransferAnalyzer.Result ownTransfers =
                        InternalTransferAnalyzer.analyze(person, personAll);
                pa.setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.analyze(
                        relResult.getRelationships(), collectFamilyCounterparties(person, resultStore),
                        personAll, person, ownTransfers, manualCategorySubs));

                List<List<String>> personAnomalyExport = anomalyResult.getExportData();
                List<AnomalyTransaction> personAnomalyTxns = anomalyResult.getAnomalyTransactions();
                pa.setAnomalyResult(personAnomalyExport);
                pa.setAnomalyTransactions(personAnomalyTxns);
                pa.setAnomalyIndicesGlobal(taskResult.anomalyIndicesGlobal);
                if (anomalyResult.getTotalCount() > 0) {
                    view.appendLog("  " + person + " 异常交易: " + anomalyResult.getTotalCount() + " 条\n");
                }

                // 设置到store以便StatisticsCalculator使用
                resultStore.setAnomalyResult(personAnomalyExport);
                // 异常检测成功标志必须落库：失败时异常类关注点走 UNKNOWN，不能当成“已采集但无异常”
                resultStore.setAnomalyAnalysisSucceeded(anomalyResult.isSuccess());
                if (!anomalyResult.isSuccess()) {
                    view.appendLog("  " + person + " 异常检测失败，异常类关注点按无法判断处理: " + anomalyResult.getErrorMessage() + "\n");
                    log.warning(person + " 异常检测失败: " + anomalyResult.getErrorMessage());
                }
                // 爆发期在此一次性计算并落库，关注点装配与规则层只读，禁止重跑
                resultStore.setBurstPeriods(FundBurstAnalyzer.analyze(personAll));
                // 分类结果必须先于收支缺口落库：缺口新口径直接读 store 的 categorySummary
                resultStore.setCategorySummary(pa.getCategorySummary());
                // 拆分等异常的分组明细必须先于关注点装配写入，否则只能拿到组数、拿不到组内笔数
                resultStore.setAnomalyTransactions(new ArrayList<>(personAnomalyTxns));
                resultStore.setFundPaths(ffResult.getFundPaths());
                if (analysisEngine != null) {
                    analysisEngine.getResultHolder().setFundPaths(ffResult.getFundPaths());
                }

                // 统计计算 + 风险关注点（统一消费强类型交易记录）
                // 用预过滤好的 records，替代内部再扫一遍全量
                StatisticsCalculator statisticsCalculator = new StatisticsCalculator(resultStore, analysisEngine);
                statisticsCalculator.calculateFromPreFilteredRecords(
                        person,
                        personTargetRecords.get(person),
                        personAllRecords.get(person),
                        10, 10,
                        ownTransfers);

                // 收支缺口每人一份随人员缓存，切换主体时随 loadPersonAnalysis 还原
                com.bankflow.analysis.IncomeGapAnalyzer.Result personGap = resultStore.getIncomeGapResult();
                if (personGap != null && personGap.person != null
                        && DataFilterUtil.normalizePersonName(person)
                                .equals(DataFilterUtil.normalizePersonName(personGap.person))) {
                    pa.setIncomeGapResult(personGap);
                }

                // 保存统计结果
                pa.setTotalIncome(resultStore.getTotalIncome());
                pa.setTotalExpense(resultStore.getTotalExpense());
                pa.setTotalTransactionAmount(resultStore.getTotalTransactionAmount());
                pa.setTotalTransactionCount(resultStore.getTotalTransactionCount());
                pa.setAnomalyTypeCountMap(new LinkedHashMap<>(resultStore.getAnomalyTypeCountMap()));
                pa.setHighRiskTransactionCount(resultStore.getHighRiskTransactionCount());
                pa.setLargeAmountTotal(resultStore.getLargeAmountTotal());
                pa.setCashAnomalyTotal(resultStore.getCashAnomalyTotal());
                pa.setWithdrawAnomalyTotal(resultStore.getWithdrawAnomalyTotal());
                pa.setConcernMetrics(resultStore.getConcernMetrics());
                pa.setConcernResult(resultStore.getConcernResult());
                pa.setAnalysisRunId(resultStore.getAnalysisRunId());
                pa.setRulesetVersion(resultStore.getRulesetVersion());
                pa.setMetricSchemaVersion(resultStore.getMetricSchemaVersion());
                pa.setOriginalTotalTransactionCount(resultStore.getOriginalTotalTransactionCount());
                pa.setRelatedAccountCount(resultStore.getRelatedAccountCount());
                pa.setConcentrationRate(resultStore.getConcentrationRate());
                pa.setTop1CounterpartyRate(resultStore.getTop1CounterpartyRate());
                pa.setCircularPathCount(resultStore.getCircularPathCount());
                pa.setIncomeStatsMap(new LinkedHashMap<>(resultStore.getIncomeStatsMap()));
                pa.setExpenseStatsMap(new LinkedHashMap<>(resultStore.getExpenseStatsMap()));
                pa.setExpenseMap(new LinkedHashMap<>(resultStore.getExpenseMap()));
                pa.setAccountProfileDataList(resultStore.getAccountProfileDataList());
                pa.setFundPaths(ffResult.getFundPaths() != null ? new ArrayList<>(ffResult.getFundPaths()) : new ArrayList<>());
                pa.setRelationships(relResult.getRelationships() != null ? new ArrayList<>(relResult.getRelationships()) : new ArrayList<>());
                pa.setAnomalyTransactions(new ArrayList<>(personAnomalyTxns));
                pa.setAnomalyAnalysisSucceeded(resultStore.isAnomalyAnalysisSucceeded());
                pa.setBurstPeriods(resultStore.getBurstPeriods());

                personMap.put(person, pa);
            } catch (Exception e) {
                view.appendLog("  " + person + " 结果收集失败: " + e.getMessage() + "\n");
                log.warning(person + " 结果收集失败: " + e.getMessage());
            }
        }

        // 释放预过滤 Map（占 allRecords 全量引用的 2~3 倍，统计后就不再需要）
        personTargetRecords.clear();
        personAllRecords.clear();
        personTargetRecords = null;
        personAllRecords = null;

        pool.shutdown();
        try {
            if (!pool.awaitTermination(60, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException ignored) {}
        pool = null; // 放弃引用，让已 shutdown 的线程池可以被 GC

        resultStore.setPersonAnalysisMap(personMap);
        view.appendLog("所有人员分析完成，共 " + personMap.size() + " 人\n");
    }

    /**
     * 取某个人的家庭成员对手方姓名（作为「家庭往来」子类的归类依据，优先于其他子类判定）。
     * 多源关系在全局分析阶段已写入 store，此处只读，不额外扫流水。
     */
    private java.util.Set<String> collectFamilyCounterparties(String person, AnalysisResultStore resultStore) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        String target = person == null ? "" : person.trim();
        java.util.List<com.bankflow.model.RelationshipInfo> rels = resultStore.getMultiSourceRelationships();
        if (rels == null) return names;
        for (com.bankflow.model.RelationshipInfo rel : rels) {
            if (rel == null || !"家庭关系".equals(rel.getRelationshipType())) continue;
            String from = rel.getFromPerson() == null ? "" : rel.getFromPerson().trim();
            if (!target.equals(from)) continue;
            String to = rel.getToPerson() == null ? "" : rel.getToPerson().trim();
            // 家庭名单只收自然人：多源数据可能把单位名/企业名误标成家庭关系，
            // 若放进来会把工资等收入整体吞进「家庭往来」
            if (!to.isEmpty() && EntityClassifier.isPerson(to)) {
                // 姨、姑、朋友等非近亲属不应进「家庭往来」，否则张伟→李静会被误标成家庭往来
                String relation = rel.getDetails() != null && rel.getDetails().get("关系") != null
                        ? String.valueOf(rel.getDetails().get("关系")) : "";
                if (com.bankflow.model.RelationshipInfo.isCloseRelative(relation)) names.add(to);
            }
        }
        return names;
    }

    /** 人员并行分析任务的结果容器 */
    private static class PersonTaskResult {
        final String personName;
        FundFlowService.FundFlowResult fundFlowResult;
        RelationshipService.RelationshipResult relationshipResult;
        AnomalyDetectionService.AnomalyResult anomalyResult;
        /** 异常行号是否为全局行号（基于 TransactionRecord 检测时为 true） */
        boolean anomalyIndicesGlobal = false;
        Exception error;

        PersonTaskResult(String personName) {
            this.personName = personName;
        }
    }
}
