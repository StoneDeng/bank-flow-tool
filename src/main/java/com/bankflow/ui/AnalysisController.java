package com.bankflow.ui;

import com.bankflow.analysis.*;
import com.bankflow.io.DataLoaderService;
import com.bankflow.io.ExcelReaderImpl;
import com.bankflow.io.ExcelWriterImpl;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.DataDeduplicator;
import com.bankflow.io.DataPreprocessingPipeline;
import com.bankflow.config.ConfigUtils;
import com.bankflow.ui.task.*;

import javax.swing.*;
import java.io.File;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 * 分析控制器 - 协调UI与后端分析引擎的交互
 * <p>
 * 主要职责：
 * <ul>
 *   <li>加载名称列表并触发全量分析</li>
 *   <li>编排各分析服务（异常检测、关联人、资金流向、碰撞分析等）</li>
 *   <li>合并多源数据（国税、征信、房产、车辆、快递等）到关联人列表</li>
 *   <li>生成Excel报告</li>
 *   <li>管理分析进度与取消操作</li>
 * </ul>
 */
public class AnalysisController {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(AnalysisController.class);

    private AnalysisView view;
    private AnalysisService analysisEngine;
    private ExcelReaderImpl excelReader;
    private ExcelWriterImpl excelWriter;
    private AnalysisResultStore resultStore;
    private StatisticsCalculator statisticsCalculator;
    private DataDeduplicator dataDeduplicator;
    private final DataPreprocessingPipeline preprocessingPipeline = new DataPreprocessingPipeline();
    private RiskMapBuilder riskMapBuilder;
    private MultiSourceIntegrationService multiSourceService;
    private DataLoaderService dataLoaderService;
    private TaskContext taskContext;

    private volatile boolean isCancelled = false;
    private SwingWorker<?, ?> currentWorker;
    private int timeColumnIndex = -1;
    private File caseDir;
    private List<File> caseDirs;
    private String lastGeneratedPath;
    private List<List<String>> lastFinalData;
    private java.util.Map<Integer, String> precomputedAnomalyRiskMap;
    private String lastInputPath;
    private List<String> allInputPaths;
    private Runnable onNamesLoadedCallback;

    public AnalysisController(AnalysisView view) {
        this.view = view;
        this.excelReader = new ExcelReaderImpl();
        this.excelReader.setFastReadMode(true);
        this.excelReader.setVerboseLogging(false);
        this.excelWriter = new ExcelWriterImpl();
        this.resultStore = new AnalysisResultStore();
        this.dataDeduplicator = new DataDeduplicator();
        this.riskMapBuilder = new RiskMapBuilder();
        this.multiSourceService = new MultiSourceIntegrationService(resultStore);
        this.dataLoaderService = new DataLoaderService();
        this.excelReader.setFilePostProcessor(dataLoaderService::backfillEmptyNames);
        this.taskContext = new TaskContext(this, view, resultStore, dataLoaderService,
                excelReader, excelWriter, dataDeduplicator, preprocessingPipeline,
                multiSourceService, riskMapBuilder);
        initWriterProgress();
    }

    private void initWriterProgress() {
        excelWriter.setGlobalProgressUpdater((progress, msg) -> {
            if (isCancelled) return;
            int totalProgress = 10 + (int) (progress * 0.90);
            view.updateProgress(totalProgress, "Excel生成中：" + msg);
        });
    }

    public void cancelAnalysis() {
        isCancelled = true;
        SwingWorker<?, ?> worker = currentWorker;
        if (worker != null && !worker.isDone()) {
            worker.cancel(true);
        }
        view.updateProgress(0, "正在取消操作，请稍候...");
        view.setStartButtonEnabled(false);
        view.setLoadNameButtonEnabled(false);
        view.setAppendFlowButtonEnabled(false);
    }

    public boolean isCancelled() {
        return isCancelled;
    }

    public AnalysisResultStore getResultStore() {
        return resultStore;
    }

    public void setCaseDir(File caseDir) {
        this.caseDir = caseDir;
        this.caseDirs = (caseDir != null) ? Collections.singletonList(caseDir) : null;
        dataLoaderService.setCaseDirs(effectiveCaseDirs());
    }

