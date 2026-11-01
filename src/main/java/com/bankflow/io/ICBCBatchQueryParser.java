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
 * - Row 0: 客户信息行（姓名+身份证、卡号、日期范围、下挂账号），多人时每个新客户会插入同样的信息行
 * - Row 1: 表头行（27列）
 * - Row 2+: 数据行（部分行仅24列）
 */
public class ICBCBatchQueryParser {

    // 客户信息行检测：中文姓名 + 18位身份证号
    private static final Pattern PATTERN_NAME_ID = Pattern.compile("([\\u4e00-\\u9fa5]{2,4})(\\d{17}[\\dXx])");
    // 下挂账号提取
    private static final Pattern PATTERN_LINKED_ACCOUNT = Pattern.compile("下挂账号[\\s]*([\\d]+)");
    // 日期范围提取
    private static final Pattern PATTERN_DATE_RANGE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}[～~]\\d{4}-\\d{2}-\\d{2}");

    // 表头关键词
    private static final String HEADER_KEYWORD_1 = "账号";
    private static final String HEADER_KEYWORD_2 = "借贷标志";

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
            throw new RuntimeException("未找到工行交易明细表头行（期望包含'" + HEADER_KEYWORD_1 + "'和'" + HEADER_KEYWORD_2 + "'）");
        }

        // 2. 逐行解析
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        String currentName = "";
        String currentCard = "";
        String currentAccount = "";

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
                // 提取卡号（列索引2）
                currentCard = getCellString(row, 2);
                // 提取账号（优先从"下挂账号"提取，否则取列索引0）
                Matcher am = PATTERN_LINKED_ACCOUNT.matcher(getCellString(row, 4));
                if (am.find()) {
                    currentAccount = am.group(1).trim();
                } else {
                    currentAccount = getCellString(row, 0);
                }
                continue;
            }

            // 跳过表头行之前的行（如Row 0如果是第一条客户信息行已被上面处理）
            if (i < headerRowIndex) continue;

            // 跳过重复的表头行（多人场景下每个客户下面会重复出现表头）
            if (isHeaderRow(row)) continue;

            // 解析数据行
            List<String> dataRow = parseDataRow(row, targetHeaders, currentName, currentCard, currentAccount);
            if (dataRow != null) {
                result.add(dataRow);
            }
        }

        return result;
    }

    /**
     * 检查是否为表头行
     */
    private static boolean isHeaderRow(Row row) {
        boolean hasAccount = false;
        boolean hasDebitCredit = false;
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (HEADER_KEYWORD_1.equals(val)) hasAccount = true;
            if (HEADER_KEYWORD_2.equals(val)) hasDebitCredit = true;
        }
        return hasAccount && hasDebitCredit;
    }

    /**
     * 从行中提取客户信息字符串
     * 检测条件：某列包含"姓名+18位身份证"模式，且另一列包含日期范围或"下挂账号"
     * @return 客户信息字符串，如果不是客户信息行则返回null
     */
    private static String getCustomerInfoFromRow(Row row) {
        // 客户信息行特征：列数较少（≤6），且某列包含姓名+身份证
        int cellCount = row.getLastCellNum();
        if (cellCount > 8) return null; // 数据行通常24-27列，客户信息行只有5列左右

        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < cellCount; j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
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

    /**
     * 解析单行数据，输出标准格式
     */
    private static List<String> parseDataRow(Row row, List<String> targetHeaders,
                                              String name, String card, String account) {
        // 工行固定列索引
        String txAccount = getCellString(row, 0);      // 账号
        String currency = getCellString(row, 1);        // 币种
        String txCard = getCellString(row, 2);          // 卡号
        String timestamp = getCellString(row, 3);       // 交易时间戳
        String debitCreditRaw = getCellString(row, 5);  // 借贷标志
        String amount = getCellString(row, 6);          // 发生额
        String balance = getCellString(row, 7);         // 余额
        String summary = getCellString(row, 8);         // 注释
        String cpAccount = getCellString(row, 9);       // 对方账户
        String teller = getCellString(row, 14);         // 柜员号
        String cpName = getCellStringSafe(row, 24);     // 对方户名（部分行无此列）
        String cpBank = getCellStringSafe(row, 25);     // 对方开户行名（部分行无此列）

        // 跳过无时间戳的行（空行或无效行）
        if (timestamp == null || timestamp.isEmpty()) return null;

        // 转换时间戳：2015-01-28-13.21.37.533300 → 2015-01-28 13:21:37
        String dateTime = convertTimestamp(timestamp);

        // 转换借贷标志：贷→进，借→出
        String debitCredit = convertDebitCredit(debitCreditRaw);

        // 构建标准格式行
        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, txAccount, txCard,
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
     */
    private static String convertDebitCredit(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if ("贷".equals(raw)) return "进";
        if ("借".equals(raw)) return "出";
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
     * 安全获取单元格字符串值（用于表头行之后的固定列索引）
     */
    private static String getCellString(Row row, int colIndex) {
        Cell cell = row.getCell(colIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return "";
        return cell.toString().trim();
    }

    /**
     * 安全获取单元格值，检查列索引是否在行范围内（用于部分行缺少尾部列的情况）
     */
    private static String getCellStringSafe(Row row, int colIndex) {
        if (colIndex >= row.getLastCellNum()) return "";
        Cell cell = row.getCell(colIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return "";
        return cell.toString().trim();
    }
}
