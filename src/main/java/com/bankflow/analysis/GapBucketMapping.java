package com.bankflow.analysis;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 子类 → 缺口桶的固定映射。A1 与「收支缺口」页签只认这一张表，不再各自解释口径。
 *
 * <p>缺口公式由大类驱动（子类只用于展开明细）：
 * <ul>
 *   <li>收入 =「收入类」大类净额（转入−转出）；</li>
 *   <li>消费 =「消费类」大类净支出（转出−退款，含房产和车位、机动车）；</li>
 *   <li>理财 =「理财类」大类净投入（申购−赎回，含家庭保险净投入）；</li>
 *   <li>贷款 =「贷款类」大类净支出（还本付息−放款），单列参考，不进结余；</li>
 *   <li>年度结余 = 收入 − 消费 − 理财；正数=结余，负数=缺口；</li>
 *   <li>资金往来、待核实不进结余，单独作为「其他资金来源/去向」。</li>
 * </ul>
 * 申报收入仅作对照展示，不参与缺口计算。新增子类会自动进入对应大类，公式无需调整。
 */
public final class GapBucketMapping {

    public enum Bucket {
        LEGAL_INCOME("合法收入"),
        LIVING_CONSUMPTION("生活消费"),
        INTEREST_EXPENSE("利息费用"),
        ASSET_PURCHASE("资产购置"),
        DEBT_PRINCIPAL("负债本金"),
        WEALTH_PRINCIPAL("理财本金"),
        INSURANCE("保险"),
        EXCLUDED("不入缺口");

        private final String label;

