package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.TransactionFingerprint;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 交易分类手工覆盖表：保存在案件根目录下的 {@code 交易分类手动调整.json}。
 * <p>
 * 键为 {@link TransactionFingerprint}（去重键指纹），值为手工指定的子类；
 * 大类不单独存储，统一由 {@code TransactionCategoryAnalyzer.majorOf(sub)} 随子类推导。
 * 文件独立于 {@code .bankflow_cache} 解析缓存：清缓存不会丢失手工调整记录。
 */
public final class CategoryOverrideStore {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(CategoryOverrideStore.class);
    /** 覆盖表文件名（案件根目录下，独立于解析缓存） */
    private static final String FILE_NAME = "交易分类手动调整.json";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final Type MAP_TYPE = new TypeToken<LinkedHashMap<String, Entry>>() { }.getType();

    /** 案件目录来源：默认委托 AnnotationService，可注入替换（测试/多案件） */
    private static volatile CaseDirProvider caseDirProvider = AnnotationService.DEFAULT_PROVIDER;

    /** 注入案件目录提供者；传 null 恢复默认实现 */
    public static void setCaseDirProvider(CaseDirProvider provider) {
        caseDirProvider = provider != null ? provider : AnnotationService.DEFAULT_PROVIDER;
    }

    private CategoryOverrideStore() {
    }

    /** 一条手工调整：指纹 + 手工子类 + 便于"查看"弹窗展示的流水快照 */
    public static class Entry {
        public String sub;
        public String name;
        public String time;
        public String amount;
        public String summary;

        public Entry() {
        }

        Entry(String sub, TransactionRecord record) {
            this.sub = sub;
            if (record != null) {
                this.name = record.name;
                this.time = record.time != null ? record.time.format(TIME_FORMAT) : "";
                this.amount = record.amount != null ? record.amount.toPlainString() : "";
                this.summary = record.summary;
            }
        }
    }

    /** 分类阶段使用：指纹 → 手工子类；无案件目录或文件不存在时返回空表 */
    public static synchronized Map<String, String> loadSubMap() {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> e : readAll().entrySet()) {
            Entry entry = e.getValue();
            if (entry != null && entry.sub != null && !entry.sub.trim().isEmpty()) {
                result.put(e.getKey(), entry.sub.trim());
            }
        }
        return result;
    }

    /**
     * 批量写入手工调整：同一子类覆盖多笔流水（一行聚合的逐笔记录一次写入，只落一次文件）。
     *
     * @return 是否成功落盘；无案件目录、无有效记录或写文件失败时返回 false
     */
    public static synchronized boolean putAll(String sub, List<TransactionRecord> records) {
        if (records == null || records.isEmpty() || sub == null || sub.trim().isEmpty()) {
            return false;
        }
        Map<String, Entry> all = readAll();
        int changed = 0;
        for (TransactionRecord record : records) {
            if (record == null) continue;
            String fingerprint = TransactionFingerprint.of(record);
            if (fingerprint.isEmpty()) continue;
            all.put(fingerprint, new Entry(sub.trim(), record));
            changed++;
        }
        return changed > 0 && writeAll(all);
    }

    private static Map<String, Entry> readAll() {
        Map<String, Entry> result = new LinkedHashMap<>();
        Path file = filePath();
        if (file == null || !Files.exists(file)) return result;
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Entry> loaded = GSON.fromJson(json, MAP_TYPE);
            if (loaded != null) {
                for (Map.Entry<String, Entry> e : loaded.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    Entry entry = e.getValue();
                    if (entry.sub == null || entry.sub.trim().isEmpty()) continue;
                    result.put(e.getKey(), entry);
                }
            }
        } catch (Exception e) {
            log.warn("读取交易分类手动调整失败：" + file + " - " + e.getMessage());
        }
        return result;
    }

    private static boolean writeAll(Map<String, Entry> entries) {
        Path file = filePath();
        if (file == null) {
            log.warn("案件目录未知，无法保存交易分类手动调整");
            return false;
        }
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(entries, MAP_TYPE), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
            return true;
        } catch (IOException e) {
            log.warn("保存交易分类手动调整失败：" + file + " - " + e.getMessage());
            return false;
        }
    }

    private static Path filePath() {
        Path caseDir = caseDirProvider.getCaseDir();
        return caseDir != null ? caseDir.resolve(FILE_NAME) : null;
    }
}
