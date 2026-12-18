package com.bankflow.io.multisource;

import com.bankflow.config.ColumnNameConfig;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.NameNormalizer;

import java.util.*;
import java.util.regex.Pattern;

/**
 * 交易对方提取器
 * 从银行流水数据中提取每个人的关联人（交易对方）。
 *
 * 名字校验采用排除式：先排除纯数字、卡号/账号、银行/平台关键词和超长串，
 * 再识别机构；其余 2–12 字（允许间隔号、字母）归为个人，判不准的归为未知类型并保留。
 * 已确认的本方主体直接放行，避免匿名化名称（如“1号”）再次被误杀。
 */
public class CounterpartyExtractor {
    private static final BankFlowLogger log = BankFlowLogger.getLogger(CounterpartyExtractor.class);

    /** 超过该长度的名称视为拼接串/噪音，直接过滤。 */
    private static final int MAX_NAME_LENGTH = 50;
    /** 个人名建议长度 2–12；超出但未命中的归入未知类型，不丢弃。 */
    private static final int MAX_PERSON_LENGTH = 12;

    /** 纯数字（账号、序号等）。 */
    private static final Pattern PURE_DIGITS = Pattern.compile("^\\d+$");
    /** 卡号/账号格式：至少 12 位数字，允许空格和连字符。 */
    private static final Pattern ACCOUNT_LIKE = Pattern.compile("^[\\d\\s\\-]{12,}$");
    /** 个人名：汉字、字母、数字、间隔号/点、连字符、空格，长度 2–12。 */
    private static final Pattern PERSON_LIKE = Pattern.compile("^[\\p{IsHan}A-Za-z0-9·•.\\-\\s]{2,12}$");
    /** 机构名关键词（在排除银行/平台关键词之后使用）。 */
    private static final Pattern ORGANIZATION_LIKE = Pattern.compile(
            ".*(?:公司|企业|有限|股份|集团|中心|局|院|所|厅|部|委|办|校|医院|大学|学院|协会|基金会|事务所|分行|支行|食堂|营业部).*");

    /** 银行/平台关键词：这些主体不作为“人员”进入关联人列表。 */
    private static final String[] BANK_PLATFORM_KEYWORDS = {
            "银行", "信用社", "支付宝", "财付通", "微信", "银联", "交易所"
    };

    /** 短占位噪音：必须整名命中，避免“无锡”等正常名称被“无”误伤。 */
    private static final Set<String> EXACT_NOISE_NAMES = new HashSet<>(Arrays.asList(
            "无", "其他", "未知", "不详", "待清算账户", "现金", "摘要", "备注", "商户", "系统",
            "转账", "消费"
    ));

    /** 历史沿用的机构/平台噪音词，保持原有过滤口径。 */
    private static final String[] LEGACY_NOISE_KEYWORDS = {
            "分公司", "超市", "商场", "酒店", "宾馆", "餐厅", "药房", "医院",
            "学校", "水电", "燃气", "电信", "移动", "联通", "邮政", "快递", "物流",
            "税务局", "社保", "公积金", "财政", "国库"
    };

    private enum NameKind {
        SUBJECT, PERSON, ORGANIZATION, UNKNOWN
    }