    public void setCaseDirs(List<File> dirs) {
        this.caseDirs = (dirs != null && !dirs.isEmpty()) ? new ArrayList<>(dirs) : null;
        this.caseDir = (this.caseDirs != null) ? this.caseDirs.get(0) : null;
        multiSourceService.setCaseDirs(effectiveCaseDirs());
        dataLoaderService.setCaseDirs(effectiveCaseDirs());
    }

    public File getCaseDir() {
        return caseDir;
    }

    public List<File> getEffectiveCaseDirs() {
        return effectiveCaseDirs();
    }

    private List<File> effectiveCaseDirs() {
        if (caseDirs != null && !caseDirs.isEmpty()) {
            return caseDirs;
        }
        if (caseDir != null) {
            return Collections.singletonList(caseDir);
        }
        return Collections.emptyList();
    }

    public void setOnNamesLoadedCallback(Runnable callback) {
        this.onNamesLoadedCallback = callback;
    }

    // ─────────────────── 名称加载 ───────────────────

    public void loadNameList(String inputPath, String bankType) {
        loadNameList(Collections.singletonList(inputPath), bankType);
    }

    public void loadNameList(List<String> inputPaths, String bankType) {
        if (inputPaths == null || inputPaths.isEmpty() || inputPaths.get(0) == null || inputPaths.get(0).isEmpty()) {
            JOptionPane.showMessageDialog(null, "请先选择Excel文件或目录！", "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }

        isCancelled = false;
        view.setLoadNameButtonEnabled(false);
        view.setStartButtonEnabled(false);
        view.setAppendFlowButtonEnabled(false);
        view.setResumeUploadEnabled(false);
        timeColumnIndex = -1;
        lastInputPath = inputPaths.get(0);
        allInputPaths = new ArrayList<>(inputPaths);

        view.setProgressIndeterminate(true);
        view.updateProgress(0, "正在读取 Excel 数据（大数据量可能需要 1~2 分钟，请耐心等待）...");
        view.appendLog("=== 开始加载名称列表 ===\n");
        view.appendLog("选择路径：" + String.join(";\n           ", inputPaths) + "\n");
        view.appendLog("银行类型：" + bankType + "，批次数：" + inputPaths.size() + "\n");
        view.appendLog("读取配置：读完整数据，避免分析时重复读取\n\n");

        excelReader.setFileProgressListener((doneFiles, totalFiles) ->
                SwingUtilities.invokeLater(() -> view.appendLog("已读取 " + doneFiles + "/" + totalFiles + " 个文件\n")));

        LoadNameTask task = new LoadNameTask(taskContext, inputPaths, bankType);

        SwingWorker<LoadNameTask.NameListResult, Void> worker = new SwingWorker<LoadNameTask.NameListResult, Void>() {
            @Override
            protected LoadNameTask.NameListResult doInBackground() throws Exception {
                return task.execute();
            }

            @Override
            protected void done() {
                try {
                    LoadNameTask.NameListResult result = get();
                    com.bankflow.util.TimingLogger.stop("dataReady");
                    timeColumnIndex = result.timeColumnIndex;

                    view.setProgressIndeterminate(false);
                    view.updateProgress(100, "名称提取完成，共" + result.uniqueNames.size() + "个不重复名称");
                    view.setLoadNameButtonEnabled(true);
                    view.setStartButtonEnabled(true);
                    view.appendLog("名称加载完成：共" + result.uniqueNames.size() + "个不重复名称\n");
                    view.appendLog("已识别交易时间列索引：第" + (timeColumnIndex + 1) + "列\n");
                    view.appendLog("=== 名称加载结束 ===\n\n");
                    view.setStatusText("就绪：已加载" + result.uniqueNames.size() + "个名称");
                    view.updateNameList(result.uniqueNames);

                    if (onNamesLoadedCallback != null) {
                        SwingUtilities.invokeLater(onNamesLoadedCallback);
                    }
                } catch (java.util.concurrent.CancellationException | InterruptedException e) {
                    handleLoadNameCancelled();
                } catch (Exception e) {
                    Throwable cause = e.getCause();
                    log.warning("[loadNameList.done] 异常: " + e.getClass().getName() + " - " + e.getMessage());
                    if (cause != null) {
                        log.warning("[loadNameList.done] 原因: " + cause.getClass().getName() + " - " + cause.getMessage());
                    }
                    if (cause instanceof InterruptedException || cause instanceof java.util.concurrent.CancellationException) {
                        handleLoadNameCancelled();
                    } else {
                        handleLoadNameError(e);
                    }
                }
            }
        };

        currentWorker = worker;
        com.bankflow.util.TimingLogger.start("dataReady");
        worker.execute();
    }

    private void handleLoadNameCancelled() {
        resultStore.clear();
        timeColumnIndex = -1;
        view.setProgressIndeterminate(false);
        String msg = "名称加载已取消";
        view.updateProgress(0, msg);
        view.appendLog(msg + "\n=== 操作已取消 ===\n\n");
        view.setLoadNameButtonEnabled(true);
        view.setStartButtonEnabled(false);
        view.setStatusText("就绪：已停止加载");
    }

    private void handleLoadNameError(Exception e) {
        resultStore.clear();
        timeColumnIndex = -1;
        view.setProgressIndeterminate(false);
        String errorMsg = "名称加载失败：" + e.getMessage();
        view.updateProgress(0, errorMsg);
        view.appendLog(errorMsg + "\n=== 名称加载失败 ===\n\n");
        JOptionPane.showMessageDialog(null, errorMsg, "错误", JOptionPane.ERROR_MESSAGE);
        view.setLoadNameButtonEnabled(true);
        view.setStartButtonEnabled(false);
        view.setStatusText("就绪：加载失败，请检查数据后重试");
    }

    // ─────────────────── 追加流水 ───────────────────

    public void appendDataAndAnalyze(String newInputPath, String bankType,
            String largeAmountThresholdStr, String cashThresholdStr,
            String splittingTimeThresholdStr, String splittingAmountThresholdStr,
            String traceDepthStr, String anchorThresholdStr, String frequentTransactionThresholdStr) {
        if (newInputPath == null || newInputPath.isEmpty()) {
            JOptionPane.showMessageDialog(null, "请选择追加的Excel文件或目录！", "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }
        File checkFile = new File(newInputPath);
        if (!checkFile.exists()) {
            JOptionPane.showMessageDialog(null, "选择的路径不存在：" + newInputPath, "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }
        List<List<String>> existingData = resultStore.getOriginalData();
        if (existingData == null || existingData.size() <= 1) {
            // 导入后会自动触发全量分析，分析预处理阶段会释放原始流水（FullAnalysisTask 中 originalData 置空），
            // 只留下等价的去重流水。此时以去重流水作为追加基线，避免“刚导入却判定无数据”。
            List<List<String>> deduplicated = resultStore.getDeduplicatedData();
            if (deduplicated != null && deduplicated.size() > 1) {
                existingData = new ArrayList<>(deduplicated);
                resultStore.setOriginalData(existingData);
            }
        }
        if (existingData == null || existingData.size() <= 1) {
            JOptionPane.showMessageDialog(null, "无已有数据，请先使用「加载线索数据」导入初始流水", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        isCancelled = false;
        view.setLoadNameButtonEnabled(false);
        view.setStartButtonEnabled(false);
        view.setAppendFlowButtonEnabled(false);
        view.setResumeUploadEnabled(false);

        view.updateProgress(0, "开始追加流水...");
        view.appendLog("=== 追加流水导入 ===\n");
        view.appendLog("追加路径：" + newInputPath + "\n");
        view.appendLog("银行类型：" + bankType + "\n");

        AppendDataTask appendTask = new AppendDataTask(taskContext, newInputPath, bankType);

        SwingWorker<Set<String>, Void> worker = new SwingWorker<Set<String>, Void>() {
            @Override
            protected Set<String> doInBackground() throws Exception {
                return appendTask.execute();
            }

            @Override
            protected void done() {
                try {
                    Set<String> uniqueNames = get();
                    view.updateProgress(40, "追加完成，开始重新分析...");
                    view.appendLog("\n=== 开始追加后全量分析 ===\n\n");
                    view.updateNameList(uniqueNames);

                    // 记录追加的输入路径
                    if (allInputPaths == null) {
                        allInputPaths = new ArrayList<>();
                        if (lastInputPath != null) allInputPaths.add(lastInputPath);
                    }
                    allInputPaths.add(newInputPath);

                    runAnalysisForAllPersons(
                            largeAmountThresholdStr, cashThresholdStr,
                            splittingTimeThresholdStr, splittingAmountThresholdStr,
                            traceDepthStr, anchorThresholdStr, frequentTransactionThresholdStr);
                } catch (Exception e) {
                    Throwable cause = e.getCause();
                    String msg = cause != null ? cause.getMessage() : e.getMessage();
                    log.warning("[appendDataAndAnalyze] 失败: " + msg);
                    view.appendLog("追加流水失败：" + msg + "\n");
                    view.updateProgress(0, "追加失败");
                    view.setLoadNameButtonEnabled(true);
                    view.setStartButtonEnabled(true);
                    view.setAppendFlowButtonEnabled(true);
                }
            }
        };
        worker.execute();
    }

    // ─────────────────── 全量分析 ───────────────────

    public void runAnalysisForAllPersons(
            String largeAmountThresholdStr, String cashThresholdStr,
            String splittingTimeThresholdStr, String splittingAmountThresholdStr,
            String traceDepthStr, String anchorThresholdStr, String frequentTransactionThresholdStr) {
        List<List<String>> savedOriginalData = resultStore.getOriginalData();
        List<String> savedHeaders = resultStore.getHeaders();
        Set<String> savedUniqueNames = resultStore.getUniqueNames();

        if (savedOriginalData == null || savedUniqueNames == null || savedUniqueNames.isEmpty()) {
            view.appendLog("无数据可分析，请先加载线索数据\n");
            return;
        }

        isCancelled = false;
        view.setLoadNameButtonEnabled(false);
        view.setAppendFlowButtonEnabled(false);
        view.setResumeUploadEnabled(false);
        resultStore.clear();
        resultStore.setOriginalData(savedOriginalData);
        resultStore.setHeaders(savedHeaders);
        resultStore.setUniqueNames(savedUniqueNames);
        List<String> allNames = new ArrayList<>(savedUniqueNames);
        resultStore.setSelectedNames(allNames);
        resultStore.setAnalysisTime(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));

        view.updateProgress(0, "开始全量分析，共" + allNames.size() + "个目标人员...");
        view.appendLog("=== 开始全量分析流程 ===\n");
        view.appendLog("分析模式：全量分析（" + allNames.size() + "个人员）\n\n");

        // 解析阈值参数
        int depth = 3;
        try { depth = Integer.parseInt(traceDepthStr.trim()); } catch (NumberFormatException ignored) {}

        BigDecimal largeAmountThreshold = BigDecimal.valueOf(ConfigUtils.getAnomalyLargeAmountThreshold());
        BigDecimal cashTransactionThreshold = BigDecimal.valueOf(ConfigUtils.getCashAnomalyThreshold());
        int splittingTimeThreshold = ConfigUtils.getSplittingWindowMinutes();
        BigDecimal splittingAmountThreshold = BigDecimal.valueOf(ConfigUtils.getSplittingAmountThreshold());
        int frequentTransactionThreshold = ConfigUtils.getFrequentTransactionThreshold();
        BigDecimal fundFlowAnchorThreshold = BigDecimal.valueOf(ConfigUtils.getFundFlowAnchorThreshold());
        try {
            largeAmountThreshold = new BigDecimal(largeAmountThresholdStr.trim());
            splittingTimeThreshold = Integer.parseInt(splittingTimeThresholdStr.trim());
            splittingAmountThreshold = new BigDecimal(splittingAmountThresholdStr.trim());
            cashTransactionThreshold = new BigDecimal(cashThresholdStr.trim());
            frequentTransactionThreshold = Integer.parseInt(frequentTransactionThresholdStr.trim());
            fundFlowAnchorThreshold = new BigDecimal(anchorThresholdStr.trim());
        } catch (NumberFormatException ignored) {}

        if (analysisEngine == null) {
            analysisEngine = new AnalysisService();
        }

        FullAnalysisTask fullTask = new FullAnalysisTask(taskContext, analysisEngine, depth,
                largeAmountThreshold, cashTransactionThreshold,
                splittingTimeThreshold, splittingAmountThreshold,
                frequentTransactionThreshold, fundFlowAnchorThreshold);

        SwingWorker<FullAnalysisTask.AnalysisOutcome, Void> worker = new SwingWorker<FullAnalysisTask.AnalysisOutcome, Void>() {
            @Override
            protected FullAnalysisTask.AnalysisOutcome doInBackground() throws Exception {
                return fullTask.execute();
            }

            @Override
            protected void done() {
                try {
                    FullAnalysisTask.AnalysisOutcome outcome = get();
                    lastFinalData = outcome.finalData;
                    precomputedAnomalyRiskMap = outcome.anomalyRiskMap;

                    // 此刻 EDT 上还排着碰撞/汇总/风险标注三个 invokeLater 刷新任务，
                    // 界面尚不可交互，因此进度与文案只报“分析完成、正在准备”，不承诺可以点击
                    view.updateProgress(100, "分析完成，正在准备分析界面，请稍候…");
                    view.appendLog("\n=== 全量分析完成 ===\n");
                    view.appendLog("正在准备分析界面，请稍候…\n");
                    log.info("[ANALYSIS_UI] 分析完成，进度100%，开始准备分析界面（碰撞/汇总/风险刷新排队中）");

                    view.updateCollisionResult(resultStore.getCollisionResult(),
                        resultStore.getDeduplicatedData(), resultStore.getHeaders(),
                        resultStore.getDeduplicatedTransactions());

                    view.updateSummaryFlowData(resultStore.getDeduplicatedData(), resultStore.getHeaders(),
                        resultStore.getDeduplicatedTransactions());

                    java.util.Map<Integer, String> anomalyRowRiskMap = precomputedAnomalyRiskMap;
                    if (anomalyRowRiskMap == null) anomalyRowRiskMap = new java.util.HashMap<>();
                    view.updateAnomalyRiskMap(anomalyRowRiskMap);

                    // 完成弹窗与“可以点击”的提示必须排在前面三个 invokeLater 刷新任务之后：
                    // 本段同样用 invokeLater 排到 EDT 队列末尾，执行到这里时碰撞/汇总/风险标注
                    // 的同步刷新已经结束，才是真正的可交互时机，此时再放开按钮并提示用户可以点人员。
                    SwingUtilities.invokeLater(() -> {
                        view.setGenerateReportEnabled(true);
                        view.setLoadNameButtonEnabled(true);
                        view.setAppendFlowButtonEnabled(true);
                        view.setResumeUploadEnabled(true);
                        view.setStatusText("就绪：可以点击左侧人员查看分析结果");
                        view.appendLog("分析界面已就绪，点击左侧人员名称查看分析结果\n");
                        // 这里是“真正可交互”的锚点：前面的碰撞/汇总/风险刷新都已同步完成
                        log.info("[ANALYSIS_UI] 分析界面已就绪：按钮已启用、表格可交互，完成弹窗即将显示");
                        long dialogStartNanos = System.nanoTime();
                        com.bankflow.ui.theme.UIComponents.showInfo(null,
                                "全量分析完成！\n\n分析界面已准备就绪，可以点击左侧人员名称查看分析结果",
                                "分析完成");
                        log.info("[ANALYSIS_UI] 完成弹窗已关闭，弹窗停留 "
                                + ((System.nanoTime() - dialogStartNanos) / 1_000_000) + "ms");
                    });
                } catch (java.util.concurrent.CancellationException | InterruptedException e) {
                    handleAnalysisCancelled();
                } catch (Exception e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof InterruptedException || cause instanceof java.util.concurrent.CancellationException) {
                        handleAnalysisCancelled();
                    } else {
                        log.warning("[runAnalysisForAllPersons.done] 分析异常: " + e.getClass().getName() + " - " + e.getMessage());
                        if (cause != null) {
                            log.warning("[runAnalysisForAllPersons.done] 原因: " + cause.getClass().getName() + " - " + cause.getMessage());
                        }
                        handleAnalysisError(e);
                    }
                } catch (Throwable t) {
                    log.warning("[runAnalysisForAllPersons.done] 严重错误: " + t.getClass().getName() + " - " + t.getMessage());
                    handleAnalysisError(new Exception(t.getMessage(), t));
                }
            }
        };

        currentWorker = worker;
        worker.execute();
    }

    private void handleAnalysisCancelled() {
        // 取消后作废分析期预构建的标注缓存，避免后台继续跑完一整份 947k 行指纹
        com.bankflow.ui.SummaryFlowPanel.abortPrebuiltAnnotationCache();
        String msg = "分析操作已取消";
        view.updateProgress(0, msg);
        view.appendLog("\n" + msg + "\n=== 操作已取消 ===\n");
        view.setStartButtonEnabled(true);
        view.setLoadNameButtonEnabled(true);
        view.setAppendFlowButtonEnabled(true);
        view.setStatusText("就绪");
    }

    private void handleAnalysisError(Exception e) {
        // 分析失败后作废预构建缓存，避免其占用后台线程继续跑
        com.bankflow.ui.SummaryFlowPanel.abortPrebuiltAnnotationCache();
        String errorMsg = "分析失败：" + (e.getMessage() != null ? e.getMessage() : "未知错误");
        view.updateProgress(0, errorMsg);
        view.appendLog("\n=== 分析失败 ===\n");
        view.appendLog("错误信息：" + (e.getMessage() != null ? e.getMessage() : "未知错误") + "\n");
        JOptionPane.showMessageDialog(null, errorMsg, "错误", JOptionPane.ERROR_MESSAGE);
        view.setStartButtonEnabled(true);
        view.setLoadNameButtonEnabled(true);
        view.setAppendFlowButtonEnabled(true);
        view.setStatusText("就绪");
    }

    // ─────────────────── 报告生成 ───────────────────

    /**
     * @param visibleModelRows 当前表格视图可见行对应的模型行号（按视图顺序）；null 表示整表恒等顺序
     */
    public void generateReportManual(String savePath, int[] visibleModelRows) {
        boolean hasData = lastFinalData != null || (allInputPaths != null && !allInputPaths.isEmpty());
        if (!hasData) {
            view.appendLog("请先加载并分析数据，再生成Excel\n");
            JOptionPane.showMessageDialog(null, "请先加载并分析数据，再生成Excel！", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        log.info("[generateReportManual] 开始生成Excel, savePath=" + savePath + ", inputPaths=" + allInputPaths);
        view.setGenerateReportEnabled(false);
        view.appendLog("正在生成报告...\n");

        ReportGenerationTask reportTask = new ReportGenerationTask(taskContext, savePath,
                lastFinalData, visibleModelRows);

        SwingWorker<Boolean, Void> worker = new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                return reportTask.execute();
            }

            @Override
            protected void done() {
                try {
                    boolean success = get();
                    view.updateProgress(100, "Excel生成完成！");
                    if (success) {
                        lastGeneratedPath = savePath;
                        view.appendLog("Excel文件已生成：" + savePath + "\n");
                        JOptionPane.showMessageDialog(null,
                                "Excel生成成功！\n\n" + savePath,
                                "成功", JOptionPane.INFORMATION_MESSAGE);
                    } else {
                        JOptionPane.showMessageDialog(null,
                                "报告生成失败，请查看日志了解详情。",
                                "错误", JOptionPane.ERROR_MESSAGE);
                    }
                } catch (Exception e) {
                    log.warning("[generateReportManual] 生成Excel失败: " + e.getMessage());
                    view.appendLog("生成Excel失败：" + e.getMessage() + "\n");
                    JOptionPane.showMessageDialog(null,
                            "报告生成失败，请查看日志了解详情。",
                            "错误", JOptionPane.ERROR_MESSAGE);
                }
                view.setGenerateReportEnabled(true);
            }
        };

        worker.execute();
    }

    // ─────────────────── 手工分类调整（就地刷新） ───────────────────

    /**
     * 手工分类调整后，用内存中已有的分类结果就地改判并刷新：
     * 不重读 Excel、不走解析缓存、不重做逐笔分类与指纹，只把指定流水换到新子类后重算汇总，
     * 并刷新依赖分类的集中度 / 收支缺口 / 关注点。
     *
     * @param records 本次改判的流水（有对手方的行为整行逐笔；对手方缺失行为选中的一笔）
     * @param sub     新子类（大类由子类自动推导）
     * @return 是否刷新成功
     */
    public boolean refreshCurrentPersonCategory(List<TransactionRecord> records, String sub) {
        try {
            return doRefreshCurrentPersonCategory(records, sub);
        } catch (Exception e) {
            log.warning("[manual-category] 就地刷新分类失败：" + e.getMessage());
            return false;
        }
    }

    private boolean doRefreshCurrentPersonCategory(List<TransactionRecord> records, String sub) {
        String person = resultStore.getTargetPerson();
        if (person == null || person.trim().isEmpty()
                || records == null || records.isEmpty()
                || sub == null || sub.trim().isEmpty()) {
            return false;
        }
        AnalysisResultStore.PersonAnalysis pa = resultStore.getPersonAnalysisMap().get(person);
        TransactionCategoryAnalyzer.Summary previous = resultStore.getCategorySummary();
        if (previous == null && pa != null) previous = pa.getCategorySummary();
        if (previous == null) return false;

        // 分析阶段已按完整姓名/别名过滤并留存在人员缓存中，直接复用，不再扫全量流水
        List<TransactionRecord> personAll = pa != null && pa.getSubjectRecords() != null
                ? pa.getSubjectRecords() : resultStore.getSubjectTransactions();
        if (personAll == null || personAll.isEmpty()) return false;

        Map<TransactionRecord, String> changes = new LinkedHashMap<>();
        for (TransactionRecord record : records) {
            if (record != null) changes.put(record, sub.trim());
        }
        TransactionCategoryAnalyzer.Summary summary =
                TransactionCategoryAnalyzer.reclassifyRecords(previous, changes);
        if (summary == null) return false;
        if (pa != null) pa.setCategorySummary(summary);
        resultStore.setCategorySummary(summary);

        // 分类结果先落库，集中度/收支缺口/关注点统一读这一份，再回存人员缓存
        if (analysisEngine != null) {
            InternalTransferAnalyzer.Result ownTransfers =
                    InternalTransferAnalyzer.analyze(person, personAll);
            if (analysisEngine.getResultHolder() != null) {
                analysisEngine.getResultHolder().setFundPaths(resultStore.getFundPaths());
            }
            StatisticsCalculator calculator = new StatisticsCalculator(resultStore, analysisEngine);
            calculator.recalculateClassificationDependent(person, personAll, ownTransfers);
            if (pa != null) copyStatisticsToPersonAnalysis(pa);
        }
        int manualCount = 0;
        for (TransactionCategoryAnalyzer.PeriodRecord pr : summary.periodRecords) {
            if (pr != null && pr.manual) manualCount++;
        }
        log.info("[manual-category] 已就地刷新 " + person + " 的分类结果（本次改判 " + changes.size()
                + " 笔，当前手工调整共 " + manualCount + " 笔）");
        return true;
    }

    /** 统计结果回存人员缓存：切换主体后仍是刷新后的口径 */
    private void copyStatisticsToPersonAnalysis(AnalysisResultStore.PersonAnalysis pa) {
        pa.setIncomeGapResult(resultStore.getIncomeGapResult());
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
        pa.setConcentrationRate(resultStore.getConcentrationRate());
        pa.setTop1CounterpartyRate(resultStore.getTop1CounterpartyRate());
        pa.setIncomeStatsMap(new LinkedHashMap<>(resultStore.getIncomeStatsMap()));
        pa.setExpenseStatsMap(new LinkedHashMap<>(resultStore.getExpenseStatsMap()));
        pa.setExpenseMap(new LinkedHashMap<>(resultStore.getExpenseMap()));
        pa.setAccountProfileDataList(resultStore.getAccountProfileDataList());
        pa.setBurstPeriods(resultStore.getBurstPeriods());
    }

    // ─────────────────── 人员切换 & 工具方法 ───────────────────

    public void switchToPerson(String personName) {
        if (resultStore.getPersonAnalysisMap().isEmpty()) return;
        com.bankflow.util.TimingLogger.start("switch.person");
        resultStore.loadPersonAnalysis(personName);
        updateVisualizationData();
        com.bankflow.util.TimingLogger.stop("switch.person");
    }

    /** 用当前 store 重新渲染可视化页签（调用方已完成 loadPersonAnalysis 时用） */
    public void renderCurrentSubject() {
        updateVisualizationData();
    }

    private void updateVisualizationData() {
        view.setVisualizationData(resultStore);
    }

    public String getLastGeneratedPath() {
        return lastGeneratedPath;
    }
}
