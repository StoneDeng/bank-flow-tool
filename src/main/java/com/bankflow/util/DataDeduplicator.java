package com.bankflow.util;

import com.bankflow.config.ConfigUtils;

import java.util.*;

/**
 * 数据去重工具
 * 支持按配置字段去重，并合并曾用账号信息
 */
public class DataDeduplicator {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(DataDeduplicator.class);

    /**
     * 对原始数据执行去重，返回含曾用账号列的去重结果
     */
    public List<List<String>> deduplicate(List<List<String>> data) {
        if (data == null || data.size() <= 1) {
            return data;
        }

        log.info("=== 开始数据去重 ===");
        log.info("去重前数据行数: " + data.size());
        if (data.size() > 1) {
            log.info("表头: " + data.get(0));
        }

        List<List<String>> result = new ArrayList<>();
        Set<String> seenRows = new HashSet<>();

        List<String> header = new ArrayList<>(data.get(0));
        int accountIndex = -1;
        for (int i = 0; i < header.size(); i++) {
            if ("查询卡号".equals(header.get(i).trim())) {
                accountIndex = i;
                break;
            }
        }

        header.add("曾用账号");
        boolean addedPreviousAccountCol = true;
        int prevAccColIndex = header.size() - 1;
        // 避免全列数据已有"曾用账号"时重复添加
        for (int i = 0; i < header.size() - 1; i++) {
            if ("曾用账号".equals(header.get(i).trim())) {
                header.remove(header.size() - 1);
                addedPreviousAccountCol = false;
                prevAccColIndex = i;
                break;
            }
        }
        result.add(header);

        // 辅助方法：复制行数据，仅在新增曾用账号列时补齐空值
        final boolean needAddEmptyCol = addedPreviousAccountCol;
        java.util.function.Function<List<String>, List<String>> copyRow = row -> {
            List<String> newRow = new ArrayList<>(row);
            if (needAddEmptyCol) newRow.add("");
            return newRow;
        };

        List<String> dedupFields = ConfigUtils.getDeduplicationFields();
        if (dedupFields.isEmpty()) {
            for (int i = 1; i < data.size(); i++) {
                List<String> row = data.get(i);
                if (row == null || row.isEmpty()) continue;
                String rowKey = String.join("|", row);
                if (!seenRows.contains(rowKey)) {
                    seenRows.add(rowKey);
                    result.add(copyRow.apply(row));
                }
            }
            return result;
        }

        List<Integer> dedupIndices = new ArrayList<>();
        for (String field : dedupFields) {
            int index = -1;
            // 先尝试精确匹配（去除首尾空格）
            for (int i = 0; i < header.size(); i++) {
                if (field.equals(header.get(i).trim())) {
                    index = i;
                    break;
                }
            }
            // 如果精确匹配失败，尝试包含匹配（忽略大小写）
            if (index == -1) {
                for (int i = 0; i < header.size(); i++) {
                    String headerField = header.get(i).trim().toLowerCase();
                    String configField = field.toLowerCase();
                    if (headerField.contains(configField) || configField.contains(headerField)) {
                        index = i;
                        break;
                    }
                }
            }
            if (index >= 0) {
                dedupIndices.add(index);
            } else {
                log.warn("去重字段 [" + field + "] 未在表头中找到（表头列数: " + header.size() + "），已跳过");
            }
        }

        if (dedupIndices.isEmpty()) {
            for (int i = 1; i < data.size(); i++) {
                List<String> row = data.get(i);
                if (row == null || row.isEmpty()) continue;
                String rowKey = String.join("|", row);
                if (!seenRows.contains(rowKey)) {
                    seenRows.add(rowKey);
                    result.add(copyRow.apply(row));
                }
            }
            return result;
        }

        Map<String, List<String>> rowKeyToRowMap = new HashMap<>();

        for (int i = 1; i < data.size(); i++) {
            List<String> row = data.get(i);
            if (row == null || row.isEmpty()) continue;

            StringBuilder rowKeyBuilder = new StringBuilder();
            for (Integer index : dedupIndices) {
                if (index < row.size()) {
                    if (rowKeyBuilder.length() > 0) {
                        rowKeyBuilder.append("|");
                    }
                    String value = row.get(index);
                    String normalized = normalizeValue(value);
                    rowKeyBuilder.append(normalized);
                }
            }
            String rowKey = rowKeyBuilder.toString();

            if (!seenRows.contains(rowKey)) {
                seenRows.add(rowKey);
                List<String> newRow = copyRow.apply(row);
                result.add(newRow);
                rowKeyToRowMap.put(rowKey, newRow);
                if (i <= 3) {
                    log.debug("第" + i + "行: 新增记录，去重key=" + rowKey);
                }
            } else {
                log.debug("第" + i + "行: 发现重复记录，去重key=" + rowKey);
                if (accountIndex >= 0 && accountIndex < row.size()) {
                    String account = row.get(accountIndex);
                    if (account != null && !account.trim().isEmpty()) {
                        account = account.trim();
                        List<String> existingRow = rowKeyToRowMap.get(rowKey);
                        if (existingRow != null) {
                            String existingPreviousAccount = existingRow.get(prevAccColIndex);
                            String currentAccount = existingRow.get(accountIndex);
                            if (!account.equals(currentAccount)) {
                                if (existingPreviousAccount == null || existingPreviousAccount.isEmpty()) {
                                    existingRow.set(prevAccColIndex, account);
                                } else if (!existingPreviousAccount.contains(account)) {
                                    existingRow.set(prevAccColIndex, existingPreviousAccount + ", " + account);
                                }
                            }
                        }
                    }
                }
            }
        }

        log.info("=== 数据去重完成 ===");
        log.info("去重后数据行数: " + result.size());
        log.info("移除重复行数: " + (data.size() - result.size()));

        return result;
    }

    /**
     * 去重键取值归一：trim；纯数字（含千分位/小数）去掉分隔符并按两位小数补齐。
     * 手工分类覆盖表的交易指纹复用同一归一口径，保证两边认的是同一笔流水。
     */
    public static String normalizeValue(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.trim();
        if (normalized.isEmpty()) {
            return "";
        }
        if (isNumericValue(normalized)) {
            normalized = normalized.replace(",", "").replace(" ", "");
            int dotIndex = normalized.indexOf('.');
            if (dotIndex == -1) {
                normalized = normalized + ".00";
            } else if (dotIndex == normalized.length() - 1) {
                normalized = normalized + "00";
            } else if (dotIndex == normalized.length() - 2) {
                normalized = normalized + "0";
            }
        }
        return normalized;
    }

    /** 等价于原正则 ^[\d,\.]+$，但不再逐次编译 Pattern（去重与交易指纹共用，属热路径） */
    private static boolean isNumericValue(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < '0' || c > '9') && c != ',' && c != '.') return false;
        }
        return !value.isEmpty();
    }
}
