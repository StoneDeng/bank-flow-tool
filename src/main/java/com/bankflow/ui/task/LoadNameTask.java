package com.bankflow.ui.task;

import com.bankflow.annotation.AnnotationService;
import com.bankflow.config.ConfigUtils;
import com.bankflow.io.DataCacheService;
import com.bankflow.io.DataLoaderService;
import com.bankflow.io.ExcelReaderImpl;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.ui.AnalysisView;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.ColumnIndices;

import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/**
 * 名称加载任务 - 读取Excel并提取不重复人员名称列表
 * 从 AnalysisController.loadNameList 的 doInBackground 提取
 */
public class LoadNameTask {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(LoadNameTask.class);
    private static final String FIXED_NAME_HEADER = "名称";
    private static final String FIXED_TIME_HEADER = "交易时间";
    private static final Pattern NAME_CLEAN_PATTERN =
            Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");

    /**
     * 当 ConfigUtils.getTargetHeaders() 因运行目录 application.properties 缺失 / 损坏返回 null 时的兜底表头。
     * 必须与 src/main/resources/application.properties 中的 target.headers 保持一致（21 列），
     * 否则银行专用解析器（CCB/ICBC/CMB/BOB/ABC）输出列数会被卡死在默认值上，汇总流水、导出Excel、
     * 以及所有按列索引取数的分析器都会出现列错位或仅展示几列。
     */
    private static final List<String> DEFAULT_ANALYZE_HEADERS = Arrays.asList(
            "名称", "反馈单位", "查询卡号", "本方账号", "本方卡号",
            "交易类型", "借贷标志", "币种", "交易金额", "交易余额",
            "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行",
            "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号",
            "备注", "曾用账号"
    );

    private final TaskContext ctx;
    private final List<String> inputPaths;
    private final String bankType;

    public LoadNameTask(TaskContext ctx, List<String> inputPaths, String bankType) {
        this.ctx = ctx;
        this.inputPaths = inputPaths;
        this.bankType = bankType;
    }

