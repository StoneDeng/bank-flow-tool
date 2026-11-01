package com.bankflow.io;

import org.apache.poi.ss.usermodel.*;

import java.io.FileInputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 农业银行批量查询Excel文件解析器
 * 解析农行流水模板xlsx文件，输出标准格式数据
 *
 * 模板结构（表头在第1行）：
 * 网点名称、客户姓名、客户号、联系电话、帐号、交易日期、交易时间、交易地点、交易网点号、
 * 交易网点名、内部核算账号、传票号、交易金额、交易后金额、交易渠道、对方名称、对方账号、
 * 对方卡号、摘要、长摘要、日志号
 *
 * 关键特征：
 * - 交易金额带符号：负数=出，正数=进
 * - 交易日期 yyyyMMdd + 交易时间 HHmmss → 合并为标准交易时间
 * - 交易后金额 = 账户余额
 * - 空值以字面量 "\N" 占位（如结息行的客户姓名/帐号）
 * - 部分帐号段的客户姓名整段为\N/空：两遍扫描回填
 *   （本方帐号姓名 → 对方卡号/账号交叉引用 → 全文件唯一姓名兜底 → 同段前行携带）
 */
public class ABCBatchQueryParser {

    private static final String NULL_PLACEHOLDER = "\\N";
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // 原始行字段下标
    private static final int F_DATE = 0, F_TIME = 1, F_NAME = 2, F_ACCOUNT = 3, F_AMOUNT = 4,
            F_BALANCE = 5, F_BRANCH = 6, F_CP_NAME = 7, F_CP_ACCOUNT = 8, F_CP_CARD = 9, F_SUMMARY = 10;

