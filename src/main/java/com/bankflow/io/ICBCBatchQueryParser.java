package com.bankflow.io;

import org.apache.poi.ss.usermodel.*;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.*;

/**
 * 工行批量查询Excel文件解析器
 * 解析工行查询结果Sheet，输出标准格式数据
 *
 * 文件结构：
 * - 客户信息行：姓名+身份证、账号、日期范围、卡号，多人时每个新客户前都会插入同样的一行
 * - 表头行：各列列名（不同版本导出的列数、列顺序会变，如新版在前面插入了「工作日期」等列）
 * - 数据行：按表头行的列名取值，部分行缺少尾部列
 *
 * 取值方式：先由表头行建立「列名→列下标」映射，再按列名读取数据行，
 * 不再使用固定列下标，因此导出件增删列不会导致整条下标链错位；
 * 多人场景下重复出现的表头行会重建映射。列名匹配做了去空白和别名兼容，
 * 表头写成「账号」「本方账号」「客户账号」等都能识别。
 */
public class ICBCBatchQueryParser {

    // 客户信息行检测：中文姓名 + 身份证号（新版导出件中同一人可能同时出现18位和15位旧号）
    private static final Pattern PATTERN_NAME_ID = Pattern.compile("([\\u4e00-\\u9fa5]{2,4})(\\d{17}[\\dXx]|\\d{15})");
    // 下挂账号提取（兼容「下挂账号 123」「下挂账号:123」「下挂账号：123」）
    private static final Pattern PATTERN_LINKED_ACCOUNT = Pattern.compile("下挂账号[\\s:：]*([\\d]{6,})");
    // 日期范围提取
    private static final Pattern PATTERN_DATE_RANGE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}[～~]\\d{4}-\\d{2}-\\d{2}");

    // 本方侧字段匹配时排除对方列，避免「对方账号」被当成「账号」
    private static final String[] EXCLUDE_COUNTERPARTY = {"对方", "对手"};

    // 列名别名表（按优先级排列，精确匹配优先，其次包含匹配）
    private static final String[] ALIAS_ACCOUNT = {"账号", "本方账号", "客户账号", "账户", "本方账户", "帐户"};
    private static final String[] ALIAS_CURRENCY = {"币种", "币别", "货币"};
    private static final String[] ALIAS_CARD = {"卡号", "本方卡号", "查询卡号", "银行卡号"};
    private static final String[] ALIAS_TIMESTAMP = {"交易时间戳", "交易时间", "交易日期时间", "日期时间"};
    private static final String[] ALIAS_DEBIT_CREDIT = {"借贷标志", "借贷", "借贷方向", "收付标志", "收支类型"};
    private static final String[] ALIAS_AMOUNT = {"发生额", "交易金额", "发生金额", "金额"};
    private static final String[] ALIAS_BALANCE = {"余额", "交易余额", "账户余额"};
    private static final String[] ALIAS_SUMMARY = {"注释", "摘要", "交易摘要", "交易备注", "备注"};
    private static final String[] ALIAS_CP_ACCOUNT = {"对方账户", "对方账号", "交易对方账号"};
    private static final String[] ALIAS_TELLER = {"柜员号", "交易柜员号", "操作员"};
    private static final String[] ALIAS_CP_NAME = {"对方户名", "交易对方名称", "对方名称", "对方账户名称", "对手方名称"};
    private static final String[] ALIAS_CP_BANK = {"对方开户行名", "对方开户行", "交易对方账号开户行", "对方账号开户行"};

    /**
     * 解析工行批量查询文件
     * @param filePath Excel文件路径
     * @param targetHeaders 标准输出表头
     * @return 标准格式数据（第一行为表头，后续为数据行）
     */
    public static List<List<String>> parse(String filePath, List<String> targetHeaders) {
        try (FileInputStream fis = new FileInputStream(filePath);
             Workbook wb = WorkbookFactory.create(fis)) {
            Sheet sheet = wb.getSheetAt(0);
            return parseSheet(sheet, targetHeaders);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析工行批量查询文件失败: " + e.getMessage(), e);
        }
    }

    /**
     * 解析Sheet内容
     */
    private static List<List<String>> parseSheet(Sheet sheet, List<String> targetHeaders) {
        // 1. 找到表头行
        int headerRowIndex = -1;
        for (int i = 0; i <= Math.min(sheet.getLastRowNum(), 10); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            if (isHeaderRow(row)) {
                headerRowIndex = i;
                break;
            }
        }
        if (headerRowIndex == -1) {
            throw new RuntimeException("未找到工行交易明细表头行（期望包含'账号'和'借贷标志'）");
        }

        // 2. 由表头行建立列名→下标映射
        HeaderColumns columns = resolveColumns(buildHeaderNames(sheet.getRow(headerRowIndex)));
        if (columns.timestamp < 0) {
            throw new RuntimeException("工行交易明细表头中未找到「交易时间戳」列");
        }

        // 3. 逐行解析
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        String currentName = "";
        String linkedAccount = "";

        for (int i = 0; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            // 跳过表头行
            if (i == headerRowIndex) continue;

            // 检测是否为客户信息行（姓名+身份证模式）
            String customerInfo = getCustomerInfoFromRow(row);
            if (customerInfo != null) {
                Matcher m = PATTERN_NAME_ID.matcher(customerInfo);
                if (m.find()) {
                    currentName = m.group(1).trim();
                }
                // 账号优先取信息行里带「下挂账号」标签的值，否则用数据行的账号列
                linkedAccount = extractLinkedAccount(customerInfo);
                continue;
            }

            // 跳过表头行之前的行
            if (i < headerRowIndex) continue;

            // 多人场景下每个客户前会重复出现表头行：重建列名映射后跳过
            if (isHeaderRow(row)) {
                columns = resolveColumns(buildHeaderNames(row));
                continue;
            }

            // 解析数据行
            List<String> dataRow = parseDataRow(row, columns, targetHeaders, currentName, linkedAccount);
            if (dataRow != null) {
                result.add(dataRow);
            }
        }

        return result;
    }

    /**
     * 检查是否为表头行：同时出现本方账号类列名和借贷标志类列名
     */
    private static boolean isHeaderRow(Row row) {
        boolean hasAccount = false;
        boolean hasDebitCredit = false;
        for (int j = 0; j < row.getLastCellNum(); j++) {
            String val = normalizeHeaderText(getCellString(row, j));
            if (val.isEmpty()) continue;
            if (!hasAccount && isOwnAccountHeader(val)) hasAccount = true;
            if (!hasDebitCredit && matchesAlias(val, ALIAS_DEBIT_CREDIT)) hasDebitCredit = true;
        }
        return hasAccount && hasDebitCredit;
    }

    /** 本方账号类列名：「账号」「本方账号」「客户账号」「账户」，排除「对方账号」和「账户物理网点号」这类列 */
    private static boolean isOwnAccountHeader(String val) {
        if (containsAny(val, EXCLUDE_COUNTERPARTY)) return false;
        return val.contains("账号") || val.endsWith("账户") || "账户".equals(val);
    }

    /**
     * 从行中提取客户信息字符串
     * 检测条件：某列包含"姓名+18位身份证"模式，且另一列包含日期范围或"下挂账号"
     * @return 客户信息字符串，如果不是客户信息行则返回null
     */
    private static String getCustomerInfoFromRow(Row row) {
        // 客户信息行特征：列数较少（≤8），且某列包含姓名+身份证
        int cellCount = row.getLastCellNum();
        if (cellCount > 8) return null; // 数据行通常20列以上，客户信息行只有5列左右

        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < cellCount; j++) {
            String val = getCellString(row, j);
            if (!val.isEmpty()) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(val);
            }
        }
        String rowText = sb.toString();

        // 必须同时满足：有姓名+身份证，且有日期范围或下挂账号
        if (PATTERN_NAME_ID.matcher(rowText).find()
                && (PATTERN_DATE_RANGE.matcher(rowText).find() || rowText.contains("下挂账号"))) {
            return rowText;
        }
        return null;
    }

    /** 提取「下挂账号」标签后的账号，没有标签返回空串 */
    private static String extractLinkedAccount(String rowText) {
        Matcher m = PATTERN_LINKED_ACCOUNT.matcher(rowText);
        return m.find() ? m.group(1).trim() : "";
    }

    /**
     * 解析单行数据，输出标准格式
     */
    private static List<String> parseDataRow(Row row, HeaderColumns columns, List<String> targetHeaders,
                                              String name, String linkedAccount) {
        // 按表头映射的列名取值（列缺失或行缺少尾部列时返回空串）
        String txAccount = getCellString(row, columns.account);
        String currency = getCellString(row, columns.currency);
        String txCard = getCellString(row, columns.card);
        String timestamp = getCellString(row, columns.timestamp);
        String debitCreditRaw = getCellString(row, columns.debitCredit);
        String amount = getCellString(row, columns.amount);
        String balance = getCellString(row, columns.balance);
        String summary = getCellString(row, columns.summary);
        String cpAccount = getCellString(row, columns.cpAccount);
        String teller = getCellString(row, columns.teller);
        String cpName = getCellString(row, columns.cpName);
        String cpBank = getCellString(row, columns.cpBank);

        // 跳过无时间戳的行（空行或无效行）
        if (timestamp.isEmpty()) return null;

        // 「下挂账号」标签优先（旧版导出件），否则取数据行的账号列
        String account = linkedAccount.isEmpty() ? txAccount : linkedAccount;

        // 转换时间戳：2015-01-28-13.21.37.533300 → 2015-01-28 13:21:37
        String dateTime = convertTimestamp(timestamp);

        // 转换借贷标志：贷/2→进，借/1→出
        String debitCredit = convertDebitCredit(debitCreditRaw);

        // 构建标准格式行
        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, account, txCard,
                    summary, amount, debitCredit, balance, dateTime,
                    cpName, cpAccount, cpBank, teller, currency);
            dataRow.set(i, value);
        }

        return dataRow;
    }

    /**
     * 转换工行时间戳格式
     * 2015-01-28-13.21.37.533300 → 2015-01-28 13:21:37
     */
    private static String convertTimestamp(String timestamp) {
        if (timestamp == null || timestamp.isEmpty()) return "";
        // 格式：yyyy-MM-dd-HH.mm.ss.SSSSSS
        // 取前19个字符：yyyy-MM-dd-HH.mm.ss
        if (timestamp.length() >= 19) {
            String datePart = timestamp.substring(0, 10);   // 2015-01-28
            String timePart = timestamp.substring(11, 19);  // 13.21.37
            // 将时间中的点替换为冒号
            timePart = timePart.replace('.', ':');
            return datePart + " " + timePart;
        }
        return timestamp;
    }

    /**
     * 转换借贷标志：贷→进，借→出
     * 新版导出件的借贷标志为代码值：1=借（出），2=贷（进），按余额增减核对
     */
    private static String convertDebitCredit(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String value = raw.trim();
        if ("贷".equals(value) || "2".equals(value)) return "进";
        if ("借".equals(value) || "1".equals(value)) return "出";
        return raw;
    }

    /**
     * 根据标准表头名映射到对应的值
     */
    private static String mapToValue(String header, String name, String account, String card,
                                      String summary, String amount, String debitCredit,
                                      String balance, String dateTime,
                                      String cpName, String cpAccount, String cpBank,
                                      String teller, String currency) {
        switch (header) {
            case "名称": return name;
            case "反馈单位": return "中国工商银行";
            case "查询卡号": return card;
            case "本方账号": return account;
            case "本方卡号": return card;
            case "交易类型": return "";
            case "借贷标志": return debitCredit;
            case "币种": return currency;
            case "交易金额": return amount;
            case "交易余额": return balance;
            case "交易时间": return dateTime;
            case "交易对方名称": return cpName;
            case "交易对方账号": return cpAccount;
            case "交易对方账号开户行": return cpBank;
            case "交易摘要": return summary;
            case "交易网点名称": return "";
            case "现金标志": return "";
            case "商户名称": return "";
            case "交易柜员号": return teller;
            case "备注": return "";
            case "曾用账号": return "";
            default: return "";
        }
    }

    /**
     * 读取表头行，得到规范化后的列名列表（下标与列一致）
     */
    private static List<String> buildHeaderNames(Row headerRow) {
        List<String> names = new ArrayList<>();
        if (headerRow == null) return names;
        for (int j = 0; j < headerRow.getLastCellNum(); j++) {
            names.add(normalizeHeaderText(getCellString(headerRow, j)));
        }
        return names;
    }

    /**
     * 建立列名→下标映射：先按别名优先级精确匹配，再做包含匹配（兼容「账号」与「本方账号」这类写法差异）
     * @return 未找到返回 -1
     */
    private static int resolveColumn(List<String> headerNames, String[] aliases, String[] excludeTokens) {
        for (String alias : aliases) {
            for (int j = 0; j < headerNames.size(); j++) {
                if (alias.equals(headerNames.get(j))) return j;
            }
        }
        for (String alias : aliases) {
            for (int j = 0; j < headerNames.size(); j++) {
                String header = headerNames.get(j);
                if (header.isEmpty() || !header.contains(alias)) continue;
                if (excludeTokens != null && containsAny(header, excludeTokens)) continue;
                return j;
            }
        }
        return -1;
    }

    /**
     * 由表头列名解析出各字段的列下标
     */
    private static HeaderColumns resolveColumns(List<String> headerNames) {
        HeaderColumns columns = new HeaderColumns();
        columns.account = resolveColumn(headerNames, ALIAS_ACCOUNT, EXCLUDE_COUNTERPARTY);
        columns.currency = resolveColumn(headerNames, ALIAS_CURRENCY, null);
        columns.card = resolveColumn(headerNames, ALIAS_CARD, EXCLUDE_COUNTERPARTY);
        columns.timestamp = resolveColumn(headerNames, ALIAS_TIMESTAMP, null);
        columns.debitCredit = resolveColumn(headerNames, ALIAS_DEBIT_CREDIT, null);
        columns.amount = resolveColumn(headerNames, ALIAS_AMOUNT, null);
        columns.balance = resolveColumn(headerNames, ALIAS_BALANCE, null);
        columns.summary = resolveColumn(headerNames, ALIAS_SUMMARY, null);
        columns.cpAccount = resolveColumn(headerNames, ALIAS_CP_ACCOUNT, null);
        columns.teller = resolveColumn(headerNames, ALIAS_TELLER, null);
        columns.cpName = resolveColumn(headerNames, ALIAS_CP_NAME, null);
        columns.cpBank = resolveColumn(headerNames, ALIAS_CP_BANK, null);
        return columns;
    }

    /** 去空白（含全角空格、零宽字符） */
    private static String normalizeHeaderText(String text) {
        if (text == null) return "";
        return text.replaceAll("[\\s\\u00A0\\u3000\\u200B\\u200C\\u200D\\uFEFF]+", "").trim();
    }

    /** 列名是否命中任一别名（精确或包含） */
    private static boolean matchesAlias(String value, String[] aliases) {
        for (String alias : aliases) {
            if (alias.equals(value) || value.contains(alias)) return true;
        }
        return false;
    }

    /** 文本是否包含任一排除词 */
    private static boolean containsAny(String value, String[] tokens) {
        for (String token : tokens) {
            if (value.contains(token)) return true;
        }
        return false;
    }

    /**
     * 安全获取单元格字符串值：列下标无效、行缺少该列或单元格为空时返回空串
     */
    private static String getCellString(Row row, int colIndex) {
        if (row == null || colIndex < 0 || colIndex >= row.getLastCellNum()) return "";
        Cell cell = row.getCell(colIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return "";
        return cell.toString().trim();
    }

    /**
     * 表头行解析出的各字段列下标（-1 表示该列不存在）
     */
    private static final class HeaderColumns {
        int account = -1;
        int currency = -1;
        int card = -1;
        int timestamp = -1;
        int debitCredit = -1;
        int amount = -1;
        int balance = -1;
        int summary = -1;
        int cpAccount = -1;
        int teller = -1;
        int cpName = -1;
        int cpBank = -1;
    }
}
