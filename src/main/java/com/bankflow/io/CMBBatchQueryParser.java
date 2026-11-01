package com.bankflow.io;

import java.io.*;
import java.nio.charset.Charset;
import java.util.*;

/**
 * 招商银行批量查询CSV文件解析器
 * 解析GBK编码的CSV文件，输出标准格式数据
 */
public class CMBBatchQueryParser {

    private static final Charset GBK = Charset.forName("GBK");

    // 招行CSV列索引
    private static final int COL_JUDICIAL_NO = 0;      // 司法编号
    private static final int COL_SEQ = 1;               // 序号
    private static final int COL_DATE = 2;              // 交易日期
    private static final int COL_TIME = 3;              // 交易时间
    private static final int COL_CUSTOMER_NO = 4;       // 客户号
    private static final int COL_NAME = 5;              // 客户名称
    private static final int COL_CARD = 6;              // 交易卡号
    private static final int COL_TX_SERIAL = 7;         // 交易流水
    private static final int COL_TX_SET = 8;            // 交易套号
    private static final int COL_BRANCH = 9;            // 交易机构
    private static final int COL_ACCT_CODE = 10;        // 账户代码
    private static final int COL_DIRECTION = 11;        // 交易方向(D:借|C:贷)
    private static final int COL_CURRENCY = 12;         // 币种名称
    private static final int COL_AMOUNT = 13;           // 交易金额
    private static final int COL_BALANCE = 14;          // 联机余额
    private static final int COL_SUMMARY_NAME = 15;     // 摘要名称
    private static final int COL_SUMMARY_TEXT = 16;     // 文字摘要
    private static final int COL_CHANNEL = 17;          // 交易渠道
    private static final int COL_REVERSAL = 18;         // 冲补账标记
    private static final int COL_TELLER = 19;           // 经办柜员
    private static final int COL_CP_ACCOUNT = 20;       // 对方帐号
    private static final int COL_CP_NAME = 21;          // 对方客户名称
    private static final int COL_CP_BANK = 22;          // 对方帐号开户机构名称
    private static final int COL_ID_NUMBER = 51;        // 证件号
    private static final int COL_PHONE = 52;            // 手机号
    private static final int COL_ACCT_NAME = 54;        // 户口名称
    private static final int COL_ACCOUNT = 55;          // 账号

    /**
     * 解析招行批量查询CSV文件
     * @param filePath CSV文件路径
     * @param targetHeaders 标准输出表头
     * @return 标准格式数据（第一行为表头，后续为数据行）
     */
    public static List<List<String>> parse(String filePath, List<String> targetHeaders) {
        List<List<String>> result = new ArrayList<>();
        result.add(new ArrayList<>(targetHeaders));

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(filePath), GBK))) {

            // 读取并验证表头
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new RuntimeException("招行CSV文件为空");
            }
            String[] headers = parseCsvLine(headerLine);
            if (headers.length <= COL_AMOUNT) {
                throw new RuntimeException("招行CSV列数不足，请确认文件格式");
            }

            // 逐行解析
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] fields = parseCsvLine(line);
                if (fields.length <= COL_AMOUNT) continue;

                List<String> dataRow = parseDataRow(fields, targetHeaders);
                if (dataRow != null) {
                    result.add(dataRow);
                }
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析招行批量查询文件失败: " + e.getMessage(), e);
        }

        return result;
    }

    /**
     * 解析CSV行（处理 ="value" 格式）
     */
    private static String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                fields.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        fields.add(sb.toString().trim());

        return fields.toArray(new String[0]);
    }

    /**
     * 解析单行数据，输出标准格式
     */
    private static List<String> parseDataRow(String[] fields, List<String> targetHeaders) {
        String date = getField(fields, COL_DATE);
        String time = getField(fields, COL_TIME);

        // 跳过无日期的行
        if (date.isEmpty()) return null;

        String name = getField(fields, COL_NAME);
        String card = getField(fields, COL_CARD);
        String account = getField(fields, COL_ACCOUNT);
        String direction = getField(fields, COL_DIRECTION);
        String amountStr = getField(fields, COL_AMOUNT);
        String balance = getField(fields, COL_BALANCE);
        String summary = getField(fields, COL_SUMMARY_NAME);
        String summaryText = getField(fields, COL_SUMMARY_TEXT);
        String branch = getField(fields, COL_BRANCH);
        String cpAccount = getField(fields, COL_CP_ACCOUNT);
        String cpName = getField(fields, COL_CP_NAME);
        String cpBank = getField(fields, COL_CP_BANK);
        String teller = getField(fields, COL_TELLER);
        String currency = getField(fields, COL_CURRENCY);
        String idNumber = getField(fields, COL_ID_NUMBER);
        String phone = getField(fields, COL_PHONE);

        // 处理金额和借贷标志
        // 招行格式：负数=借方=出，正数=贷方=进
        String amount = "";
        String debitCredit = "";
        double amountVal = parseDouble(amountStr);

        if (amountVal < 0) {
            // 借方 = 支出
            amount = String.valueOf(-amountVal);
            debitCredit = "出";
        } else if (amountVal > 0) {
            // 贷方 = 收入
            amount = amountStr;
            debitCredit = "进";
        } else {
            amount = amountStr;
        }

        // 合并日期时间
        String dateTime = date;
        if (!time.isEmpty()) {
            dateTime = date + " " + time;
        }

        // 币种处理
        String currencyValue = "";
        if (currency.contains("人民币")) {
            currencyValue = "人民币";
        } else if (!currency.isEmpty()) {
            currencyValue = currency;
        }

        // 构建标准格式行
        List<String> dataRow = new ArrayList<>(Collections.nCopies(targetHeaders.size(), ""));
        for (int i = 0; i < targetHeaders.size(); i++) {
            String header = targetHeaders.get(i);
            String value = mapToValue(header, name, account, card, summary, summaryText,
                    amount, debitCredit, balance, dateTime, cpName, cpAccount, cpBank,
                    branch, teller, currencyValue, idNumber, phone);
            dataRow.set(i, value);
        }

        return dataRow;
    }

    /**
     * 根据标准表头名映射到对应的值
     */
    private static String mapToValue(String header, String name, String account,
                                      String card, String summary, String summaryText,
                                      String amount,
                                      String debitCredit, String balance, String dateTime,
                                      String cpName, String cpAccount, String cpBank,
                                      String branch, String teller, String currency,
                                      String idNumber, String phone) {
        switch (header) {
            case "名称": return name;
            case "反馈单位": return "招商银行";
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
            case "备注": return summaryText;
            case "曾用账号": return "";
            default: return "";
        }
    }

    /**
     * 安全获取字段值
     */
    private static String getField(String[] fields, int index) {
        if (index < 0 || index >= fields.length) return "";
        String val = fields[index].trim();
        // 招行CSV字段以="value"格式包裹，去掉前导=
        if (val.startsWith("=")) {
            val = val.substring(1);
        }
        return val;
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
}