    /**
     * 解析农业银行批量查询文件
     * @param filePath Excel文件路径
     * @param targetHeaders 标准输出表头
     * @return 标准格式数据（第一行为表头，后续为数据行）
     */
    public static List<List<String>> parse(String filePath, List<String> targetHeaders) {
        try (FileInputStream fis = new FileInputStream(filePath);
             Workbook wb = WorkbookFactory.create(fis)) {

            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null) {
                throw new RuntimeException("农业银行Excel文件无有效Sheet");
            }
            return parseSheet(sheet, targetHeaders);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析农业银行批量查询文件失败: " + e.getMessage(), e);
        }
    }

    /**
     * 解析Sheet内容
     */
    private static List<List<String>> parseSheet(Sheet sheet, List<String> targetHeaders) {
        // 1. 扫描找到表头行
        int headerRowIndex = -1;
        Map<String, Integer> colIndexMap = new HashMap<>();

        for (int i = 0; i <= Math.min(sheet.getLastRowNum(), 10); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            if (isHeaderRow(row)) {
                headerRowIndex = i;
                colIndexMap = buildColumnIndexMap(row);
                break;
            }
        }

        if (headerRowIndex == -1) {
            throw new RuntimeException("未找到农业银行交易明细表头行（期望包含'交易金额'和'交易日期'）");
        }

        // 2. 第一遍：读取原始行（跳过无日期空行），构建姓名回填映射
        List<String[]> rawRows = new ArrayList<>();
        for (int i = headerRowIndex + 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            String[] raw = readRawRow(row, colIndexMap);
            if (raw != null) {
                rawRows.add(raw);
            }
        }

        Map<String, String> acctNameMap = new HashMap<>();   // 本方帐号 -> 客户姓名
        Map<String, String> cpNameMap = new HashMap<>();     // 对方卡号/对方账号 -> 对方名称
        Set<String> distinctNames = new LinkedHashSet<>();
        for (String[] v : rawRows) {
            String name = v[F_NAME];
            String acct = v[F_ACCOUNT];
            if (!name.isEmpty()) {
                distinctNames.add(name);
                if (!acct.isEmpty()) {
                    acctNameMap.put(acct, name);
                }
            }
            String cpName = v[F_CP_NAME];
            if (!cpName.isEmpty()) {
                if (!v[F_CP_CARD].isEmpty()) cpNameMap.put(v[F_CP_CARD], cpName);
                if (!v[F_CP_ACCOUNT].isEmpty()) cpNameMap.put(v[F_CP_ACCOUNT], cpName);
            }
        }
        // 全文件仅一个姓名时（单客户流水）可作为兜底；多客户文件不启用，避免误归属
        String singleName = distinctNames.size() == 1 ? distinctNames.iterator().next() : null;

        // 3. 第二遍：回填姓名/帐号并映射为标准格式
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        String lastAccount = "";
        String lastName = "";
        for (String[] v : rawRows) {
            String account = v[F_ACCOUNT];
            if (account.isEmpty()) {
                account = lastAccount; // 结息行帐号为\N，携带上一行帐号
            }
            String name = v[F_NAME];
            if (name.isEmpty()) {
                name = acctNameMap.get(account);
                if (name == null) name = cpNameMap.get(account);
                if (name == null) name = singleName;
                if (name == null && !account.isEmpty() && account.equals(lastAccount)) {
                    name = lastName;
                }
                if (name == null) name = "";
            }
            if (!account.isEmpty()) lastAccount = account;
            if (!name.isEmpty()) lastName = name;

            result.add(mapToStandardRow(v, name, account, targetHeaders));
        }

        return result;
    }

    /**
     * 检查是否为表头行（同时包含"交易金额"和"交易日期"）
     */
    private static boolean isHeaderRow(Row row) {
        boolean hasAmount = false;
        boolean hasDate = false;
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (val.contains("交易金额")) hasAmount = true;
            if (val.contains("交易日期")) hasDate = true;
        }
        return hasAmount && hasDate;
    }

    /**
     * 构建列索引映射（列名 -> 列索引）
     */
    private static Map<String, Integer> buildColumnIndexMap(Row headerRow) {
        Map<String, Integer> map = new HashMap<>();
        for (int j = 0; j < headerRow.getLastCellNum(); j++) {
            Cell cell = headerRow.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (!val.isEmpty()) {
                map.put(val, j);
            }
        }
        return map;
    }

    /**
     * 读取原始行关键字段；无交易日期的空行/分隔行返回null
     */
    private static String[] readRawRow(Row row, Map<String, Integer> colMap) {
        String date = getCellString(row, colMap.get("交易日期"));
        if (date.isEmpty()) return null;
        String[] v = new String[11];
        v[F_DATE] = date;
        v[F_TIME] = getCellString(row, colMap.get("交易时间"));
        v[F_NAME] = getCellString(row, colMap.get("客户姓名"));
        v[F_ACCOUNT] = getCellString(row, colMap.get("帐号"));
        v[F_AMOUNT] = getCellString(row, colMap.get("交易金额"));
        v[F_BALANCE] = getCellString(row, colMap.get("交易后金额"));
        v[F_BRANCH] = getCellString(row, colMap.get("交易网点名"));
        v[F_CP_NAME] = getCellString(row, colMap.get("对方名称"));
        v[F_CP_ACCOUNT] = getCellString(row, colMap.get("对方账号"));
        v[F_CP_CARD] = getCellString(row, colMap.get("对方卡号"));
        v[F_SUMMARY] = getCellString(row, colMap.get("摘要"));
        return v;
    }

    /**
     * 将原始行映射为标准格式行（姓名/帐号已回填）
     */
    private static List<String> mapToStandardRow(String[] v, String name, String account,
                                                 List<String> targetHeaders) {
        // 交易金额带符号：负=出，正=进；金额输出取绝对值（保留两位小数）
        double amountVal = parseDouble(v[F_AMOUNT]);
        String debitCredit = "";
        if (amountVal < 0) {
            debitCredit = "出";
        } else if (amountVal > 0) {
            debitCredit = "进";
        }
        String amount = String.format(Locale.ROOT, "%.2f", Math.abs(amountVal));

        // 合并交易时间：yyyyMMdd + HHmmss → yyyy-MM-dd HH:mm:ss
        String dateTime = formatDateTime(v[F_DATE], v[F_TIME]);

        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, account, v[F_SUMMARY], amount,
                    debitCredit, v[F_BALANCE], dateTime, v[F_CP_NAME], v[F_CP_ACCOUNT],
                    v[F_CP_CARD], v[F_BRANCH]);
            dataRow.set(i, value);
        }
        return dataRow;
    }

    /**
     * 根据标准表头名映射到对应的值
     */
    private static String mapToValue(String header, String name, String account, String summary,
                                     String amount, String debitCredit, String balance,
                                     String dateTime, String cpName, String cpAccount,
                                     String cpCard, String branch) {
        switch (header) {
            case "名称": return name;
            case "反馈单位": return "农业银行";
            case "查询卡号": return "";
            case "本方账号": return account;
            case "本方卡号": return account; // 农行"帐号"即以6228银联卡BIN开头的卡号
            case "交易类型": return "";
            case "借贷标志": return debitCredit;
            case "币种": return "人民币";
            case "交易金额": return amount;
            case "交易余额": return balance;
            case "交易时间": return dateTime;
            case "交易对方名称": return cpName;
            case "交易对方账号": return cpCard; // 对方卡号才是对手方真实账号，用于跨流水匹配
            case "交易对方账号开户行": return "";
            case "交易摘要": return summary;
            case "交易网点名称": return branch;
            case "现金标志": return "";
            case "商户名称": return "";
            case "交易柜员号": return "";
            case "备注": return cpAccount; // 对方内部账号降入备注保留
            case "曾用账号": return "";
            default: return "";
        }
    }

    /**
     * 合并农行日期(yyyyMMdd)与时间(HHmmss)为标准 yyyy-MM-dd HH:mm:ss
     */
    private static String formatDateTime(String date, String time) {
        String datePart = formatDateString(date);
        String timePart = formatTimeString(time);
        if (datePart.isEmpty()) {
            return date; // 无法识别的日期原样返回
        }
        if (timePart.isEmpty()) {
            return datePart;
        }
        return datePart + " " + timePart;
    }

    /**
     * yyyyMMdd → yyyy-MM-dd
     */
    private static String formatDateString(String date) {
        if (date == null) return "";
        String d = date.trim();
        // 已是标准格式则直接返回
        if (d.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
            return d.length() >= 10 ? d.substring(0, 10) : d;
        }
        if (d.matches("\\d{8}")) {
            return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
        }
        return "";
    }

    /**
     * HHmmss → HH:mm:ss
     */
    private static String formatTimeString(String time) {
        if (time == null) return "";
        String t = time.trim();
        if (t.matches("\\d{2}:\\d{2}(:\\d{2})?")) {
            return t.length() == 5 ? t + ":00" : t;
        }
        // 数值型可能丢失前导零，先补齐到6位
        if (t.matches("\\d{1,6}")) {
            t = String.format("%6s", t).replace(' ', '0');
            return t.substring(0, 2) + ":" + t.substring(2, 4) + ":" + t.substring(4, 6);
        }
        return "";
    }

    /**
     * 安全获取单元格字符串值
     * - 数值型用 BigDecimal 输出，避免科学计数法（如日期 20111213）
     * - 字面量 "\N" 视为空值
     */
    private static String getCellString(Row row, Integer colIndex) {
        if (colIndex == null || colIndex < 0) return "";
        Cell cell = row.getCell(colIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return "";

        String val;
        switch (cell.getCellType()) {
            case STRING:
                val = cell.getStringCellValue();
                break;
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDateTime ldt = cell.getLocalDateTimeCellValue();
                    val = ldt.format(DATE_TIME_FORMATTER);
                } else {
                    val = BigDecimal.valueOf(cell.getNumericCellValue())
                            .stripTrailingZeros().toPlainString();
                }
                break;
            case BOOLEAN:
                val = String.valueOf(cell.getBooleanCellValue());
                break;
            case FORMULA:
                try {
                    val = cell.getStringCellValue();
                } catch (Exception e) {
                    val = BigDecimal.valueOf(cell.getNumericCellValue())
                            .stripTrailingZeros().toPlainString();
                }
                break;
            default:
                val = "";
        }

        val = val == null ? "" : val.trim();
        if (NULL_PLACEHOLDER.equals(val)) return "";
        return val;
    }

    /**
     * 安全解析double
     */
    private static double parseDouble(String val) {
        if (val == null || val.isEmpty()) return 0;
        try {
            return Double.parseDouble(val.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