    /**
     * 执行名称加载（原 doInBackground 逻辑）
     * @return [uniqueNames, timeColumnIndex]
     */
    public NameListResult execute() throws Exception {
        AnalysisView view = ctx.view;
        AnalysisResultStore resultStore = ctx.resultStore;
        ExcelReaderImpl excelReader = ctx.excelReader;
        DataLoaderService dataLoaderService = ctx.dataLoaderService;

        // 核查标注：切换案件目录时自动清空内存并加载该目录下的 核查标注.json
        AnnotationService.setCaseDir(inputPaths.get(0));

        List<String> analyzeHeaders = ConfigUtils.getTargetHeaders() != null
                ? ConfigUtils.getTargetHeaders()
                : DEFAULT_ANALYZE_HEADERS;
        List<List<String>> tempExcelData;

        // 根据银行类型路由到不同解析器
        if ("建设银行批量查询".equals(bankType) || "工商银行批量查询".equals(bankType)
                || "招商银行批量查询".equals(bankType) || "北京银行批量查询".equals(bankType)
                || "农业银行批量查询".equals(bankType)) {
            tempExcelData = dataLoaderService.loadWithBankParser(
                    new java.io.File(inputPaths.get(0)), bankType, analyzeHeaders,
                    () -> ctx.isCancelled(),
                    new DataLoaderService.ProgressListener() {
                        @Override public void onProgress(int p, String m) {
                            javax.swing.SwingUtilities.invokeLater(() -> view.updateProgress(p, m));
                        }
                        @Override public void onLog(String m) {
                            javax.swing.SwingUtilities.invokeLater(() -> view.appendLog(m));
                        }
                    });
        } else {
            // 大数据查询：先尝试缓存，缓存未命中再并行读取Excel
            DataCacheService cacheService = new DataCacheService();
            List<List<String>> cached = cacheService.loadFromCache(inputPaths);
            if (cached != null && cached.size() > 1) {
                // 缓存命中，跳过Excel解析
                tempExcelData = cached;
                javax.swing.SwingUtilities.invokeLater(() ->
                        view.appendLog("✅ 缓存命中，跳过Excel解析（" + (cached.size() - 1) + "行）\n"));
                view.updateProgress(25, "缓存加载完成");
            } else {
                // 缓存未命中，正常读取
                tempExcelData = readExcelData(view, excelReader, dataLoaderService, analyzeHeaders);
                // 写入缓存供下次使用
                cacheService.saveToCache(inputPaths, tempExcelData);
            }
        }

        if (ctx.isCancelled()) {
            throw new InterruptedException("用户取消了操作");
        }

        if (tempExcelData.size() <= 1) {
            throw new RuntimeException("Excel无有效数据（仅表头或空文件）");
        }

        log.info("读完文件，有效行（含表头）：" + tempExcelData.size());

        List<String> headerRow = tempExcelData.get(0);
        int foundTimeColumnIndex = -1;
        for (int i = 0; i < headerRow.size(); i++) {
            String header = headerRow.get(i).trim();
            if (header.contains(FIXED_TIME_HEADER)) {
                foundTimeColumnIndex = i;
                break;
            }
        }
        if (foundTimeColumnIndex == -1) {
            throw new RuntimeException("Excel中未找到\"" + FIXED_TIME_HEADER + "\"列，请检查表头");
        }

        // 名称列按表头定位，不能假定固定在第0列：当配置缺失或表头顺序变化时，第0列可能是交易时间
        int nameColumnIndex = ColumnIndices.fromHeader(headerRow).nameIndex;
        if (nameColumnIndex < 0) {
            throw new RuntimeException("Excel中未找到\"" + FIXED_NAME_HEADER + "\"列，请检查表头");
        }

        resultStore.setOriginalData(tempExcelData);
        resultStore.setHeaders(headerRow);
        view.setProgressIndeterminate(false);
        view.updateProgress(30, "数据读取完成");

        // 统一清理名称列
        int nameCleanCount = 0;
        for (int i = 1; i < tempExcelData.size(); i++) {
            List<String> row = tempExcelData.get(i);
            if (row != null && row.size() > nameColumnIndex) {
                String name = row.get(nameColumnIndex);
                if (name != null) {
                    String cleaned = NAME_CLEAN_PATTERN.matcher(name).replaceAll("").trim();
                    if (!name.equals(cleaned)) {
                        row.set(nameColumnIndex, cleaned);
                        nameCleanCount++;
                    }
                }
            }
        }

        Set<String> uniqueNames = new LinkedHashSet<>();
        int totalRows = tempExcelData.size() - 1;
        int processedRows = 0;

        for (int i = 1; i < tempExcelData.size(); i++) {
            if (ctx.isCancelled()) {
                throw new InterruptedException("用户取消了操作");
            }
            List<String> row = tempExcelData.get(i);
            if (row != null && row.size() > nameColumnIndex) {
                String name = row.get(nameColumnIndex).trim();
                if (!name.isEmpty()) {
                    uniqueNames.add(name);
                }
            }
            processedRows++;
            if (processedRows % (totalRows / 10 + 1) == 0 || processedRows == totalRows) {
                int progress = 30 + (int) ((processedRows * 1.0 / totalRows) * 60);
                view.updateProgress(progress, "名称提取中...");
            }
        }

        if (ctx.isCancelled()) {
            throw new InterruptedException("用户取消了操作");
        }

        if (uniqueNames.isEmpty()) {
            throw new RuntimeException("Excel中\"" + FIXED_NAME_HEADER + "\"列无有效数据");
        }

        resultStore.setUniqueNames(uniqueNames);
        return new NameListResult(uniqueNames, foundTimeColumnIndex);
    }

    /** 名称加载结果 */
    public static class NameListResult {
        public final Set<String> uniqueNames;
        public final int timeColumnIndex;

