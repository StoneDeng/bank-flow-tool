package com.bankflow.io.multisource;

import com.bankflow.config.ColumnNameConfig;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.util.BankFlowLogger;

import java.util.*;
import java.util.regex.Pattern;

/**
 * 交易对方提取器
 * 从银行流水数据中提取每个人的关联人（交易对方）
 * 过滤规则：黑名单关键词 + 姓名模式匹配
 */
public class CounterpartyExtractor {
    private static final BankFlowLogger log = BankFlowLogger.getLogger(CounterpartyExtractor.class);

    // 黑名单关键词（排除机构、平台等）
    private static final Set<String> BLACKLIST_KEYWORDS = new HashSet<>(Arrays.asList(
            "支付宝", "财付通", "微信", "银联", "信用社",
            "交易所", "营业部", "分公司",
            "超市", "商场", "酒店", "宾馆", "餐厅", "药房", "医院", "学校",
            "水电", "燃气", "电信", "移动", "联通", "邮政", "快递", "物流",
            "税务局", "社保", "公积金", "财政", "国库"
    ));

    // 真实人名模式：2-4个纯汉字
    private static final Pattern NAME_PATTERN = Pattern.compile("^[\\u4e00-\\u9fa5]{2,4}$");

    // 公司/机构关键词（用于智能判断名称类型）
    private static final String COMPANY_KEYWORDS_REGEX = ".*(?:公司|企业|有限|股份|集团|中心|局|院|所|厅|部|委|办|校|医院|大学|学院|协会|基金会|事务所|分行|支行|食堂|营业部).*";
    private static final Pattern COMPANY_PATTERN = Pattern.compile(COMPANY_KEYWORDS_REGEX);

    /**
     * 从银行流水数据中提取每个人的交易对方关联关系
     *
     * @param data    去重后的交易数据（第一行为表头）
     * @param headers 表头列表
     * @return Map<账户持有人姓名, List<关联关系>>
     */
    public Map<String, List<CounterpartyRelation>> extract(List<List<String>> data, List<String> headers) {
        Map<String, List<CounterpartyRelation>> result = new LinkedHashMap<>();

        if (data == null || data.size() <= 1 || headers == null) {
            return result;
        }

        // 查找关键列索引
        int nameCol = ColumnNameConfig.findNameColumnIndex(headers);
        int counterpartyCol = ColumnNameConfig.findCounterpartyColumnIndex(headers);
        int amountCol = ColumnNameConfig.findAmountColumnIndex(headers);
        int debitCreditCol = ColumnNameConfig.findDebitCreditColumnIndex(headers);
        int timeCol = ColumnNameConfig.findTimeColumnIndex(headers);

        if (nameCol < 0 || counterpartyCol < 0) {
            log.warning("未找到名称列或交易对方列，无法提取关联人");
            return result;
        }

        // 临时存储：Map<账户持有人, Map<交易对方名称, CounterpartyRelation>>
        Map<String, Map<String, CounterpartyRelation>> tempMap = new LinkedHashMap<>();

        // 遍历数据行（跳过表头）
        for (int i = 1; i < data.size(); i++) {
            List<String> row = data.get(i);
            if (row == null || row.size() <= Math.max(nameCol, counterpartyCol)) {
                continue;
            }

            String accountHolder = getCellValue(row, nameCol);
            String counterparty = getCellValue(row, counterpartyCol);

            // 清理空白：Java默认\s不匹配\u00a0(NBSP)和\u3000(全角空格)，必须显式处理
            accountHolder = accountHolder.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "");
            counterparty = counterparty.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "");

            if (accountHolder.isEmpty() || counterparty.isEmpty()) {
                continue;
            }

            // 过滤交易对方
            if (!isValidCounterparty(counterparty)) {
                continue;
            }

            // 获取金额和方向
            double amount = 0;
            boolean isIncoming = false;
            if (amountCol >= 0 && amountCol < row.size()) {
                amount = parseAmount(row.get(amountCol));
            }
            if (debitCreditCol >= 0 && debitCreditCol < row.size()) {
                isIncoming = isIncoming(row.get(debitCreditCol));
            }
            // 获取交易时间（归一化为 yyyy-MM-dd 形式，便于排序与展示）
            String timeStr = normalizeTime(getCellValue(row, timeCol));

            // 按账户持有人分组
            Map<String, CounterpartyRelation> holderMap = tempMap.computeIfAbsent(accountHolder, k -> new LinkedHashMap<>());

