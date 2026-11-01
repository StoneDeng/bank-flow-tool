package com.bankflow.io;

import org.apache.poi.ss.usermodel.*;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.*;

/**
 * 建行批量查询Excel文件解析器
 * 解析"个人活期明细信息-新一代"Sheet，输出标准格式数据
 */
public class CCBBatchQueryParser {

    private static final String SHEET_NAME_KEYWORD = "个人活期明细信息";
    private static final String HEADER_KEYWORD_1 = "交易日期";
    private static final String HEADER_KEYWORD_2 = "借方发生额";
    private static final String CUSTOMER_INFO_PREFIX = "客户名称";

    // 客户信息行正则：客户名称:XXX，客户编号:XXX，客户账号:XXX，卡号:XXX，币别:XXX
    private static final Pattern PATTERN_NAME = Pattern.compile("客户名称[:：]\\s*([^，,]+)");
    private static final Pattern PATTERN_ACCOUNT = Pattern.compile("客户账号[:：]\\s*([^，,]+)");
    private static final Pattern PATTERN_CARD = Pattern.compile("卡号[:：]\\s*([^，,]+)");
    private static final Pattern PATTERN_CURRENCY = Pattern.compile("币别[:：]\\s*([^，,]+)");

    /**
     * 解析建行批量查询文件
     * @param filePath Excel文件路径
     * @param targetHeaders 标准输出表头
     * @return 标准格式数据（第一行为表头，后续为数据行）
     */
    public static List<List<String>> parse(String filePath, List<String> targetHeaders) {
        try (FileInputStream fis = new FileInputStream(filePath);
             Workbook wb = WorkbookFactory.create(fis)) {
            Sheet sheet = findTransactionSheet(wb);
            if (sheet == null) {
                throw new RuntimeException("未找到建行交易明细Sheet（期望包含'" + SHEET_NAME_KEYWORD + "'）");
            }
            return parseSheet(sheet, targetHeaders);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析建行批量查询文件失败: " + e.getMessage(), e);
        }
    }

