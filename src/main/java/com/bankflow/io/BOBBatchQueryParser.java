package com.bankflow.io;

import org.apache.poi.ss.usermodel.*;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/**
 * 北京银行批量查询Excel文件解析器
 * 解析北京银行纪检监察组查询格式的xlsx文件，输出标准格式数据
 */
public class BOBBatchQueryParser {

    private static final String HEADER_KEYWORD = "发生日期";
    private static final Pattern PATTERN_NAME = Pattern.compile("姓名[:：]\\s*([^\\s]+)");
    private static final Pattern PATTERN_ID = Pattern.compile("证件号[:：]\\s*([^\\s]+)");

    /**
     * 解析北京银行批量查询文件
     * @param filePath Excel文件路径
     * @param targetHeaders 标准输出表头
     * @return 标准格式数据（第一行为表头，后续为数据行）
     */
    public static List<List<String>> parse(String filePath, List<String> targetHeaders) {
        try (FileInputStream fis = new FileInputStream(filePath);
             Workbook wb = WorkbookFactory.create(fis)) {

            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null) {
                throw new RuntimeException("北京银行Excel文件无有效Sheet");
            }
            return parseSheet(sheet, targetHeaders);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析北京银行批量查询文件失败: " + e.getMessage(), e);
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
            throw new RuntimeException("未找到北京银行交易明细表头行（期望包含'" + HEADER_KEYWORD + "'）");
        }

        // 2. 从前几行提取姓名和证件号
        String name = "";
        String idNumber = "";
        for (int i = 0; i < headerRowIndex; i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            String rowText = getRowText(row);
            if (rowText == null) continue;
            if (name.isEmpty()) {
                Matcher m = PATTERN_NAME.matcher(rowText);
                if (m.find()) name = m.group(1).trim();
            }
            if (idNumber.isEmpty()) {
                Matcher m = PATTERN_ID.matcher(rowText);
                if (m.find()) idNumber = m.group(1).trim();
            }
        }

        // 3. 逐行解析数据
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        for (int i = headerRowIndex + 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            List<String> dataRow = parseDataRow(row, colIndexMap, targetHeaders, name, idNumber);
            if (dataRow != null) {
                result.add(dataRow);
            }
        }

        return result;
    }

    /**
     * 检查是否为表头行（包含"发生日期"）
     */
    private static boolean isHeaderRow(Row row) {
        for (int j = 0; j < row.getLastCellNum(); j++) {
            Cell cell = row.getCell(j, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            if (cell == null) continue;
            String val = cell.toString().trim();
            if (val.contains(HEADER_KEYWORD)) return true;
        }
        return false;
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
     * 解析单行数据，输出标准格式
     */
    private static List<String> parseDataRow(Row row, Map<String, Integer> colMap,
                                              List<String> targetHeaders,
                                              String name, String idNumber) {
        String date = getCellString(row, colMap.get("发生日期"));
        if (date.isEmpty()) return null;

        String account = getCellString(row, colMap.get("主账号"));
        String direction = getCellString(row, colMap.get("往来状态"));
        String amountStr = getCellString(row, colMap.get("发生额"));
        String balance = getCellString(row, colMap.get("余额"));
        String summary = getCellString(row, colMap.get("摘要"));
        String channel = getCellString(row, colMap.get("交易渠道"));
        String branch = getCellString(row, colMap.get("发生网点"));
        String teller = getCellString(row, colMap.get("操作员"));
        String currency = getCellString(row, colMap.get("币种"));
        String card = getCellString(row, colMap.get("卡号"));
        String cpAccount = getCellString(row, colMap.get("交易对手账号"));
        String cpName = getCellString(row, colMap.get("交易对手名称"));
        String cpBank = getCellString(row, colMap.get("交易对手发生行"));

        // 金额取绝对值（冲正可能有负数）
        double amountVal = parseDouble(amountStr);
        String amount = amountStr;
        if (amountVal != 0) {
            amount = String.valueOf(Math.abs(amountVal));
        }

        // 往来状态 → 借贷标志
        String debitCredit = "";
        if (direction.contains("转入") || direction.contains("存入")) {
            debitCredit = "进";
        } else if (direction.contains("转出") || direction.contains("支取")) {
            debitCredit = "出";
        }

        // 币种
        String currencyValue = currency.contains("人民币") ? "人民币" : currency;

        // 构建标准格式行
        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, idNumber, account, card, summary,
                    amount, debitCredit, balance, date, cpName, cpAccount, cpBank,
                    branch, teller, currencyValue, channel);
            dataRow.set(i, value);
        }

        return dataRow;
    }

    /**
     * 根据标准表头名映射到对应的值
     */
    private static String mapToValue(String header, String name, String idNumber,
                                      String account, String card, String summary,
                                      String amount, String debitCredit, String balance,
                                      String dateTime, String cpName, String cpAccount,
                                      String cpBank, String branch, String teller,
                                      String currency, String channel) {
        switch (header) {
            case "名称": return name;
            case "反馈单位": return "北京银行";
            case "查询卡号": return "";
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
            case "交易网点名称": return branch;
            case "现金标志": return "";
            case "商户名称": return "";
            case "交易柜员号": return teller;
            case "备注": return "";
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
     * 获取整行文本内容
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