    /**
     * 从银行流水数据中提取每个人的交易对方关联关系。
     *
     * @param data         去重后的交易数据（第一行为表头）
     * @param headers      表头列表
     * @param subjectNames 已确认的本方主体名称（可为空）；命中后直接放行，不走名字校验
     * @return Map<账户持有人姓名, List<关联关系>>
     */
    public Map<String, List<CounterpartyRelation>> extract(List<List<String>> data, List<String> headers,
                                                           Set<String> subjectNames) {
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

        Set<String> normalizedSubjects = new LinkedHashSet<>();
        if (subjectNames != null) {
            for (String subject : subjectNames) {
                String normalized = NameNormalizer.normalize(subject);
                if (!normalized.isEmpty()) {
                    normalizedSubjects.add(normalized);
                }
            }
        }

        // 临时存储：Map<账户持有人, Map<交易对方名称, CounterpartyRelation>>
        Map<String, Map<String, CounterpartyRelation>> tempMap = new LinkedHashMap<>();

        int personRows = 0;
        int organizationRows = 0;
        int unknownRows = 0;
        int subjectRows = 0;
        int filteredRows = 0;
        Set<String> filteredNames = new LinkedHashSet<>();
        List<String> filteredSamples = new ArrayList<>();

        // 遍历数据行（跳过表头）
        for (int i = 1; i < data.size(); i++) {
            List<String> row = data.get(i);
            if (row == null || row.size() <= Math.max(nameCol, counterpartyCol)) {
                continue;
            }

            String accountHolder = NameNormalizer.normalize(getCellValue(row, nameCol));
            String counterparty = NameNormalizer.normalize(getCellValue(row, counterpartyCol));

            if (accountHolder.isEmpty() || counterparty.isEmpty()) {
                if (!counterparty.isEmpty()) {
                    filteredRows++;
                    filteredNames.add(counterparty);
                    addSample(filteredSamples, counterparty);
                }
                continue;
            }

            NameKind kind = classifyCounterparty(counterparty, normalizedSubjects);
            if (kind == null) {
                filteredRows++;
                filteredNames.add(counterparty);
                addSample(filteredSamples, counterparty);
                continue;
            }
            switch (kind) {
                case SUBJECT: subjectRows++; break;
                case PERSON: personRows++; break;
                case ORGANIZATION: organizationRows++; break;
                case UNKNOWN: unknownRows++; break;
                default: break;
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

        log.info("交易对方名字校验完成：保留个人=" + personRows + "、机构=" + organizationRows
                + "、未知=" + unknownRows + "、本方主体直通=" + subjectRows
                + "；过滤=" + filteredRows + " 条（唯一名称=" + filteredNames.size()
                + "），过滤样本=" + filteredSamples);
        log.info("交易对方提取完成：共 " + result.size() + " 个账户持有人，" +
                result.values().stream().mapToInt(List::size).sum() + " 个关联人");

        return result;
    }

    /** 兼容旧调用：不传本方主体名单。 */
    public Map<String, List<CounterpartyRelation>> extract(List<List<String>> data, List<String> headers) {
        return extract(data, headers, Collections.<String>emptySet());
    }

    private static void addSample(List<String> samples, String name) {
        if (samples.size() < 8 && !samples.contains(name)) {
            samples.add(name);
        }
    }

    /**
     * 名字分类。返回 null 表示过滤；SUBJECT/PERSON/ORGANIZATION/UNKNOWN 均保留。
     */
    private NameKind classifyCounterparty(String name, Set<String> normalizedSubjects) {
        String cleaned = NameNormalizer.normalize(name);
        if (cleaned.isEmpty()) {
            return null;
        }

        // 已确认的本方主体优先直通，不再进行名字形态校验
        if (normalizedSubjects.contains(cleaned)) {
            return NameKind.SUBJECT;
        }

        // 超长串、纯数字、卡号/账号格式
        if (cleaned.length() > MAX_NAME_LENGTH
                || PURE_DIGITS.matcher(cleaned).matches()
                || ACCOUNT_LIKE.matcher(cleaned).matches()) {
            return null;
        }

        // 银行/平台、历史机构噪音
        if (EXACT_NOISE_NAMES.contains(cleaned)
                || containsAny(cleaned, BANK_PLATFORM_KEYWORDS)
                || containsAny(cleaned, LEGACY_NOISE_KEYWORDS)) {
            return null;
        }

        // 机构名先按关键词判定，避免被后面的个人名长度/字符规则误伤
        if (ORGANIZATION_LIKE.matcher(cleaned).matches()) {
            return NameKind.ORGANIZATION;
        }

        // 2–12 字，允许间隔号和字母；其余归入未知类型，仍保留
        if (cleaned.length() >= 2 && cleaned.length() <= MAX_PERSON_LENGTH
                && PERSON_LIKE.matcher(cleaned).matches()) {
            return NameKind.PERSON;
        }
        return NameKind.UNKNOWN;
    }

    private static boolean containsAny(String value, String[] keywords) {
        for (String keyword : keywords) {
            if (value.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断是否为收入（转入）
     * 银行流水借贷标志通常为“进”（收入）/“出”（支出）
     */
    private boolean isIncoming(String debitCredit) {
        if (debitCredit == null || debitCredit.trim().isEmpty()) {
            return false;
        }
        // 方向判定唯一出口：TransactionClassifier
        return com.bankflow.util.TransactionClassifier.isInflow(debitCredit);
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
