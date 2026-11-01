package com.bankflow.ui.task;

import com.bankflow.config.ConfigUtils;
import com.bankflow.io.ABCBatchQueryParser;
import com.bankflow.io.BOBBatchQueryParser;
import com.bankflow.io.CCBBatchQueryParser;
import com.bankflow.io.CMBBatchQueryParser;
import com.bankflow.io.DataLoaderService;
import com.bankflow.io.ExcelReaderImpl;
import com.bankflow.io.ICBCBatchQueryParser;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.ui.AnalysisView;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.ColumnIndices;

import java.io.File;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 追加流水任务 - 读取新数据合并到已有数据，重新提取人员列表
 * 从 AnalysisController.appendDataAndAnalyze 的 doInBackground 提取
 */
public class AppendDataTask {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(AppendDataTask.class);

    private static final Pattern NAME_CLEAN_PATTERN =
            Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");

    /**
     * 配置缺失时的兜底表头：须与主流程 21 列标准表头保持一致
     * （见 application.properties 的 target.headers / LoadNameTask.DEFAULT_ANALYZE_HEADERS），
     * 否则追加数据会与已有数据列错位。
     */
    private static final List<String> DEFAULT_ANALYZE_HEADERS = Arrays.asList(
            "名称", "反馈单位", "查询卡号", "本方账号", "本方卡号",
            "交易类型", "借贷标志", "币种", "交易金额", "交易余额",
            "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行",
            "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号",
            "备注", "曾用账号"
    );

    private final TaskContext ctx;
    private final String newInputPath;
    private final String bankType;

    public AppendDataTask(TaskContext ctx, String newInputPath, String bankType) {
        this.ctx = ctx;
        this.newInputPath = newInputPath;
        this.bankType = bankType;
    }

    /**
     * 执行追加流水（原 doInBackground 逻辑）
     * @return 追加后的不重复名称集合
     */
    public Set<String> execute() throws Exception {
        AnalysisView view = ctx.view;
        AnalysisResultStore resultStore = ctx.resultStore;
        ExcelReaderImpl excelReader = ctx.excelReader;

        List<List<String>> existingData = resultStore.getOriginalData();
        if (existingData == null || existingData.size() <= 1) {
            throw new RuntimeException("无已有数据，请先使用「加载线索数据」导入初始流水");
        }

        File inputFile = new File(newInputPath);
        List<String> analyzeHeaders = ConfigUtils.getTargetHeaders() != null
                ? ConfigUtils.getTargetHeaders() : DEFAULT_ANALYZE_HEADERS;

        // 1. 读取新数据
        view.updateProgress(10, "读取追加数据...");
        List<List<String>> newData;
        if ("建设银行批量查询".equals(bankType)) {
            newData = CCBBatchQueryParser.parse(newInputPath, analyzeHeaders);
        } else if ("工商银行批量查询".equals(bankType)) {
            newData = ICBCBatchQueryParser.parse(newInputPath, analyzeHeaders);
        } else if ("招商银行批量查询".equals(bankType)) {
            newData = CMBBatchQueryParser.parse(newInputPath, analyzeHeaders);
        } else if ("北京银行批量查询".equals(bankType)) {
            newData = BOBBatchQueryParser.parse(newInputPath, analyzeHeaders);
        } else if ("农业银行批量查询".equals(bankType)) {
            newData = ABCBatchQueryParser.parse(newInputPath, analyzeHeaders);
        } else if (inputFile.isFile()) {
            newData = excelReader.readSingleFile(newInputPath, analyzeHeaders);
        } else {
            newData = excelReader.read(newInputPath, analyzeHeaders);
        }

        if (newData == null || newData.size() <= 1) {
            throw new RuntimeException("追加数据无有效行");
        }
        int addedRows = newData.size() - 1;
        view.appendLog("追加数据行数：" + addedRows + "\n");
        log.info("[AppendDataTask] 追加行数: " + addedRows);

        // 2. 合并到已有 originalData
        view.updateProgress(25, "合并数据...");
        int beforeRows = existingData.size() - 1;
        for (int i = 1; i < newData.size(); i++) {
            existingData.add(newData.get(i));
        }
        int afterRows = existingData.size() - 1;
        view.appendLog("合并完成：原有" + beforeRows + "行 + 追加" + addedRows + "行 = " + afterRows + "行\n");
        resultStore.setOriginalData(existingData);
        log.info("[AppendDataTask] 合并后总行数: " + afterRows);

        // 名称列按表头定位，避免表头顺序变化（如配置缺失回退默认表头）时误取到交易时间列
        int nameColumnIndex = ColumnIndices.fromHeader(existingData.get(0)).nameIndex;
        if (nameColumnIndex < 0) {
            throw new RuntimeException("流水表头中未找到\"名称\"列，请检查数据");
        }

        // 2.5 统一清理名称列
        int nameCleanCount = 0;
        for (int i = 1; i < existingData.size(); i++) {
            List<String> row = existingData.get(i);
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

        // 3. 重新提取 uniqueNames
        view.updateProgress(35, "更新人员列表...");
        Set<String> uniqueNames = new LinkedHashSet<>();
        for (int i = 1; i < existingData.size(); i++) {
            List<String> row = existingData.get(i);
            if (row != null && row.size() > nameColumnIndex) {
                String name = row.get(nameColumnIndex).trim();
                if (!name.isEmpty()) {
                    uniqueNames.add(name);
                }
            }
        }
        resultStore.setUniqueNames(uniqueNames);
        view.appendLog("人员列表更新完成，共" + uniqueNames.size() + "人\n");
        return uniqueNames;
    }
}
