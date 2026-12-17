package com.bankflow.util;

import com.bankflow.config.AppConfig;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.TransactionRecord;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 交易指纹：按 {@code deduplication.fields} 配置的字段组合给一笔流水生成稳定指纹。
 * <p>
 * 手工分类覆盖表以指纹为键定位交易，不依赖行号、流水号或列表下标；
 * 重新加载数据、重启程序后同一笔流水仍然得到同一指纹。取值归一口径与
 * {@link DataDeduplicator} 完全一致（复用其 {@code normalizeValue}），
 * 避免"去重认作一笔、调整认作另一笔"。
 */
public final class TransactionFingerprint {

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 配置缺失或全部字段无法映射时的兜底字段组合（与 AppConfig 默认值一致） */
    private static final String[] DEFAULT_FIELDS = {"名称", "交易时间", "交易金额", "交易摘要", "借贷标志"};
    /** 去重字段是逐笔热路径：按配置原文缓存解析结果，配置变更时自动失效重解析 */
    private static volatile String cachedFieldsRaw;
    private static volatile List<String> cachedFields;

    private TransactionFingerprint() {
    }

    /** 生成交易指纹（SHA-256 十六进制）；record 为 null 时返回空串 */
    public static String of(TransactionRecord record) {
        if (record == null) return "";
        String raw = rawKey(record);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                String part = Integer.toHexString(b & 0xFF);
                if (part.length() == 1) hex.append('0');
                hex.append(part);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // 标准 JRE 必定提供 SHA-256；兜底返回原串，保证功能不中断
            return raw;
        }
    }

    /** 指纹原文：按配置字段顺序取值并用 | 连接；未识别字段跳过，全跳过时用默认字段 */
    private static String rawKey(TransactionRecord record) {
        List<String> fields = dedupFields();
        StringBuilder sb = new StringBuilder();
        int resolved = appendFields(sb, record, fields);
        if (resolved == 0) {
            sb.setLength(0);
            appendFields(sb, record, java.util.Arrays.asList(DEFAULT_FIELDS));
        }
        return sb.toString();
    }

    /** 去重字段列表：按配置原文缓存，避免每笔都 split/stream 重新构造（口径不变） */
    private static List<String> dedupFields() {
        String raw = ConfigUtils.getProperty(AppConfig.DEDUPLICATION_FIELDS,
                AppConfig.DEDUPLICATION_FIELDS_DEFAULT);
        List<String> cached = cachedFields;
        if (cached != null && raw.equals(cachedFieldsRaw)) return cached;
        List<String> parsed = ConfigUtils.getDeduplicationFields();
        cachedFieldsRaw = raw;
        cachedFields = parsed;
        return parsed;
    }

    private static int appendFields(StringBuilder sb, TransactionRecord record, List<String> fields) {
        int resolved = 0;
        for (String field : fields) {
            String value = valueOf(record, field);
            if (value == null) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(DataDeduplicator.normalizeValue(value));
            resolved++;
        }
        return resolved;
    }

    /** 配置字段名 → 交易记录字段值；未识别的字段返回 null（不参与指纹） */
    private static String valueOf(TransactionRecord record, String field) {
        if (field == null) return null;
        String key = field.trim();
        switch (key) {
            case "名称":
            case "姓名":
            case "账户名称":
                return record.name;
            case "交易时间":
                return record.time != null ? record.time.format(TIME_FORMAT) : "";
            case "交易金额":
                return record.amount != null ? record.amount.toPlainString() : "";
            case "交易摘要":
            case "摘要":
                return record.summary;
            case "借贷标志":
                return record.debitCredit;
            default:
                return null;
        }
    }
}