        Bucket(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Map<String, Bucket> SUB_TO_BUCKET;

    static {
        Map<String, Bucket> map = new LinkedHashMap<>();
        // 收入类
        map.put(TransactionCategoryAnalyzer.SUB_SALARY, Bucket.LEGAL_INCOME);
        map.put(TransactionCategoryAnalyzer.SUB_INTEREST_INCOME, Bucket.LEGAL_INCOME);
        map.put(TransactionCategoryAnalyzer.SUB_RENT_INCOME, Bucket.LEGAL_INCOME);
        map.put(TransactionCategoryAnalyzer.SUB_OPERATING_INCOME, Bucket.LEGAL_INCOME);
        // 消费类
        map.put(TransactionCategoryAnalyzer.SUB_DAILY, Bucket.LIVING_CONSUMPTION);
        map.put(TransactionCategoryAnalyzer.SUB_MEDICAL, Bucket.LIVING_CONSUMPTION);
        map.put(TransactionCategoryAnalyzer.SUB_UTILITY, Bucket.LIVING_CONSUMPTION);
        map.put(TransactionCategoryAnalyzer.SUB_TRANSPORT, Bucket.LIVING_CONSUMPTION);
        map.put(TransactionCategoryAnalyzer.SUB_CHANNEL, Bucket.LIVING_CONSUMPTION);
        map.put(TransactionCategoryAnalyzer.SUB_HOUSING, Bucket.ASSET_PURCHASE);
        map.put(TransactionCategoryAnalyzer.SUB_VEHICLE, Bucket.ASSET_PURCHASE);
        // 贷款类
        map.put(TransactionCategoryAnalyzer.SUB_LOAN_INTEREST, Bucket.INTEREST_EXPENSE);
        map.put(TransactionCategoryAnalyzer.SUB_CREDIT_CARD_REPAY, Bucket.DEBT_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_MORTGAGE, Bucket.DEBT_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_CAR_LOAN, Bucket.DEBT_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_BUSINESS_LOAN, Bucket.DEBT_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_CONSUMER_LOAN, Bucket.DEBT_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_LOAN, Bucket.DEBT_PRINCIPAL);
        // 理财类
        map.put(TransactionCategoryAnalyzer.SUB_SECURITIES, Bucket.WEALTH_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_FINANCE, Bucket.WEALTH_PRINCIPAL);
        map.put(TransactionCategoryAnalyzer.SUB_INSURANCE, Bucket.INSURANCE);
        // 资金往来 + 待核实：不进缺口
        map.put(TransactionCategoryAnalyzer.SUB_CHANNEL_INBOUND, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_NATURAL, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_FAMILY, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_ORG, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_FX, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_CASH, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_BANK_INTERNAL, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_ACCOUNT, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_MISSING_PARTY, Bucket.EXCLUDED);
        map.put(TransactionCategoryAnalyzer.SUB_UNKNOWN, Bucket.EXCLUDED);
        SUB_TO_BUCKET = Collections.unmodifiableMap(map);
    }

    private GapBucketMapping() {
    }

    /** 未登记的子类（旧缓存/脏值）一律按“不入缺口”处理，避免把未知金额算进 A1。 */
    public static Bucket bucketOf(String subType) {
        return SUB_TO_BUCKET.getOrDefault(subType, Bucket.EXCLUDED);
    }

    public static boolean isLegalIncome(String subType) {
        return bucketOf(subType) == Bucket.LEGAL_INCOME;
    }

    public static boolean isLivingConsumption(String subType) {
        return bucketOf(subType) == Bucket.LIVING_CONSUMPTION;
    }

    /**
     * 从分类落库的期间单元格聚合成缺口行。A1 与页签共用这一个入口。
     *
     * @param stat      分类期间结果（年度/月度均可）
     * @param taxIncome 个税申报收入；仅作对照展示，不参与缺口计算
     */
    public static Totals aggregate(TransactionCategoryAnalyzer.PeriodStat stat, BigDecimal taxIncome) {
        Totals totals = new Totals();
        totals.taxIncome = taxIncome != null ? taxIncome : BigDecimal.ZERO;
        if (stat == null) return totals;

        // 公式只看大类净额，新增子类自动进入，不再枚举具体子类
        totals.incomeNet = stat.netOf(TransactionCategoryAnalyzer.MAJOR_INCOME);
        totals.consumeNet = stat.netOf(TransactionCategoryAnalyzer.MAJOR_CONSUME).negate();
        totals.wealthNet = stat.netOf(TransactionCategoryAnalyzer.MAJOR_WEALTH).negate();
        totals.loanNet = stat.netOf(TransactionCategoryAnalyzer.MAJOR_LOAN).negate();
        totals.otherNet = stat.netOf(TransactionCategoryAnalyzer.MAJOR_TRANSFER)
                .add(stat.netOf(TransactionCategoryAnalyzer.MAJOR_PENDING));
        totals.gapExpense = totals.consumeNet.add(totals.wealthNet);
        totals.balance = totals.incomeNet.subtract(totals.gapExpense);

        // 以下只填展开明细用的桶金额，不参与缺口公式
        for (Map.Entry<String, TransactionCategoryAnalyzer.CellStat> entry : stat.subCells.entrySet()) {
            TransactionCategoryAnalyzer.CellStat cell = entry.getValue();
            if (cell == null) continue;
            Bucket bucket = bucketOf(entry.getKey());
            switch (bucket) {
                case LIVING_CONSUMPTION:
                    totals.livingConsumption = totals.livingConsumption.add(cell.expense);
                    break;
                case INTEREST_EXPENSE:
                    totals.interestExpense = totals.interestExpense.add(cell.expense);
                    break;
                case ASSET_PURCHASE:
                    totals.assetPurchase = totals.assetPurchase.add(cell.expense);
                    break;
                case DEBT_PRINCIPAL:
                    totals.debtPrincipalNet = totals.debtPrincipalNet.add(cell.expense).subtract(cell.income);
                    break;
                case WEALTH_PRINCIPAL:
                    totals.wealthPrincipalNet = totals.wealthPrincipalNet.add(cell.expense).subtract(cell.income);
                    break;
                case INSURANCE:
                    totals.insuranceNet = totals.insuranceNet.add(cell.expense).subtract(cell.income);
                    break;
                default:
                    break;
            }
        }
        return totals;
    }

    /** 一个期间的缺口金额；金额单位均为元。 */
    public static final class Totals {
        /** 缺口公式：收入类净额 */
        public BigDecimal incomeNet = BigDecimal.ZERO;
        /** 缺口公式：消费类净支出（转出−退款） */
        public BigDecimal consumeNet = BigDecimal.ZERO;
        /** 缺口公式：理财类净投入（申购−赎回，含保险） */
        public BigDecimal wealthNet = BigDecimal.ZERO;
        /** 参考值：贷款类净支出（还本付息−放款），不进缺口 */
        public BigDecimal loanNet = BigDecimal.ZERO;
        /** 其他资金来源/去向：资金往来 + 待核实净额，不进缺口 */
        public BigDecimal otherNet = BigDecimal.ZERO;
        public BigDecimal taxIncome = BigDecimal.ZERO;
        public BigDecimal gapExpense = BigDecimal.ZERO;
        /** 年度结余：收入 − 消费 − 理财；正=结余，负=缺口 */
        public BigDecimal balance = BigDecimal.ZERO;

        /** 以下为展开明细用的子桶金额，不参与缺口公式 */
        public BigDecimal livingConsumption = BigDecimal.ZERO;
        public BigDecimal interestExpense = BigDecimal.ZERO;
        public BigDecimal assetPurchase = BigDecimal.ZERO;
        public BigDecimal debtPrincipalNet = BigDecimal.ZERO;
        public BigDecimal wealthPrincipalNet = BigDecimal.ZERO;
        public BigDecimal insuranceNet = BigDecimal.ZERO;
    }
}
