package com.bankflow.util;

import com.bankflow.config.ColumnNameConfig;
import com.bankflow.model.TransactionRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 数据过滤工具类 - 提供通用的数据行筛选方法
 */
public final class DataFilterUtil {

    /** 姓名清洗正则：半角空白、全角空格、零宽字符 */
    private static final Pattern NAME_CLEAN_PATTERN =
            Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");

    private DataFilterUtil() {
        // 工具类禁止实例化
    }

    /**
     * 姓名归一化：去半角空白、全角空格、零宽字符后 trim，全工程统一口径。
     * @param name 原始姓名，可为 null
     * @return 归一化后的姓名，null 返回空串
     */
    public static String normalizePersonName(String name) {
        if (name == null) {
            return "";
        }
        return NAME_CLEAN_PATTERN.matcher(name).replaceAll("").trim();
    }

    /** 与 normalizePersonName 等价的旧名，供已有调用方使用 */
    public static String normalizeName(String name) {
        return normalizePersonName(name);
    }

    /**
     * 筛选与目标人员相关的数据行。
     * 排除"自转账"交易（名称和对方均为目标人员且借贷标志为"出"的保留）。
     *
     * @param data       原始数据（第一行为表头）
     * @param targetName 目标人员名称
     * @return 筛选后的数据（含表头行）
     */
    public static List<List<String>> filterTargetRelatedData(List<List<String>> data, String targetName) {
        List<List<String>> filteredData = new ArrayList<>();

        if (data == null || data.isEmpty()) {
            return filteredData;
        }

        filteredData.add(data.get(0));

        List<String> header = data.get(0);
        int nameIndex = ColumnNameConfig.findNameColumnIndex(header);
        int counterpartyIndex = ColumnNameConfig.findCounterpartyColumnIndex(header);
        int debitCreditIndex = ColumnNameConfig.findDebitCreditColumnIndex(header);
        String target = normalizePersonName(targetName);

        for (int i = 1; i < data.size(); i++) {
            boolean isTargetRelated = false;
            boolean isSelfTransfer = false;

            if (nameIndex >= 0 && nameIndex < data.get(i).size()) {
                String name = normalizePersonName(data.get(i).get(nameIndex));
                if (name.contains(target)) {
                    isTargetRelated = true;
                }
            }

            if (isTargetRelated && counterpartyIndex >= 0 && counterpartyIndex < data.get(i).size()) {
                String counterparty = normalizePersonName(data.get(i).get(counterpartyIndex));
                if (!counterparty.isEmpty() && counterparty.contains(target)) {
                    isSelfTransfer = true;
                }
            }

            if (isTargetRelated) {
                if (isSelfTransfer) {
                    if (debitCreditIndex >= 0 && debitCreditIndex < data.get(i).size()) {
                        String debitCredit = data.get(i).get(debitCreditIndex).trim();
                        if (debitCredit.contains("出")) {
                            filteredData.add(data.get(i));
                        }
                    } else {
                        filteredData.add(data.get(i));
                    }
                } else {
                    filteredData.add(data.get(i));
                }
            }
        }

        return filteredData;
    }

    /**
     * 仅按"名称"列筛选目标人员的所有交易行（保留自转账的进/出双腿，不做去重）。
     * 适用于账户画像等账户维度统计：自转账对接收方账户是真实的资金流入，
     * 对转出方账户是真实的资金流出，丢弃任何一腿都会导致账户收支统计失真。
     *
     * @param data       原始数据（第一行为表头）
     * @param targetName 目标人员名称
     * @return 筛选后的数据（含表头行）
     */
    public static List<List<String>> filterRowsByName(List<List<String>> data, String targetName) {
        List<List<String>> filteredData = new ArrayList<>();

        if (data == null || data.isEmpty()) {
            return filteredData;
        }

        filteredData.add(data.get(0));

        List<String> header = data.get(0);
        int nameIndex = ColumnNameConfig.findNameColumnIndex(header);
        String target = normalizePersonName(targetName);

        for (int i = 1; i < data.size(); i++) {
            if (nameIndex >= 0 && nameIndex < data.get(i).size()) {
                String name = normalizePersonName(data.get(i).get(nameIndex));
                if (name.contains(target)) {
                    filteredData.add(data.get(i));
                }
            }
        }

        return filteredData;
    }

    /**
     * 与 filterTargetRelatedData 等价的强类型记录版本：
     * 名称包含目标人员；自转账仅保留"出"腿。
     */
    public static List<TransactionRecord> filterTargetRelatedRecords(List<TransactionRecord> records, String targetName) {
        List<TransactionRecord> filtered = new ArrayList<>();
        if (records == null || records.isEmpty()) {
            return filtered;
        }

        String target = normalizePersonName(targetName);
        for (TransactionRecord record : records) {
            if (record == null) continue;
            String name = normalizePersonName(record.name);
            if (!name.contains(target)) continue;

            String counterparty = normalizePersonName(record.counterparty);
            boolean isSelfTransfer = !counterparty.isEmpty() && counterparty.contains(target);

            if (isSelfTransfer) {
                String debitCredit = record.debitCredit != null ? record.debitCredit.trim() : "";
                if (debitCredit.contains("出")) {
                    filtered.add(record);
                }
            } else {
                filtered.add(record);
            }
        }
        return filtered;
    }

    /**
     * 与 filterRowsByName 等价的强类型记录版本：仅按名称匹配，保留自转账双腿。
     */
    public static List<TransactionRecord> filterRecordsByName(List<TransactionRecord> records, String targetName) {
        List<TransactionRecord> filtered = new ArrayList<>();
        if (records == null || records.isEmpty()) {
            return filtered;
        }

        String target = normalizePersonName(targetName);
        for (TransactionRecord record : records) {
            if (record == null) continue;
            String name = normalizePersonName(record.name);
            if (name.contains(target)) {
                filtered.add(record);
            }
        }
        return filtered;
    }
}