    /**
     * 查找交易明细Sheet
     */
    private static Sheet findTransactionSheet(Workbook wb) {
        // 优先按名称查找
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (wb.getSheetName(i).contains(SHEET_NAME_KEYWORD)) {
                return wb.getSheetAt(i);
            }
        }
        // 降级：使用第二个Sheet
        if (wb.getNumberOfSheets() > 1) {
            return wb.getSheetAt(1);
        }
        return null;
    }

    /**
     * 解析Sheet内容
     */
    private static List<List<String>> parseSheet(Sheet sheet, List<String> targetHeaders) {
        // 1. 扫描找到表头行和客户信息段
        int headerRowIndex = -1;
        Map<String, Integer> colIndexMap = new HashMap<>();

        for (int i = 0; i <= Math.min(sheet.getLastRowNum(), 30); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            // 检查是否为表头行
            if (isHeaderRow(row)) {
                headerRowIndex = i;
                colIndexMap = buildColumnIndexMap(row);
                break;
            }
        }

        if (headerRowIndex == -1) {
            throw new RuntimeException("未找到建行交易明细表头行（期望包含'" + HEADER_KEYWORD_1 + "'和'" + HEADER_KEYWORD_2 + "'）");
        }

        // 2. 逐行解析数据
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        String currentName = "";
        String currentAccount = "";
        String currentCard = "";
        String currentCurrency = "";

        for (int i = 0; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            // 检查是否为客户信息行
            String customerInfo = getCustomerInfoFromRow(row);
            if (customerInfo != null) {
                // 解析客户信息
                currentName = extractField(customerInfo, PATTERN_NAME);
                currentAccount = extractField(customerInfo, PATTERN_ACCOUNT);
                currentCard = extractField(customerInfo, PATTERN_CARD);
                currentCurrency = extractField(customerInfo, PATTERN_CURRENCY);
                continue;
            }

            // 跳过表头行及之前的行
            if (i <= headerRowIndex) continue;

            // 跳过查询条件行（如"根据查询条件【身份证号:XXX】查询结果如下："）
            String rowText = getRowText(row);
            if (rowText != null && (rowText.contains("根据查询条件") || rowText.contains("查询结果如下"))) {
                continue;
            }

            // 跳过Sheet名称行（如"个人活期明细信息-新一代"）
            if (rowText != null && rowText.contains("个人活期明细信息")) {
                continue;
            }

            // 跳过重复表头行（包含"交易日期"和"交易时间"等表头关键词）
            if (rowText != null && rowText.contains("交易日期") && rowText.contains("交易时间")) {
                continue;
            }

            // 解析数据行
            List<String> dataRow = parseDataRow(row, colIndexMap, targetHeaders,
                    currentName, currentAccount, currentCard, currentCurrency);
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
        boolean hasDate = false;
        boolean hasDebit = false;
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (val.contains(HEADER_KEYWORD_1)) hasDate = true;
            if (val.contains(HEADER_KEYWORD_2)) hasDebit = true;
        }
        return hasDate && hasDebit;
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
     * 从行中提取客户信息字符串
     * @return 客户信息字符串，如果不是客户信息行则返回null
     */
    private static String getCustomerInfoFromRow(Row row) {
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (val.startsWith(CUSTOMER_INFO_PREFIX) && val.contains("客户账号")) {
                return val;
            }
        }
        return null;
    }

    /**
     * 用正则提取客户信息字段
     */
    private static String extractField(String info, Pattern pattern) {
        Matcher m = pattern.matcher(info);
        if (m.find()) {
            String value = m.group(1).trim();
            // 清理所有空白字符（包括全角空格、零宽字符等）
            return value.replaceAll("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+", "").trim();
        }
        return "";
    }

    /**
     * 解析单行数据，输出标准格式
     */
    private static List<String> parseDataRow(Row row, Map<String, Integer> colMap,
                                              List<String> targetHeaders,
                                              String name, String account, String card, String currency) {
        // 获取各列值
        String date = getCellString(row, colMap.get("交易日期"));
        String time = getCellString(row, colMap.get("交易时间"));

        // 跳过无日期的行（可能是空行或分隔行）
        if (date == null || date.isEmpty()) return null;

        String seq = getCellString(row, colMap.get("明细序号"));
        // 跳过表头重复行（明细序号为"明细序号"文本）
        if ("明细序号".equals(seq)) return null;

        String txCard = getCellString(row, colMap.get("交易卡号"));
        String summary = getCellString(row, colMap.get("摘要"));
        String debitAmt = getCellString(row, colMap.get("借方发生额"));
        String creditAmt = getCellString(row, colMap.get("贷方发生额"));
        String balance = getCellString(row, colMap.get("账户余额"));
        String branchCode = getCellString(row, colMap.get("交易机构号"));
        String branchName = getCellString(row, colMap.get("交易机构名称"));
        String cpAccount = getCellString(row, colMap.get("对方账号"));
        String cpName = getCellString(row, colMap.get("对方户名"));
        String cpBankCode = getCellString(row, colMap.get("对方账号行号"));
        String cpBank = getCellString(row, colMap.get("对方开户行"));
        String teller = getCellString(row, colMap.get("柜员号"));
        String cashFlag = getCellString(row, colMap.get("现支标志"));
        String remark = getCellString(row, colMap.get("交易备注"));

        // 推导交易金额和借贷标志
        String amount = "";
        String debitCredit = "";
        double debitVal = parseDouble(debitAmt);
        double creditVal = parseDouble(creditAmt);

        if (debitVal > 0) {
            amount = debitAmt;
            debitCredit = "出"; // 借方 = 支出
        } else if (creditVal > 0) {
            amount = creditAmt;
            debitCredit = "进"; // 贷方 = 收入
        }

        // 合并交易时间
        String dateTime = date;
        if (time != null && !time.isEmpty()) {
            dateTime = date + " " + time;
        }

        // 构建标准格式行（按target.headers顺序）
        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, account, card, txCard,
                    summary, amount, debitCredit, balance, dateTime,
                    cpName, cpAccount, cpBank, branchName, cashFlag, teller, remark, currency);
            dataRow.set(i, value);
        }

        return dataRow;
    }

    /**
     * 根据标准表头名映射到对应的值
     */
    private static String mapToValue(String header, String name, String account, String card,
                                      String txCard, String summary, String amount,
                                      String debitCredit, String balance, String dateTime,
                                      String cpName, String cpAccount, String cpBank,
                                      String branchName, String cashFlag, String teller,
                                      String remark, String currency) {
        switch (header) {
            case "名称": return name;
            case "反馈单位": return "中国建设银行";
            case "查询卡号": return "";
            case "本方账号": return account;
            case "本方卡号": return !card.isEmpty() ? card : txCard;
            case "交易类型": return "";
            case "借贷标志": return debitCredit;
            case "币种": return currency.endsWith("元") ? currency.substring(0, currency.length() - 1) : currency;
            case "交易金额": return amount;
            case "交易余额": return balance;
            case "交易时间": return dateTime;
            case "交易对方名称": return cpName;
            case "交易对方账号": return cpAccount;
            case "交易对方账号开户行": return cpBank;
            case "交易摘要": return summary;
            case "交易网点名称": return branchName;
            case "现金标志": return cashFlag;
            case "商户名称": return "";
            case "交易柜员号": return teller;
            case "备注": return remark;
            case "曾用账号": return "";
            default: return "";
        }
    }

    /**
     * 安全获取单元格字符串值
     */
    private static String getCellString(Row row, Integer colIndex) {
        if (colIndex == null || colIndex < 0) return "";
        Cell cell = row.getCell(colIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return "";
        return cell.toString().trim();
    }

    /**
     * 安全解析double
     */
    private static double parseDouble(String val) {
        if (val == null || val.isEmpty()) return 0;
        try {
            return Double.parseDouble(val.replace(",", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 获取整行文本内容（用于过滤无用行）
     */
    private static String getRowText(Row row) {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell != null) {
                String val = cell.toString().trim();
                if (!val.isEmpty()) {
                    if (sb.length() > 0) sb.append(" ");
                    sb.append(val);
                }
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }
}
