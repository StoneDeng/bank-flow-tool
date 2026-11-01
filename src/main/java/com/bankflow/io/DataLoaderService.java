package com.bankflow.io;

import com.bankflow.io.multisource.BankAccountInfoParser;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.util.BankFlowLogger;

import java.io.File;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * 数据加载服务
 * 职责：Excel数据加载、银行解析器路由、多批次合并、名称回填
 */
public class DataLoaderService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(DataLoaderService.class);
    private static final String FIXED_NAME_HEADER = "名称";

    /** 进度/日志回调接口 */
    public interface ProgressListener {
        void onProgress(int percent, String message);
        void onLog(String message);
    }

    private List<File> caseDirs;
    private volatile Map<String, String> cardToNameMap;
    private final Object cardToNameMapLock = new Object();

    public DataLoaderService() {
    }

    public void setCaseDirs(List<File> caseDirs) {
        this.caseDirs = caseDirs;
        this.cardToNameMap = null;  // 案件目录变化后需重建卡号映射
    }

    private List<File> effectiveCaseDirs() {
        return (caseDirs != null) ? caseDirs : Collections.emptyList();
    }

    /**
     * 文件级名称回填：大数据平台部分银行（如招商银行）返回的交易流水"名称"列全为空，
     * 仅文件名首段带卡号/账号。此处从"银行业金融机构账户信息"数据源按卡号查户名，
     * 回填到名称为空的行，使该卡流水可归属到人员并进入左侧目标人员列表。
     * 由ExcelReader在每读取完一个文件后回调（可能在工作线程/并行线程中执行）。
     */
    public void backfillEmptyNames(File file, List<List<String>> fileData) {
        if (fileData == null || fileData.size() <= 1) return;
        List<String> header = fileData.get(0);
        int nameIdx = -1;
        for (int i = 0; i < header.size(); i++) {
            if (FIXED_NAME_HEADER.equals(header.get(i) == null ? "" : header.get(i).trim())) {
                nameIdx = i;
                break;
            }
        }
        if (nameIdx < 0) return;

        boolean hasEmpty = false;
        for (int i = 1; i < fileData.size(); i++) {
            List<String> row = fileData.get(i);
            if (row != null && nameIdx < row.size()) {
                String name = row.get(nameIdx);
                if (name == null || name.trim().isEmpty()) {
                    hasEmpty = true;
                    break;
                }
            }
        }
        if (!hasEmpty) return;

        // 文件名首段为纯数字卡号/账号时才尝试回填（标准"姓名_证件号_..."命名无需处理）
        String base = file.getName().replaceAll("\\.(?i)xlsx?$", "");
        String[] parts = base.split("_");
        if (parts.length == 0) return;
        String firstSeg = parts[0].trim();
        if (!firstSeg.matches("\\d{8,}")) return;

        String ownerName = lookupCardOwnerName(firstSeg);
        if (ownerName == null || ownerName.isEmpty()) {
            log.warning("警告：文件\"" + file.getName() + "\"名称列全为空，且账户信息数据源中未找到卡号"
                    + firstSeg + "对应的户名，该文件流水无法归属人员");
            return;
        }

        int filledCount = 0;
        for (int i = 1; i < fileData.size(); i++) {
            List<String> row = fileData.get(i);
            if (row != null && nameIdx < row.size()) {
                String name = row.get(nameIdx);
                if (name == null || name.trim().isEmpty()) {
                    row.set(nameIdx, ownerName);
                    filledCount++;
                }
            }
        }
        log.info("[名称回填] " + file.getName() + " 按卡号" + firstSeg + "匹配到\""
                + ownerName + "\"，回填" + filledCount + "行");
    }

    /** 按卡号查户名（映射懒加载，并行读取时仅构建一次） */
    private String lookupCardOwnerName(String cardNo) {
        if (cardToNameMap == null) {
            synchronized (cardToNameMapLock) {
                if (cardToNameMap == null) {
                    cardToNameMap = buildCardToNameMap();
                }
            }
        }
        return cardToNameMap.get(cardNo);
    }

    /**
     * 从"银行业金融机构账户信息（定向查询）"数据源构建 卡号/账号 → 户名 映射
     */
    private Map<String, String> buildCardToNameMap() {
        Map<String, String> map = new HashMap<>();
        List<File> dirs = effectiveCaseDirs();
        if (dirs.isEmpty()) {
            return map;
        }
        try {
            BankAccountInfoParser parser = new BankAccountInfoParser();
            // 多批次：逐个案件根目录扫描账户信息数据源，合并卡号映射
            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs == null) continue;
                for (File subDir : subDirs) {
                    if (!parser.canParse(subDir)) continue;
                    Map<String, List<BankAccountInfo>> byName = parser.parseBankAccountInfos(subDir);
                    for (List<BankAccountInfo> accounts : byName.values()) {
                        for (BankAccountInfo info : accounts) {
                            String card = info.getCardNo();
                            String name = info.getPersonName();
                            if (card != null && !card.trim().isEmpty()
                                    && name != null && !name.trim().isEmpty()
                                    && !name.trim().matches("\\d+[Xx]?")) {
                                map.put(card.trim(), name.trim());
                            }
                        }
                    }
                }
            }
            log.info("[名称回填] 账户信息卡号映射构建完成，共" + map.size() + "个卡号，批次目录数: " + dirs.size());
        } catch (Exception e) {
            log.warning("[名称回填] 构建卡号映射失败: " + e.getMessage());
        }
        return map;
    }

    /**
     * 校验两批数据的表头是否一致（trim后逐列比较，多批次合并前置校验）
     */
    public boolean sameHeader(List<String> a, List<String> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            String x = a.get(i) == null ? "" : a.get(i).trim();
            String y = b.get(i) == null ? "" : b.get(i).trim();
            if (!x.equals(y)) return false;
        }
        return true;
    }

    /**
     * 使用银行专用解析器加载数据（支持单文件和目录）
     */
    public List<List<String>> loadWithBankParser(File inputFile, String bankType,
            List<String> analyzeHeaders, BooleanSupplier isCancelled, ProgressListener listener) throws Exception {
        List<List<String>> allData = new ArrayList<>();
        allData.add(new ArrayList<>(analyzeHeaders)); // 表头

        if (inputFile.isFile()) {
            listener.onProgress(15, "正在读取文件：" + inputFile.getName());
            List<List<String>> fileData = parseBankFile(inputFile.getAbsolutePath(), bankType, analyzeHeaders);
            if (fileData != null && fileData.size() > 1) {
                for (int i = 1; i < fileData.size(); i++) {
                    allData.add(fileData.get(i));
                }
            }
        } else if (inputFile.isDirectory()) {
            File[] files = inputFile.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".xlsx") || name.toLowerCase().endsWith(".xls")
                    || ("招商银行批量查询".equals(bankType) && name.toLowerCase().endsWith(".csv")));
            if (files == null || files.length == 0) {
                throw new RuntimeException("目录中未找到" + ("招商银行批量查询".equals(bankType) ? "CSV文件(.csv)" : "Excel文件(.xlsx/.xls)"));
            }
            listener.onProgress(15, "发现" + files.length + "个" + ("招商银行批量查询".equals(bankType) ? "CSV" : "Excel") + "文件，正在读取...");
            log.info("[loadWithBankParser] 目录: " + inputFile.getAbsolutePath() + ", 文件数: " + files.length);

            int processed = 0;
            for (File file : files) {
                if (isCancelled.getAsBoolean()) throw new InterruptedException("用户取消了操作");
                try {
                    List<List<String>> fileData = parseBankFile(file.getAbsolutePath(), bankType, analyzeHeaders);
                    if (fileData != null && fileData.size() > 1) {
                        for (int i = 1; i < fileData.size(); i++) {
                            allData.add(fileData.get(i));
                        }
                    }
                    processed++;
                    int progress = 15 + (int) (60.0 * processed / files.length);
                    listener.onProgress(progress, "已处理 " + processed + "/" + files.length + " 个文件");
                } catch (Exception e) {
                    log.warning("[loadWithBankParser] 文件解析失败: " + file.getName() + " - " + e.getMessage());
                    listener.onLog("  警告：文件 " + file.getName() + " 解析失败：" + e.getMessage() + "\n");
                }
            }
            log.info("[loadWithBankParser] 读取完成，总数据行数: " + allData.size());
        } else {
            throw new RuntimeException("选择的路径不存在或不是文件/目录");
        }
        return allData;
    }

    /**
     * 解析单个银行专用格式文件
     */
    public static List<List<String>> parseBankFile(String filePath, String bankType, List<String> analyzeHeaders) {
        if ("建设银行批量查询".equals(bankType)) {
            return CCBBatchQueryParser.parse(filePath, analyzeHeaders);
        } else if ("工商银行批量查询".equals(bankType)) {
            return ICBCBatchQueryParser.parse(filePath, analyzeHeaders);
        } else if ("招商银行批量查询".equals(bankType)) {
            return CMBBatchQueryParser.parse(filePath, analyzeHeaders);
        } else if ("北京银行批量查询".equals(bankType)) {
            return BOBBatchQueryParser.parse(filePath, analyzeHeaders);
        } else if ("农业银行批量查询".equals(bankType)) {
            return ABCBatchQueryParser.parse(filePath, analyzeHeaders);
        }
        throw new RuntimeException("不支持的银行类型: " + bankType);
    }
}
