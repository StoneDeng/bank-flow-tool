package com.bankflow.util;

import com.bankflow.model.TransactionRecord;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本人工资/理财对手方归桶。
 * 家庭资产页与收支缺口（收入申报评分）共用同一判定，避免两边口径漂移。
 */
public final class FamilyFlowClassifier {

    private FamilyFlowClassifier() {
    }

    public static final class Result {
        /** 对手方 → [流入, 流出] */
        public final Map<String, BigDecimal[]> salaryCpFlows = new LinkedHashMap<>();
        public final Map<String, BigDecimal[]> investCpFlows = new LinkedHashMap<>();
    }

    public static Result classify(List<TransactionRecord> personRecords) {
        Result result = new Result();
        if (personRecords == null || personRecords.isEmpty()) {
            return result;
        }

        Map<String, BigDecimal[]> cpAmount = new LinkedHashMap<>();
        Map<String, Set<String>> cpMonths = new LinkedHashMap<>();
        for (TransactionRecord record : personRecords) {
            try {
                String counterparty = record.counterpartyClean != null
                        ? record.counterpartyClean
                        : (record.counterparty != null ? record.counterparty.trim() : "");
                if (counterparty.isEmpty()) continue;
                BigDecimal amount = record.amount;
                if (amount == null || amount.compareTo(BigDecimal.ZERO) == 0) continue;
                // 方向判定唯一出口：TransactionClassifier
                boolean isIncome = TransactionClassifier.isInflow(record);
                BigDecimal[] flow = cpAmount.computeIfAbsent(counterparty,
                        k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                if (isIncome) {
                    flow[0] = flow[0].add(amount);
                } else {
                    flow[1] = flow[1].add(amount);
                }
                flow[2] = flow[2].add(BigDecimal.ONE);
                if (record.time != null) {
                    cpMonths.computeIfAbsent(counterparty, k -> new LinkedHashSet<>())
                            .add(record.time.getYear() + "-" + record.time.getMonthValue());
                }
            } catch (Exception ignored) {
            }
        }

        Set<String> salaryCps = new LinkedHashSet<>();
        for (Map.Entry<String, BigDecimal[]> entry : cpAmount.entrySet()) {
            String cpName = entry.getKey();
            BigDecimal[] flow = entry.getValue();
            if (!SalaryDetector.isSuspectedSalary(cpName, flow[2].intValue(),
                    flow[0], flow[1], cpMonths.get(cpName))) {
                continue;
            }
            result.salaryCpFlows.put(cpName, new BigDecimal[]{flow[0], flow[1]});
            salaryCps.add(cpName);
        }

        for (Map.Entry<String, BigDecimal[]> entry : cpAmount.entrySet()) {
            String cpName = entry.getKey();
            if (salaryCps.contains(cpName) || !isInvestmentCounterparty(cpName)) {
                continue;
            }
            BigDecimal[] flow = entry.getValue();
            result.investCpFlows.put(cpName, new BigDecimal[]{flow[0], flow[1]});
        }
        return result;
    }

    /**
     * 自有理财/基金/保险类账户判定（唯一来源）。
     * 对手方集中度、收支缺口分类、去向归类都必须调用本方法，禁止再各写关键词。
     */
    public static boolean isInvestmentCounterparty(String counterparty) {
        return !matchedWealthRules(counterparty).isEmpty();
    }

    /** 仅按名称形态词判定，等价于 isInvestmentCounterparty，保留语义化入口 */
    public static boolean isWealthCounterparty(String counterparty) {
        return isInvestmentCounterparty(counterparty);
    }

    /**
     * 统一判定：名称形态词命中，或收支缺口已把该对手方归入理财类。
     *
     * @param counterparty     对手方名称（建议传 counterpartyClean）
     * @param classifiedInvest 收支缺口已归为理财的对手方集合
     */
    public static boolean isWealthCounterparty(String counterparty, Set<String> classifiedInvest) {
        if (isInvestmentCounterparty(counterparty)) {
            return true;
        }
        if (counterparty == null || classifiedInvest == null || classifiedInvest.isEmpty()) {
            return false;
        }
        if (classifiedInvest.contains(counterparty)) {
            return true;
        }
        // 仅当名称含空白导致精确键对不上时，才做一次归一化比对
        String normalized = normalize(counterparty);
        if (normalized.equals(counterparty)) {
            return false;
        }
        for (String invest : classifiedInvest) {
            if (normalized.equals(normalize(invest))) {
                return true;
            }
        }
        return false;
    }

    /** 命中的规则清单；空表示不是自有理财类账户 */
    public static java.util.List<String> matchedWealthRules(String counterparty) {
        java.util.List<String> hits = new java.util.ArrayList<>();
        if (counterparty == null || counterparty.trim().isEmpty()) {
            return hits;
        }
        // 经营性/公益类名称优先排除：农产品、水产品、食品商户与慈善基金会不是自有理财
        for (String exclude : WEALTH_EXCLUDES) {
            if (counterparty.contains(exclude)) {
                return hits;
            }
        }
        for (String[] rule : WEALTH_RULES) {
            if ("产品".equals(rule[0]) && !matchesProductForm(counterparty)) {
                continue;
            }
            if (counterparty.contains(rule[0])) {
                hits.add(rule[1]);
            }
        }
        return hits;
    }

    /**
     * 「产品」只看名称形态，避免农产品/水产品等经营主体被单词命中：
     * 以「产品」结尾，或出现产品申购/赎回/实时/净值、净值型等组合特征。
     */
    private static boolean matchesProductForm(String name) {
        return name.endsWith("产品")
                || name.contains("产品申购")
                || name.contains("产品赎回")
                || name.contains("产品实时")
                || name.contains("产品净值")
                || name.contains("净值型");
    }

    /** 对手方清洗唯一出口：与全案姓名归一化同一口径 */
    private static String normalize(String name) {
        return DataFilterUtil.normalizePersonName(name);
    }

    /** 经营/公益类名称排除项：命中即不判为理财，优先于形态词 */
    private static final String[] WEALTH_EXCLUDES = {
            "农产品", "水产品", "食品", "粮油", "蔬果", "蔬菜", "水果", "生鲜", "农副产品",
            "慈善", "基金会", "公益"
    };

    /** 形态词规则：命中任意一条即视为自有理财/基金/保险类账户 */
    private static final String[][] WEALTH_RULES = {
            {"理财", "名称含「理财」"},
            {"基金", "名称含「基金」"},
            {"申购", "名称含「申购」/「申购户」"},
            {"赎回", "名称含「赎回」/「赎回户」"},
            {"净值", "名称含「净值」"},
            {"产品", "名称含「产品」（限产品结尾或产品申购/赎回/实时/净值、净值型）"},
            {"证券", "名称含「证券」"},
            {"信托", "名称含「信托」"},
            {"资管", "名称含「资管」"},
            {"资产管理", "名称含「资产管理」"},
            {"期货", "名称含「期货」"},
            {"股权", "名称含「股权」"},
            {"保险", "名称含「保险」"},
            {"人寿", "名称含「人寿」"},
            {"财险", "名称含「财险」"},
            {"寿险", "名称含「寿险」"},
            {"年金", "名称含「年金」"},
            {"股票", "名称含「股票」"},
            {"债券", "名称含「债券」"},
            {"乾元", "名称含「乾元」"},
            {"日鑫月溢", "名称含「日鑫月溢」"},
            {"日新月异", "名称含「日新月异」"},
            {"建行财富", "名称含「建行财富」"},
            {"大额存单", "名称含「大额存单」"},
            {"结构性存款", "名称含「结构性存款」"},
            {"国债", "名称含「国债」"},
            {"贵金属", "名称含「贵金属」"},
            {"积存金", "名称含「积存金」"},
            {"投资", "名称含「投资」"}
    };
}