        public NameListResult(Set<String> uniqueNames, int timeColumnIndex) {
            this.uniqueNames = uniqueNames;
            this.timeColumnIndex = timeColumnIndex;
        }
    }

    // ─────────────── Excel读取（并行优化） ───────────────

    /**
     * 读取Excel数据：单批次直接读取，多批次第一批串行+剩余并行
     */
    private List<List<String>> readExcelData(AnalysisView view, ExcelReaderImpl excelReader,
                                              DataLoaderService dataLoaderService,
                                              List<String> analyzeHeaders) throws Exception {
        if (inputPaths.size() == 1) {
            // 单批次：直接读取（内部已并行读取目录中的多文件）
            String path = inputPaths.get(0);
            java.io.File batchFile = new java.io.File(path);
            List<List<String>> part;
            if (batchFile.isFile()) {
                part = excelReader.readSingleFile(path, analyzeHeaders);
            } else if (batchFile.isDirectory()) {
                part = excelReader.read(path, analyzeHeaders);
            } else {
                throw new RuntimeException("批次路径不存在或不是文件/目录: " + path);
            }
            if (part == null || part.size() <= 1) {
                throw new RuntimeException("批次无有效数据（仅表头或空文件）: " + path);
            }
            return part;
        }

        // 多批次：第一批串行获取表头，剩余批次并行读取
        String firstPath = inputPaths.get(0);
        java.io.File firstFile = new java.io.File(firstPath);
        List<List<String>> firstPart;
        if (firstFile.isFile()) {
            firstPart = excelReader.readSingleFile(firstPath, analyzeHeaders);
        } else if (firstFile.isDirectory()) {
            firstPart = excelReader.read(firstPath, analyzeHeaders);
        } else {
            throw new RuntimeException("批次路径不存在: " + firstPath);
        }
        if (firstPart == null || firstPart.size() <= 1) {
            throw new RuntimeException("批次无有效数据: " + firstPath);
        }

        List<String> baseHeader = firstPart.get(0);
        List<List<String>> merged = new ArrayList<>(firstPart);
        view.updateProgress(15, "批次 1/" + inputPaths.size() + " 读取完成");

        // 并行读取剩余批次
        ExecutorService batchPool = Executors.newFixedThreadPool(
                Math.min(4, inputPaths.size() - 1));
        boolean completed = false;
        try {
            List<Future<List<List<String>>>> futures = new ArrayList<>();
            for (int i = 1; i < inputPaths.size(); i++) {
                final String path = inputPaths.get(i);
                futures.add(batchPool.submit(() -> {
                    java.io.File f = new java.io.File(path);
                    if (f.isFile()) {
                        return excelReader.readSingleFile(path, analyzeHeaders);
                    } else if (f.isDirectory()) {
                        return excelReader.read(path, analyzeHeaders);
                    } else {
                        throw new RuntimeException("批次路径不存在: " + path);
                    }
                }));
            }

            for (int i = 0; i < futures.size(); i++) {
                if (ctx.isCancelled()) {
                    throw new InterruptedException("用户取消了操作");
                }
                List<List<String>> part = futures.get(i).get();
                String batchPath = inputPaths.get(i + 1);
                if (part == null || part.size() <= 1) {
                    throw new RuntimeException("批次无有效数据: " + batchPath);
                }
                if (!dataLoaderService.sameHeader(baseHeader, part.get(0))) {
                    throw new RuntimeException("批次表头与第一批次不一致: " + batchPath);
                }
                merged.addAll(part.subList(1, part.size()));
                view.updateProgress(15 + (i + 2) * 10 / inputPaths.size(),
                        "批次 " + (i + 2) + "/" + inputPaths.size() + " 读取完成");
            }
            completed = true;
        } finally {
            if (completed) {
                batchPool.shutdown();
            } else {
                batchPool.shutdownNow();
            }
        }
        log.info("[多批次并行读取] 完成，总数据行: " + (merged.size() - 1));
        return merged;
    }
}
