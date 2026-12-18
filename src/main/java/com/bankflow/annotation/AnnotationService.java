package com.bankflow.annotation;

import com.bankflow.io.CaseDirProvider;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.ColumnIndexFinder;
import com.bankflow.util.DateTimeParser;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 汇总流水核查标注服务
 * 以行内容指纹（名称|本方账号|交易金额|交易时间|交易对方账号，均归一化）为 key，
 * 持久化为案件目录下的 核查标注.json；案件目录不可写时降级到用户目录。
 * 数据重新加载后按案件目录自动恢复。
 */
public class AnnotationService {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AnnotationService.class);

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final DateTimeFormatter STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String FILE_NAME = "核查标注.json";
    // 预编译正则：String.replaceAll 每次调用都会重新编译，指纹计算是每行×多字段的热路径
    private static final java.util.regex.Pattern WS_CLEAN_PATTERN =
            java.util.regex.Pattern.compile("[\\s \u200B]");
    private static final java.util.regex.Pattern AMOUNT_CLEAN_PATTERN =
            java.util.regex.Pattern.compile("[¥￥,\\s]");

    /** 当前案件目录（第一个输入路径）；null 表示尚未加载 */
    private static volatile Path caseDir;

    /**
     * io 层案件级文件（关注名单/人事档案缓存/交易分类手动调整）的默认目录来源。
     * 读取同一个静态 caseDir，未显式注入 provider 时行为与改造前完全一致。
     */
    public static final CaseDirProvider DEFAULT_PROVIDER = AnnotationService::getCaseDir;
    /** 标注缓存：指纹 -> 记录 */
    private static Map<String, AnnotationRecord> annotations = new LinkedHashMap<>();
    /** 案件目录不可写时降级使用的文件 */
    private static Path fallbackStorePath;
    private static boolean fallbackWarned;
    /** 标注变更纪元：任何标注增删改/案件切换都会递增，供后台预构建缓存判断是否已过期 */
    private static volatile int annotationEpoch;

    private AnnotationService() {
    }

    // ==================== 生命周期 ====================

    /**
     * 当前案件根目录（未加载案件时为 null）。供人事档案缓存等案件级文件定位。
     */
    public static Path getCaseDir() {
        return caseDir;
    }

    /** 当前标注变更纪元。后台批量构建缓存时记录起点，完成/复用时比对，变了就作废重算 */
    public static synchronized int getAnnotationEpoch() {
        return annotationEpoch;
    }

    /**
     * 当前案件是否没有任何标注（只读判断）。
     * 供标注缓存预构建短路：零标注时逐行算指纹必然全部返回 null，一条行都不用扫。
     */
    public static synchronized boolean hasAnnotations() {
        return !annotations.isEmpty();
    }

    /**
     * 切换案件目录：清空内存标注并尝试加载该目录下的标注文件
     */
    public static synchronized void setCaseDir(String caseDirPath) {
        annotations = new LinkedHashMap<>();
        fallbackStorePath = null;
        fallbackWarned = false;
        annotationEpoch++;
        if (caseDirPath == null || caseDirPath.trim().isEmpty()) {
            caseDir = null;
            return;
        }
        caseDir = Paths.get(caseDirPath.trim());
        Path store = primaryStorePath();
        if (store != null && Files.exists(store)) {
            try {
                String json = Files.readString(store, StandardCharsets.UTF_8);
                Map<String, AnnotationRecord> loaded = GSON.fromJson(json,
                        new TypeToken<Map<String, AnnotationRecord>>(){}.getType());
                annotations = new LinkedHashMap<>();
                if (loaded != null) {
                    annotations.putAll(loaded);
                }
                logger.info("已加载核查标注 " + annotations.size() + " 条：" + store);
            } catch (Exception e) {
                logger.warn("核查标注文件读取失败，按无标注处理：" + e.getMessage());
                annotations = new LinkedHashMap<>();
            }
        } else {
            logger.info("当前案件暂无核查标注文件（将自动创建）：" + FILE_NAME);
        }
    }

    // ==================== 读写 ====================

    public static synchronized AnnotationRecord get(String fingerprint) {
        return fingerprint == null ? null : annotations.get(fingerprint);
    }

    public static synchronized Map<String, AnnotationRecord> getMap() {
        return Collections.unmodifiableMap(annotations);
    }

    /** 构建标注缓存时用的稳定快照，避免后台线程迭代时被标注改动并发修改 */
    public static synchronized Map<String, AnnotationRecord> snapshotMap() {
        return new LinkedHashMap<>(annotations);
    }

    /**
     * 行索引键：名称|本方账号|交易对方账号（跳过金额/时间两个需要解析归一的字段）。
     * 与 fingerprint 的这些片段完全同源，用作候选行定位，命中后再算完整指纹校验。
     */
    public static String candidateKeyWithIndices(List<String> row, int[] idx) {
        if (row == null || idx == null || idx.length < 5) return null;
        return safeGet(row, idx[0]) + "|" + safeGet(row, idx[1]) + "|" + safeGet(row, idx[4]);
    }

    /** 从完整指纹反推候选键；指纹格式不是 5 段时返回 null，由调用方回退全量扫描 */
    public static String candidateKeyFromFingerprint(String fingerprint) {
        if (fingerprint == null) return null;
        String[] parts = fingerprint.split("\\|", -1);
        if (parts.length != 5) return null;
        return parts[0] + "|" + parts[1] + "|" + parts[4];
    }

    /** 设置标注状态；status 为 null 时连同批注一起清除 */
    public static synchronized void setStatus(String fingerprint, String status) {
        if (fingerprint == null) {
            return;
        }
        if (status == null) {
            annotations.remove(fingerprint);
        } else {
            AnnotationRecord record = annotations.get(fingerprint);
            if (record == null) {
                record = new AnnotationRecord();
                record.setNote("");
                annotations.put(fingerprint, record);
            }
            record.setStatus(status);
            record.setUpdatedTime(now());
        }
        annotationEpoch++;
        saveAsync();
    }

    /** 保存批注；空串视为仅清除批注（保留状态） */
    public static synchronized void setNote(String fingerprint, String note) {
        if (fingerprint == null) {
            return;
        }
        AnnotationRecord record = annotations.get(fingerprint);
        if (record == null) {
            if (note == null || note.trim().isEmpty()) {
                return;
            }
            record = new AnnotationRecord();
            annotations.put(fingerprint, record);
        }
        record.setNote(note == null ? "" : note.trim());
        record.setUpdatedTime(now());
        if (isBlank(record)) {
            annotations.remove(fingerprint);
        }
        annotationEpoch++;
        saveAsync();
    }

    /** 各状态条数统计，key 为状态码 */
    public static synchronized Map<String, Integer> countByStatus() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (AnnotationRecord record : annotations.values()) {
            if (record == null || record.getStatus() == null) {
                continue;
            }
            counts.merge(record.getStatus(), 1, Integer::sum);
        }
        return counts;
    }

    // ==================== 指纹 ====================

    /** 列索引缓存：headers 引用不变时复用，避免每行重复做列名模糊匹配（几十万行级别的首开热点） */
    private static List<String> fpHeadersCache;
    private static int[] fpIndexCache = new int[5];

    /** 按表头引用缓存的指纹列索引：名称/本方账号/交易金额/交易时间/交易对方账号 */
    private static synchronized int[] fingerprintColumnIndices(List<String> headers) {
        if (headers != fpHeadersCache) {
            fpIndexCache = new int[]{
                    ColumnIndexFinder.findColumnIndex(headers, "名称"),
                    ColumnIndexFinder.findColumnIndex(headers, "本方账号"),
                    ColumnIndexFinder.findColumnIndex(headers, "交易金额"),
                    ColumnIndexFinder.findColumnIndex(headers, "交易时间"),
                    ColumnIndexFinder.findColumnIndex(headers, "交易对方账号")
            };
            fpHeadersCache = headers;
        }
        return fpIndexCache;
    }

    /**
     * 计算行内容指纹：名称|本方账号|交易金额|交易时间|交易对方账号（归一化后拼接）
     */
    public static String fingerprint(List<String> headers, List<String> row) {
        if (row == null || row.isEmpty()) {
            return null;
        }
        return fingerprintWithIndices(row, fingerprintColumnIndices(headers));
    }

    /**
     * 取一份独立的指纹列索引快照（克隆）。
     * 供后台线程批量计算时只解析一次列名，同时避免读到别的线程正在替换的共享数组。
     */
    public static synchronized int[] snapshotFingerprintColumnIndices(List<String> headers) {
        return fingerprintColumnIndices(headers).clone();
    }

    /**
     * 用已快照的列索引计算指纹，算法与 {@link #fingerprint(List, List)} 完全一致。
     * 后台批量重建时调用，避免每行都进 synchronized 的列索引缓存。
     */
    public static String fingerprintWithIndices(List<String> row, int[] idx) {
        if (row == null || row.isEmpty() || idx == null || idx.length < 5) {
            return null;
        }
        String name = safeGet(row, idx[0]);
        String account = safeGet(row, idx[1]);
        String amount = normalizeAmount(safeGet(row, idx[2]));
        String time = normalizeTime(safeGet(row, idx[3]));
        String counterpartyAccount = safeGet(row, idx[4]);
        return name + "|" + account + "|" + amount + "|" + time + "|" + counterpartyAccount;
    }

    private static String safeGet(List<String> row, int index) {
        if (index < 0 || index >= row.size()) {
            return "";
        }
        String value = row.get(index);
        return value == null ? "" : WS_CLEAN_PATTERN.matcher(value).replaceAll("");
    }

    private static String normalizeAmount(String raw) {
        String value = raw == null ? "" : AMOUNT_CLEAN_PATTERN.matcher(raw).replaceAll("");
        if (value.isEmpty()) {
            return "";
        }
        try {
            return new BigDecimal(value).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return value;
        }
    }

    /** 共享时间解析器（内部带 LRU 缓存，跨行复用；勿每行新建导致缓存失效） */
    private static final DateTimeParser TIME_PARSER = new DateTimeParser(msg -> {});

    private static String normalizeTime(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        // 快速路径：已是标准 yyyy-MM-dd HH:mm:ss 格式且字段范围合法，免解析直接返回（绝大多数流水命中）
        if (isStandardStamp(value)) {
            return value;
        }
        try {
            LocalDateTime parsed = TIME_PARSER.parse(value);
            if (parsed != null) {
                return parsed.format(STAMP_FORMAT);
            }
        } catch (Exception ignore) {
            // 解析失败回退原始值
        }
        return WS_CLEAN_PATTERN.matcher(value).replaceAll("");
    }

    /** 判断是否为标准时间戳且各字段范围合法（与 DateTimeFormatter SMART 模式解析结果一致） */
    private static boolean isStandardStamp(String v) {
        if (v.length() != 19
                || v.charAt(4) != '-' || v.charAt(7) != '-' || v.charAt(10) != ' '
                || v.charAt(13) != ':' || v.charAt(16) != ':') {
            return false;
        }
        for (int i : new int[]{0, 1, 2, 3, 5, 6, 8, 9, 11, 12, 14, 15, 17, 18}) {
            char c = v.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        int year = (v.charAt(0) - '0') * 1000 + (v.charAt(1) - '0') * 100 + (v.charAt(2) - '0') * 10 + (v.charAt(3) - '0');
        int month = (v.charAt(5) - '0') * 10 + (v.charAt(6) - '0');
        int day = (v.charAt(8) - '0') * 10 + (v.charAt(9) - '0');
        int hour = (v.charAt(11) - '0') * 10 + (v.charAt(12) - '0');
        int minute = (v.charAt(14) - '0') * 10 + (v.charAt(15) - '0');
        int second = (v.charAt(17) - '0') * 10 + (v.charAt(18) - '0');
        if (month < 1 || month > 12 || hour > 23 || minute > 59 || second > 59) {
            return false;
        }
        int[] daysInMonth = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        int maxDay = daysInMonth[month - 1];
        if (month == 2 && year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) {
            maxDay = 29;
        }
        return day >= 1 && day <= maxDay;
    }

    private static boolean isBlank(AnnotationRecord record) {
        return (record.getStatus() == null || record.getStatus().isEmpty())
                && (record.getNote() == null || record.getNote().isEmpty());
    }

    // ==================== 持久化 ====================

    private static Path primaryStorePath() {
        return caseDir == null ? null : caseDir.resolve(FILE_NAME);
    }

    /** 后台线程异步保存，单线程串行执行，避免并发写同一临时文件 */
    private static final java.util.concurrent.ExecutorService SAVE_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "AnnotationSave");
                t.setDaemon(true);
                return t;
            });

    /** 后台串行保存：提交时固定案件文件路径与数据快照，案件切换后不会写串到旧案件文件 */
    private static void saveAsync() {
        Path target = currentStorePath();
        if (target == null) {
            return;
        }
        Map<String, AnnotationRecord> snapshot = new LinkedHashMap<>(annotations);
        SAVE_EXECUTOR.execute(() -> saveSync(target, snapshot));
    }

    private static synchronized Path currentStorePath() {
        Path primary = primaryStorePath();
        if (primary != null && Files.isWritable(primary.getParent())) {
            return primary;
        }
        if (fallbackStorePath == null) {
            String dirName = caseDir == null ? "default" : caseDir.getFileName().toString();
            String fileName = "核查标注_" + dirName + ".json";
            fallbackStorePath = Paths.get(System.getProperty("user.home"),
                    ".bankflow", "notes", fileName);
            if (!fallbackWarned) {
                fallbackWarned = true;
                logger.warn("案件目录不可写，标注将保存到：" + fallbackStorePath);
            }
        }
        return fallbackStorePath;
    }

    /** 写入指定文件：快照与目标路径由提交方固定，写临时文件后原子替换 */
    private static void saveSync(Path target, Map<String, AnnotationRecord> snapshot) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(snapshot), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            logger.warn("核查标注保存失败：" + e.getMessage());
        }
    }

    private static String now() {
        return LocalDateTime.now().format(STAMP_FORMAT);
    }

    // ==================== 展示辅助 ====================

    /** 状态码 -> 中文标签 */
    public static String statusLabel(String status) {
        if (status == null) {
            return "";
        }
        switch (status) {
            case AnnotationRecord.STATUS_VERIFIED:
                return "已核查";
            case AnnotationRecord.STATUS_ATTENTION:
                return "关注";
            case AnnotationRecord.STATUS_KEY:
                return "重点";
            case AnnotationRecord.STATUS_EXCLUDED:
                return "排除";
            default:
                return status;
        }
    }
}