            // 累加到同一交易对方
            CounterpartyRelation relation = holderMap.get(counterparty);
            if (relation == null) {
                relation = new CounterpartyRelation(counterparty, "资金往来", "银行流水");
                holderMap.put(counterparty, relation);
            }
            relation.addTransaction(amount, isIncoming, timeStr);
        }

        // 转换为最终结果
        for (Map.Entry<String, Map<String, CounterpartyRelation>> entry : tempMap.entrySet()) {
            List<CounterpartyRelation> relations = new ArrayList<>(entry.getValue().values());
            // 按金额降序排序
            relations.sort((a, b) -> Double.compare(b.getTotalAmount(), a.getTotalAmount()));
            result.put(entry.getKey(), relations);
        }

        log.info("交易对方提取完成：共 " + result.size() + " 个账户持有人，" +
                result.values().stream().mapToInt(List::size).sum() + " 个关联人");

        return result;
    }

    /**
     * 判断交易对方是否为有效个人（过滤机构、平台等）
     */
    private boolean isValidCounterparty(String name) {
        if (name == null || name.trim().isEmpty()) {
            return false;
        }

        // 去掉所有空白字符（含NBSP\u00a0、全角空格\u3000），避免名称尾随空格导致正则不匹配
        String cleaned = name.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "");

        // 排除空值/无意义值
        if (cleaned.equals("无") || cleaned.equals("-") || cleaned.equals("/")) {
            return false;
        }

        // 黑名单关键词匹配
        for (String keyword : BLACKLIST_KEYWORDS) {
            if (cleaned.contains(keyword)) {
                return false;
            }
        }

        // 智能判断：区分纯人名与公司/机构名
        boolean isCompany = COMPANY_PATTERN.matcher(cleaned).matches();
        if (isCompany) {
            // 公司/机构名：允许2-30字
            return cleaned.length() >= 2 && cleaned.length() <= 30;
        } else {
            // 纯人名：保持2-4字限制
            return NAME_PATTERN.matcher(cleaned).matches();
        }
    }

    /**
     * 判断是否为收入（转入）
     * 银行流水借贷标志通常为“进”（收入）/“出”（支出）
     */
    private boolean isIncoming(String debitCredit) {
        if (debitCredit == null || debitCredit.trim().isEmpty()) {
            return false;
        }
        String trimmed = debitCredit.trim();
        return trimmed.contains("进") || trimmed.contains("贷") || trimmed.contains("收");
    }

    /**
     * 解析金额字符串
     */
    private double parseAmount(String amountStr) {
        if (amountStr == null || amountStr.trim().isEmpty()) {
            return 0;
        }
        try {
            String cleaned = amountStr.trim()
                    .replaceAll("[,，\\s]", "")
                    .replaceAll("[¥￥$]", "");
            double value = Double.parseDouble(cleaned);
            // 部分银行导出用负数表示支出，金额本身按绝对值累计，方向交给借贷标志
            return Double.isFinite(value) ? Math.abs(value) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 安全获取单元格值
     */
    private String getCellValue(List<String> row, int colIndex) {
        if (colIndex < 0 || colIndex >= row.size()) {
            return "";
        }
        String value = row.get(colIndex);
        return value != null ? value.trim() : "";
    }


    /**
     * 归一化交易时间字符串为 yyyy-MM-dd 形式，便于排序与展示。
     * 支持：2023-01-15、2023/01/15 12:30:45、20230115、2023年01月15日 等
     */
    private String normalizeTime(String timeStr) {
        if (timeStr == null || timeStr.isEmpty()) {
            return "";
        }
        String s = timeStr.trim();
        // 去掉“年月日”及中文
        s = s.replace("年", "-").replace("月", "-").replace("日", "");
        // 统一分隔符为 -
        s = s.replace("/", "-").replace(".", "-");
        // 仅保留日期部分（去掉时分秒）
        int spaceIdx = s.indexOf(' ');
        if (spaceIdx > 0) {
            s = s.substring(0, spaceIdx);
        }
        // 处理 20230115 这种无分隔符的8位日期
        if (s.matches("^\\d{8}$")) {
            s = s.substring(0, 4) + "-" + s.substring(4, 6) + "-" + s.substring(6, 8);
        }
        // 补零：如 2023-1-5 -> 2023-01-05
        String[] parts = s.split("-");
        if (parts.length == 3) {
            String y = parts[0];
            String m = parts[1].length() == 1 ? "0" + parts[1] : parts[1];
            String d = parts[2].length() == 1 ? "0" + parts[2] : parts[2];
            return y + "-" + m + "-" + d;
        }
        return s;
    }
}
