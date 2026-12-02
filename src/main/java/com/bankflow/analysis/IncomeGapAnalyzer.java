package com.bankflow.analysis;

import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.FamilyFlowClassifier;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 「年度结余（收入 − 消费 − 理财）」审计（GAP_V4）。
 *
 * 口径（务必与界面说明保持一致）：
 *   支出 = 消费类净支出（转出−退款，含房产和车位、机动车）
 *        + 理财类净投入（申购−赎回，含家庭保险净投入）
 *   可解释收入 = 「收入类」大类净额（转入 − 转出）
 *   年度结余 = 可解释收入 − 支出；正数=结余，负数=缺口
 *
 * 贷款类（放款、本金、利息）、资金往来、待核实均不进结余，只作单列参考。
 * 申报收入只在台账中作对照展示，不参与结余计算。
 *
 * 其中：
 *   - 生活消费、贷款利息、保险、合法收入全部由 {@link GapBucketMapping} 从
 *     {@link TransactionCategoryAnalyzer.Summary} 的子类单元格聚合，A1 与收支缺口页签共用同一张表；
 *   - 保险净投入 = 分类「家庭保险」转出 − 转入（与交易类型统计同一个数，同源不重算）；
 *   - 资产购置（房产和车位/机动车）、负债本金（放款/还款/信用卡还款）、
 *     理财本金（证券基金/信托理财申购赎回）均不进缺口，只在台账单列。
 *
 * 刻意不计入缺口的：
 *   - 其他流入（他人转账、借款、还款等）：不计为合法收入，但列出来供人工核实
 *   - 其他转出（转给个人、贷款还款本金等）：不计为消费性支出
 *
 * 资产（房产/车辆）本身不计入支出，只用于和付款流水对撞；找不到付款痕迹的资产单独标记。
 */
public class IncomeGapAnalyzer {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(IncomeGapAnalyzer.class);

    // ==================== 分类关键词 ====================

    /** 消费性支出（用途关键词或对手方商户特征） */
    private static final String[] CONSUMPTION_KEYS = {
            "消费", "购物", "餐饮", "美食", "超市", "商场", "便利店", "百货", "专卖",
            "酒店", "宾馆", "住宿", "影院", "娱乐", "健身", "旅游", "旅行社", "机票",
            "加油", "石化", "石油", "充电", "停车", "高速", "打车", "滴滴", "出行",
            "美团", "饿了么", "淘宝", "天猫", "京东", "拼多多", "抖音", "电商",
            "电信", "移动", "联通", "电力", "水费", "水务", "燃气", "物业", "供暖",
            "医院", "医疗", "药", "诊所", "学校", "教育", "学费", "培训", "幼儿园",
            "装修", "建材", "家居", "家电", "服饰", "服装", "美容", "理发"
    };

    /** 贷款/信用卡还款（本金不计入消费，利息无法自动拆分，整体另列） */
    private static final String[] LOAN_KEYS = {
            "信用卡", "贷记卡", "贷款", "按揭", "房贷", "车贷", "借呗", "花呗",
            "白条", "分期", "小额贷款", "网贷", "还款"
    };

    /** 房产付款对撞窗口：登记日前 18 个月（覆盖期房分期）到后 3 个月 */
    private static final int PROPERTY_DAYS_BEFORE = 540;
    private static final int PROPERTY_DAYS_AFTER = 90;
    /** 车辆付款对撞窗口：登记日前后 45 天 */
    private static final int VEHICLE_DAYS_AROUND = 45;

    /** 无成交价时的最低付款门槛（元） */
    private static final BigDecimal MIN_ASSET_PAYMENT = new BigDecimal("50000");
    /** 车辆付款门槛（元） */
    private static final BigDecimal MIN_VEHICLE_PAYMENT = new BigDecimal("20000");

    // ==================== 结果模型 ====================

    /** 年度/月度台账行 */
    public static class GapRow {
        public int year;
        public int month;              // 年度行为 0
        /** 个税申报收入：仅作对照展示，不参与缺口计算 */
        public BigDecimal taxIncome = BigDecimal.ZERO;
        /** 收入类大类净额（转入 − 转出） */
        public BigDecimal incomeNet = BigDecimal.ZERO;
        /** 消费类大类净支出（转出 − 退款，含房产和车位、机动车） */
        public BigDecimal consumeNet = BigDecimal.ZERO;
        /** 理财类大类净投入（申购 − 赎回，含家庭保险净投入） */
        public BigDecimal wealthNet = BigDecimal.ZERO;
        /** 贷款类大类净支出（还本付息 − 放款）：单列参考，不进缺口 */
        public BigDecimal loanNet = BigDecimal.ZERO;
        /** 资金往来 + 待核实净额：其他资金来源/去向，不进缺口 */
        public BigDecimal otherNet = BigDecimal.ZERO;
        /** 消费子类转出，供台账展开明细 */
        public final Map<String, BigDecimal> consumeBySub = new LinkedHashMap<>();
        /** 理财类转出（取分类落库，明细用） */
        public BigDecimal financeOut = BigDecimal.ZERO;
        /** 理财类转入（取分类落库，明细用） */
        public BigDecimal financeIn = BigDecimal.ZERO;
        /** 保险支出（保费）：取分类落库「家庭保险」转出，明细用 */
        public BigDecimal insuranceBuy = BigDecimal.ZERO;
        /** 保险流入（理赔/退保）：取分类落库「家庭保险」转入，明细用 */
        public BigDecimal insuranceRedeem = BigDecimal.ZERO;

        /** 总支出 = 消费类净支出 + 理财类净投入（贷款类单列参考，不进缺口） */
        public BigDecimal totalExpense() {
            return consumeNet.add(wealthNet);
        }

        /** 收入 = 「收入类」大类净额 */
        public BigDecimal legalIncome() {
            return incomeNet;
        }

        /** 年度结余 = 收入 − 消费 − 理财；正数=结余，负数=缺口 */
        public BigDecimal balance() {
            return legalIncome().subtract(totalExpense());
        }

        /** 缺口金额：结余为负时取绝对值，否则 0 */
        public BigDecimal gap() {
            return balance().signum() < 0 ? balance().negate() : BigDecimal.ZERO;
        }

        public String label() {
            return month > 0 ? String.format("%d-%02d", year, month) : String.valueOf(year);
        }
    }

    /** 一笔对撞命中的付款 */
    public static class AssetPayment {
        public LocalDateTime time;
        public String counterparty;
        public String summary;
        public String bank;
        public String account;
        public BigDecimal amount = BigDecimal.ZERO;
        /** 原始行（用于在汇总流水中定位） */
        public List<String> originalRow;
        /** 去重后数据行号（0 基，不含表头），与 SummaryFlowPanel 的行号定位口径一致 */
        public int sourceRowIndex = -1;
    }

    /** 一处房产/车辆的付款对撞结果 */
    public static class AssetHit {
        public String assetType;       // 房产 / 车辆
        public String assetName;       // 坐落或品牌车牌
        public String registerDate;    // 登记日期原文
        public BigDecimal price;       // 成交价（车辆通常为空）
        public boolean dateMissing;    // 登记日期缺失，无法对撞
        public List<AssetPayment> payments = new ArrayList<>();

        public BigDecimal paidTotal() {
            BigDecimal sum = BigDecimal.ZERO;
            for (AssetPayment p : payments) sum = sum.add(p.amount);
            return sum;
        }

        public boolean hasPaymentTrace() {
            return !payments.isEmpty();
        }
    }

    /** 一笔分类后的交易明细（通用，供台账各列双击穿透核实） */
    public static class CategoryEntry {
        public int category;           // CAT_*
        public boolean income;         // 进账方向（工资冲减/理财申购等为出账方向）
        public LocalDateTime time;
        public String counterparty;
        public BigDecimal amount = BigDecimal.ZERO;
        public String bank;
        public String account;
        public String summary;
        /** 原始行（用于在汇总流水中定位） */
        public List<String> originalRow;
        public int sourceRowIndex = -1;
    }

    /** 按对手方 + 方向的归堆结果，供结论层直接取用，不再自行累加 entries */
    public static class CounterpartyFlow {
        /** 对手方名称（已清洗空白）；空串表示流水对手方缺失 */
        public String name = "";
        public BigDecimal inflow = BigDecimal.ZERO;
        public int inflowCount;
        public BigDecimal outflow = BigDecimal.ZERO;
        public int outflowCount;
        /** 该对手方已被工资分析认定为工资/代发 */
        public boolean salarySource;
        /** 该对手方已被理财识别认定为投资/理财/保险 */
        public boolean investment;

        /** 进 + 出，用于排序 */
        public BigDecimal gross() {
            return inflow.add(outflow);
        }

        public BigDecimal net() {
            return inflow.subtract(outflow);
        }

        public int totalCount() {
            return inflowCount + outflowCount;
        }

        public boolean blank() {
            return name == null || name.isEmpty();
        }

        /** 净方向：净流入 / 净流出 / 进出持平 */
        public String netDirection() {
            int sign = net().signum();
            return sign > 0 ? "净流入" : sign < 0 ? "净流出" : "进出持平";
        }
    }

    /** 审计结果 */
    public static class Result {
        public String person;
        public List<GapRow> years = new ArrayList<>();
        public List<GapRow> months = new ArrayList<>();
        public GapRow maxGapMonth;
        public List<AssetHit> propertyHits = new ArrayList<>();
        public List<AssetHit> vehicleHits = new ArrayList<>();
        /** 全部分类明细（按类别+期间过滤后供各列穿透） */
        public List<CategoryEntry> entries = new ArrayList<>();
        public int transactionCount;
        public int accountCount;
        public LocalDateTime earliest;
        public LocalDateTime latest;
        public boolean hasTaxData;
        public Integer coverageStartYear;
        public Integer coverageEndYear;
        public BigDecimal periodTaxIncome = BigDecimal.ZERO;
        public BigDecimal periodOtherInflow = BigDecimal.ZERO;
        public BigDecimal unexplainedInflow = BigDecimal.ZERO;
        public BigDecimal unexplainedShare;
        public int unexplainedCount;
        public final List<UnexplainedParty> unexplainedTopParties = new ArrayList<>();
        public BigDecimal positiveGapTotal = BigDecimal.ZERO;
        public BigDecimal positiveGapRatio;
        public final List<PositiveGapYear> positiveGapYears = new ArrayList<>();
        public String gapFormulaVersion = "GAP_V4";
        /** 本人内部划转结果，供结论层/面板共用，避免各自再跑一遍 */
        public InternalTransferAnalyzer.Result transfers;
        /** 按对手方 + 方向的归堆结果，按发生额（进+出）降序 */
        public List<CounterpartyFlow> counterparties = new ArrayList<>();
        /** 未配对的本人同名对手方贷记：分类时整体跳过，也不在规则①配对中的流入 */
        public BigDecimal selfCreditInflow = BigDecimal.ZERO;
        public int selfCreditCount;
        /** 工资/代发对手方（清洗后）：全案只在此处判定一次，风险层直接读取 */
        public Set<String> salaryCounterparties = new LinkedHashSet<>();
        /** 账户总支出五桶拆分：与总流入/总流出同一批记录，加总闭合到账户总支出 */
        public OutflowSplit outflowSplit = new OutflowSplit();

        public BigDecimal totalGap() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.gap());
            return sum;
        }

        public static final class UnexplainedParty {
            public String name = "";
            public BigDecimal amount = BigDecimal.ZERO;
            public int count;
            public final List<String> accounts = new ArrayList<>();
            public boolean sameNameMultiAccount;
        }

        public static final class PositiveGapYear {
            public int year;
            /** 负结余金额（正数=缺口绝对值） */
            public BigDecimal gap = BigDecimal.ZERO;
            /** 年度结余原值（负数=缺口） */
            public BigDecimal balance = BigDecimal.ZERO;
            public BigDecimal consumeNet = BigDecimal.ZERO;
            public BigDecimal wealthNet = BigDecimal.ZERO;
            public BigDecimal loanNet = BigDecimal.ZERO;
            public BigDecimal incomeNet = BigDecimal.ZERO;
            public BigDecimal otherNet = BigDecimal.ZERO;
            public BigDecimal taxIncome = BigDecimal.ZERO;
        }

        /** 全期保险流入（Σ GapRow.insuranceRedeem） */
        public BigDecimal totalInsuranceRedeem() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.insuranceRedeem);
            return sum;
        }

        /** 全期保险支出（Σ GapRow.insuranceBuy） */
        public BigDecimal totalInsuranceBuy() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.insuranceBuy);
            return sum;
        }

        public BigDecimal totalTax() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.taxIncome);
            return sum;
        }

        /** 按名称取对手方汇总，未找到返回 null */
        public CounterpartyFlow counterparty(String name) {
            String key = name == null ? "" : cleanName(name);
            for (CounterpartyFlow f : counterparties) {
                if (key.equals(f.name)) return f;
            }
            return null;
        }

        /** 转入金额降序，limit<=0 返回全部；含对手方缺失的空名桶 */
        public List<CounterpartyFlow> topByInflow(int limit) {
            List<CounterpartyFlow> list = new ArrayList<>(counterparties);
            list.removeIf(f -> f.inflowCount == 0);
            list.sort((a, b) -> {
                int c = b.inflow.compareTo(a.inflow);
                return c != 0 ? c : b.outflow.compareTo(a.outflow);
            });
            return limit > 0 && list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
        }

        /** 转出金额降序，limit<=0 返回全部；含对手方缺失的空名桶 */
        public List<CounterpartyFlow> topByOutflow(int limit) {
            List<CounterpartyFlow> list = new ArrayList<>(counterparties);
            list.removeIf(f -> f.outflowCount == 0);
            list.sort((a, b) -> {
                int c = b.outflow.compareTo(a.outflow);
                return c != 0 ? c : b.inflow.compareTo(a.inflow);
            });
            return limit > 0 && list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
        }
    }

    /**
     * 账户总支出五桶拆分。逐笔只落一个桶，互斥，加总等于总流出：
     * 对划（含已配对 + 本人同名未配对）＋ 收款方 ＋ 对手方缺失 ＋ 保险 ＋ 理财申购 ＋ 残差。
     * 流入侧只对称统计空对手方里的现金存入（{@link #blankCashIn}），供文案拆分使用。
     */
    public static class OutflowSplit {
        public BigDecimal total = BigDecimal.ZERO;
        /** 已配对的本人账户间划转 */
        public BigDecimal pair = BigDecimal.ZERO;
        /** 对手方为本人姓名、但没有可配对的转入流水；单列，不并入对划 */
        public BigDecimal selfUnpaired = BigDecimal.ZERO;
        public BigDecimal blank = BigDecimal.ZERO;
        public int blankCount;
        /** 空对手方流入中可识别为现金存入的部分，仅用于文案拆分 */
        public BigDecimal blankCashIn = BigDecimal.ZERO;
        public int blankCashInCount;
        public BigDecimal insurance = BigDecimal.ZERO;
        public int insuranceCount;
        public BigDecimal wealth = BigDecimal.ZERO;
        public int wealthCount;
        public BigDecimal receiver = BigDecimal.ZERO;
        public int receiverCount;

        /** 对划 + 同名未配对转出的合计，仅用于从总流出中剔除本人资金 */
        public BigDecimal selfTransferTotal() {
            return pair.add(selfUnpaired);
        }

        /** 账户总支出 = 总流出 − 本人对划 − 同名未配对转出 */
        public BigDecimal externalOut() {
            return total.subtract(selfTransferTotal());
        }

        /** 残差：账户总支出扣掉四个有名字的桶之后剩下的部分 */
        public BigDecimal residual() {
            return externalOut().subtract(receiver).subtract(blank)
                    .subtract(insurance).subtract(wealth);
        }
    }

    // ==================== 分类编码 ====================
    public static final int CAT_SALARY = 1;
    public static final int CAT_INVEST_REDEEM = 2;
    public static final int CAT_OTHER_IN = 3;
    public static final int CAT_CONSUMPTION = 4;
    public static final int CAT_CASH = 5;
    public static final int CAT_INVEST_BUY = 6;
    public static final int CAT_LOAN = 7;
    public static final int CAT_OTHER_OUT = 8;
    public static final int CAT_ASSET = 9;

    private static class Item {
        final TransactionRecord record;
        final boolean income;
        final BigDecimal amount;
        final LocalDateTime time;
        int cat;

        Item(TransactionRecord record, boolean income, BigDecimal amount, LocalDateTime time, int cat) {
            this.record = record;
            this.income = income;
            this.amount = amount;
            this.time = time;
            this.cat = cat;
        }
    }

    // ==================== 主入口 ====================

    /**
     * @param person        分析主体姓名
     * @param records       该主体本人的全部流水（已按本方名称过滤）
     * @param salaryCpFlows 已判定为工资的对手方归桶明细（来自家庭资产的薪资识别）：
     *                      对手方 → [进账, 出账]。与家庭资产「工资收入」同源，保证口径一致
     * @param investCpFlows 已判定为理财的对手方归桶明细（来自家庭资产的投资识别）：
     *                      对手方 → [赎回进账, 申购出账]。与家庭资产「理财」同源，不再二次关键词判定
     * @param taxIncomes    个税申报月度收入（全量，内部按姓名过滤）
     * @param properties    房产记录（全量，内部按产权人过滤）
     * @param vehicles      车辆记录（全量，内部按所有人过滤）
     */
    public static Result analyze(String person,
                                 List<TransactionRecord> records,
                                 Map<String, BigDecimal[]> salaryCpFlows,
                                 Map<String, BigDecimal[]> investCpFlows,
                                 List<TaxIncomeRecord> taxIncomes,
                                 List<PropertyRecord> properties,
                                 List<VehicleRecord> vehicles) {
        return analyze(person, records, salaryCpFlows, investCpFlows,
                taxIncomes, properties, vehicles, null);
    }

    /**
     * @param categorySummary 分类落库结果（store 的 categorySummary）：消费类转出、理财类、
     *                        家庭保险、房产和车位、机动车全部取它的年度/月度汇总与逐笔归属；
     *                        为 null 时不再退回任何旧口径，台账与五桶保持分类空态
     */
    public static Result analyze(String person,
                                 List<TransactionRecord> records,
                                 Map<String, BigDecimal[]> salaryCpFlows,
                                 Map<String, BigDecimal[]> investCpFlows,
                                 List<TaxIncomeRecord> taxIncomes,
                                 List<PropertyRecord> properties,
                                 List<VehicleRecord> vehicles,
                                 TransactionCategoryAnalyzer.Summary categorySummary) {
        return analyze(person, records, salaryCpFlows, investCpFlows,
                taxIncomes, properties, vehicles, categorySummary, null);
    }

    /**
     * @param precomputedTransfers 分类阶段已算好的本人内部划转结果；非空时直接复用，避免每人再算一遍。
     *                             为 null 时保持旧行为，内部补算一次。
     */
    public static Result analyze(String person,
                                 List<TransactionRecord> records,
                                 Map<String, BigDecimal[]> salaryCpFlows,
                                 Map<String, BigDecimal[]> investCpFlows,
                                 List<TaxIncomeRecord> taxIncomes,
                                 List<PropertyRecord> properties,
                                 List<VehicleRecord> vehicles,
                                 TransactionCategoryAnalyzer.Summary categorySummary,
                                 InternalTransferAnalyzer.Result precomputedTransfers) {
        Result result = new Result();
        result.person = person;
        if (records == null) records = Collections.emptyList();
        if (salaryCpFlows == null) salaryCpFlows = Collections.emptyMap();
        if (investCpFlows == null) investCpFlows = Collections.emptyMap();

        List<Item> items = new ArrayList<>(records.size());
        Set<String> accounts = new LinkedHashSet<>();
        String personClean = cleanName(person);
        // 覆盖范围按本人全部有效流水计数（含被分类跳过的本人对划），不是参与归类的 items 数
        int flowCount = 0;
        // 对手方等于本人姓名的贷记：分类时仍整体跳过，但单独留档用于来源结论拆块（不改变既有分类结果）
        List<TransactionRecord> selfCredits = new ArrayList<>();

        // 先准备内部划转与分类落库集合，主循环里顺带完成支出五桶拆分，避免再扫一遍 records
        InternalTransferAnalyzer.Result transfers = precomputedTransfers != null
                ? precomputedTransfers
                : InternalTransferAnalyzer.analyze(person, records, salaryCpFlows.keySet());
        result.transfers = transfers;
        Set<TransactionRecord> catInsOut = new HashSet<>();
        Set<TransactionRecord> catInsIn = new HashSet<>();
        Set<TransactionRecord> catWealthOut = new HashSet<>();
        Set<TransactionRecord> catWealthIn = new HashSet<>();
        Set<TransactionRecord> catHousingPays = new HashSet<>();
        Set<TransactionRecord> catVehiclePays = new HashSet<>();
        if (categorySummary != null && categorySummary.periodRecords != null) {
            for (TransactionCategoryAnalyzer.PeriodRecord pr : categorySummary.periodRecords) {
                if (pr == null || pr.record == null || pr.sub == null) continue;
                switch (pr.sub) {
                    case TransactionCategoryAnalyzer.SUB_INSURANCE:
                        (pr.income ? catInsIn : catInsOut).add(pr.record);
                        break;
                    case TransactionCategoryAnalyzer.SUB_FINANCE:
                        (pr.income ? catWealthIn : catWealthOut).add(pr.record);
                        break;
                    case TransactionCategoryAnalyzer.SUB_HOUSING:
                        if (!pr.income) catHousingPays.add(pr.record);
                        break;
                    case TransactionCategoryAnalyzer.SUB_VEHICLE:
                        if (!pr.income) catVehiclePays.add(pr.record);
                        break;
                    default:
                        break;
                }
            }
        }
        OutflowSplit split = new OutflowSplit();

        for (TransactionRecord r : records) {
            if (r == null) continue;
            boolean explicitIn = TransactionClassifier.isInflow(r);
            boolean explicitOut = TransactionClassifier.isOutflow(r);
            BigDecimal amount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
            // 支出五桶与原 splitOutflows 同一套判定，并入主循环后就地累加，不再单独扫一遍
            if (amount.signum() > 0) {
                if (explicitIn) {
                    accumulateCashDepositInflow(split, r, personClean, transfers, catInsIn, catWealthIn);
                } else if (explicitOut) {
                    accumulateOutflowSplit(split, r, amount, rawCounterparty(r), personClean,
                            transfers, catInsOut, catWealthOut);
                }
            }
            if (r.time == null) continue;
            if (explicitIn || explicitOut) flowCount++;
            if (amount.compareTo(BigDecimal.ZERO) == 0) continue;

            String counterparty = r.counterpartyClean != null ? r.counterpartyClean
                    : cleanName(r.counterparty);
            boolean income = isIncome(r);
            // 本人账户互转：两侧都不计入；贷记侧单独留档
            if (!counterparty.isEmpty() && counterparty.equals(personClean)) {
                if (income) selfCredits.add(r);
                continue;
            }

            String text = joinText(r.counterparty, r.summary, r.remark, r.tradeType);
            int cat = income ? classifyIncome(r, counterparty, salaryCpFlows, investCpFlows)
                             : classifyExpense(r, counterparty, text, salaryCpFlows, investCpFlows);

            items.add(new Item(r, income, amount, r.time, cat));
            if (r.accountClean != null && !r.accountClean.isEmpty()) accounts.add(r.accountClean);
        }

        // 资产购置对撞（付款候选只取分类的「房产和车位」「机动车」子类；命中后改判为 CAT_ASSET，避免与消费重复计数）
        result.propertyHits = matchProperties(items, properties, personClean, catHousingPays);
        result.vehicleHits = matchVehicles(items, vehicles, personClean, catVehiclePays);

        // 个税申报收入按年/月归集
        Map<Integer, BigDecimal> taxByYear = new HashMap<>();
        Map<String, BigDecimal> taxByMonth = new HashMap<>();
        if (taxIncomes != null) {
            for (TaxIncomeRecord t : taxIncomes) {
                if (t == null || !cleanName(t.getSubjectName()).equals(personClean)) continue;
                result.hasTaxData = true;
                if (t.getAmount().compareTo(BigDecimal.ZERO) <= 0) continue;
                taxByYear.merge(t.getYear(), t.getAmount(), BigDecimal::add);
                if (t.getMonth() > 0) {
                    // 月份零填充，保证 TreeMap 字典序与时间序一致（"2024-10" 不能排到 "2024-9" 前）
                    taxByMonth.merge(String.format("%d-%02d", t.getYear(), t.getMonth()), t.getAmount(), BigDecimal::add);
                }
            }
        }

        // 归集台账
        Map<Integer, GapRow> yearMap = new TreeMap<>();
        Map<String, GapRow> monthMap = new TreeMap<>();
        for (Item it : items) {
            int year = it.time.getYear();
            GapRow y = yearMap.computeIfAbsent(year, k -> rowOf(k, 0));
            GapRow m = monthMap.computeIfAbsent(String.format("%d-%02d", year, it.time.getMonthValue()),
                    k -> rowOf(year, it.time.getMonthValue()));
            result.entries.add(categoryEntryOf(it));
        }
        for (Map.Entry<Integer, BigDecimal> e : taxByYear.entrySet()) {
            yearMap.computeIfAbsent(e.getKey(), k -> rowOf(k, 0)).taxIncome = e.getValue();
        }
        for (Map.Entry<String, BigDecimal> e : taxByMonth.entrySet()) {
            String[] parts = e.getKey().split("-");
            int y = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]);
            monthMap.computeIfAbsent(e.getKey(), k -> rowOf(y, m)).taxIncome = e.getValue();
        }

        // 内部划转/理财申赎的扣减下沉到分析层：只从「其他流入」桶剔除，
        // 已被工资/理财列归集的对手方不重复扣，保险单列不扣（与面板原有口径一致）
        result.salaryCounterparties.addAll(salaryCpFlows.keySet());
        // 支出侧改读分类落库：消费类转出、理财类转入/转出、家庭保险转入/转出，统一一个来源
        applyCategoryExpense(yearMap, monthMap, categorySummary);

        // 本人同名贷记：已被规则①配对的部分不再单列（已由「本人对划」块承接），未配对的单独成块
        for (TransactionRecord r : selfCredits) {
            BigDecimal amount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
            if (transfers.internalInflowSet().contains(r)) continue;
            result.selfCreditInflow = result.selfCreditInflow.add(amount);
            result.selfCreditCount++;
        }

        result.years = new ArrayList<>(yearMap.values());
        result.months = new ArrayList<>(monthMap.values());
        for (GapRow row : result.months) {
            if (row.gap().compareTo(BigDecimal.ZERO) <= 0) continue;
            if (result.maxGapMonth == null || row.gap().compareTo(result.maxGapMonth.gap()) > 0) {
                result.maxGapMonth = row;
            }
        }

        result.transactionCount = flowCount;
        result.accountCount = accounts.size();
        for (Item it : items) {
            if (result.earliest == null || it.time.isBefore(result.earliest)) result.earliest = it.time;
            if (result.latest == null || it.time.isAfter(result.latest)) result.latest = it.time;
        }
        result.counterparties = aggregateCounterparties(categorySummary, salaryCpFlows, investCpFlows);
        result.outflowSplit = split;
        summarizeConcernCoverage(result, categorySummary, taxByYear);
        return result;
    }

    private static void summarizeConcernCoverage(Result result,
                                                 TransactionCategoryAnalyzer.Summary categorySummary,
                                                 Map<Integer, BigDecimal> taxByYear) {
        result.periodTaxIncome = taxByYear.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        int start = taxByYear.keySet().stream().mapToInt(Integer::intValue).min().orElse(0);
        int end = taxByYear.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (start == 0) return;
        result.coverageStartYear = start;
        result.coverageEndYear = end;

        if (categorySummary != null) {
            for (TransactionCategoryAnalyzer.PeriodStat stat : categorySummary.yearStats) {
                if (stat.year >= start && stat.year <= end) {
                    result.periodOtherInflow = result.periodOtherInflow.add(stat.otherInflow());
                }
            }
        }

        Map<String, Result.UnexplainedParty> parties = new LinkedHashMap<>();
        Map<String, Set<String>> accounts = new HashMap<>();
        if (categorySummary != null) {
            for (CategoryEntry entry : result.entries) {
                if (entry.category != CAT_OTHER_IN || entry.time.getYear() < start || entry.time.getYear() > end) continue;
                String name = cleanName(entry.counterparty);
                if (name.isEmpty()) name = "对手方缺失";
                Result.UnexplainedParty party = parties.computeIfAbsent(name, key -> new Result.UnexplainedParty());
                party.name = name;
                party.amount = party.amount.add(entry.amount);
                party.count++;
                result.unexplainedCount++;
                String account = entry.account == null ? "" : entry.account.trim();
                if (!account.isEmpty()) accounts.computeIfAbsent(name, key -> new LinkedHashSet<>()).add(account);
            }
        }
        List<Result.UnexplainedParty> sorted = new ArrayList<>(parties.values());
        sorted.sort((a, b) -> b.amount.compareTo(a.amount));
        for (int i = 0; i < Math.min(5, sorted.size()); i++) {
            Result.UnexplainedParty party = sorted.get(i);
            party.accounts.addAll(accounts.getOrDefault(party.name, Collections.emptySet()));
            party.sameNameMultiAccount = party.accounts.size() > 1;
            result.unexplainedTopParties.add(party);
        }

        result.unexplainedInflow = result.periodOtherInflow.subtract(result.periodTaxIncome).max(BigDecimal.ZERO);
        if (result.periodOtherInflow.signum() > 0) {
            result.unexplainedShare = result.unexplainedInflow.divide(
                    result.periodOtherInflow, 8, RoundingMode.HALF_UP);
        }
        // A1 与收支缺口页签共用 YearlyBalanceSeries：同一份分类结果、同一个聚合入口
        Map<Integer, BigDecimal> taxMap = YearlyBalanceSeries.taxByYear(result.years);
        List<YearlyBalanceSeries.Row> balanceRows = YearlyBalanceSeries.from(categorySummary, taxMap);
        for (YearlyBalanceSeries.Row row : balanceRows) {
            int year = Integer.parseInt(row.label);
            if (year < start || year > end || row.balance.signum() >= 0) continue;
            Result.PositiveGapYear positive = new Result.PositiveGapYear();
            positive.year = year;
            positive.gap = row.gap();
            positive.balance = row.balance;
            positive.consumeNet = row.consumeNet;
            positive.wealthNet = row.wealthNet;
            positive.loanNet = row.loanNet;
            positive.incomeNet = row.incomeNet;
            positive.otherNet = row.transferNet.add(row.pendingNet);
            positive.taxIncome = row.taxIncome;
            result.positiveGapYears.add(positive);
            result.positiveGapTotal = result.positiveGapTotal.add(row.gap());
        }
        if (result.periodTaxIncome.signum() > 0) {
            result.positiveGapRatio = result.positiveGapTotal.divide(
                    result.periodTaxIncome, 8, RoundingMode.HALF_UP);
        }
    }

    /**
     * 账户总支出五桶拆分：与总流出同一批记录（{@link TransactionClassifier#isOutflow}），
     * 逐笔先判对划，再判同名、保险、理财，空对手方统一走 {@link RelationshipAnalyzer#resolveRelatedParty}
     * 补全（信用卡还款/商户名），补不出名字的才进 blank 桶，保证互斥且加总闭合。
     */
    /** 单笔出账计入五桶：逐笔先判对划，再判同名、保险、理财，空对手方补全后归 blank/receiver。 */
    private static void accumulateOutflowSplit(OutflowSplit s, TransactionRecord r, BigDecimal amount,
                                               String cp, String personClean,
                                               InternalTransferAnalyzer.Result transfers,
                                               Set<TransactionRecord> insOut,
                                               Set<TransactionRecord> wealthOut) {
        s.total = s.total.add(amount);
        if (transfers != null && transfers.internalOutflowSet().contains(r)) {
            s.pair = s.pair.add(amount);
        } else if (!cp.isEmpty() && cp.equals(personClean)) {
            s.selfUnpaired = s.selfUnpaired.add(amount);
        } else if (insOut.contains(r)) {
            // 保险、理财先于空名判定：空对手方不应把保费/申购算成「付给外人」
            s.insurance = s.insurance.add(amount);
            s.insuranceCount++;
        } else if (wealthOut.contains(r)) {
            s.wealth = s.wealth.add(amount);
            s.wealthCount++;
        } else {
            // 只有原本就空的对手方才补全，已有名字的逐笔保持原样，避免解析口径改动误伤收款方
            String name = cp.isEmpty() ? resolveCounterparty(r, personClean) : cp;
            if (name == null || name.trim().isEmpty()
                    || TransactionCategoryAnalyzer.isMissingName(name)) {
                s.blank = s.blank.add(amount);
                s.blankCount++;
            } else if (personClean.equals(cleanName(name))) {
                s.selfUnpaired = s.selfUnpaired.add(amount);
            } else {
                s.receiver = s.receiver.add(amount);
                s.receiverCount++;
            }
        }
    }

    /**
     * 流入侧只保留「空对手方里的现金存入」这一项：本人对划（已配对/同名）先剔除；
     * 空对手方走 resolveRelatedParty 补全，补得出名字的不算；补不出的若可识别为现金存入，
     * 累加到 {@link OutflowSplit#blankCashIn}，供概览「对手方缺失」文案说明构成。
     */
    private static void accumulateCashDepositInflow(OutflowSplit s, TransactionRecord r, String personClean,
                                                    InternalTransferAnalyzer.Result transfers,
                                                    Set<TransactionRecord> insIn, Set<TransactionRecord> wealthIn) {
        if (r.time == null) return;
        BigDecimal amount = r.amountAbs != null ? r.amountAbs
                : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
        if (amount.signum() <= 0) return;
        String cp = rawCounterparty(r);
        // 本人划转先剔除：已配对对划、同名本人未配对往来
        if (transfers != null && transfers.internalInflowSet().contains(r)) return;
        if (!cp.isEmpty() && cp.equals(personClean)) return;
        // 空对手方的保险/理财归对应类别，不计入「对手方缺失」
        if (insIn.contains(r)) return;
        if (wealthIn.contains(r)) return;
        String resolved = cp.isEmpty() ? resolveCounterparty(r, personClean) : cp;
        if (resolved != null && !resolved.trim().isEmpty()
                && !TransactionCategoryAnalyzer.isMissingName(resolved)) return;

        // 现金存现统一走异常检测口径，不再自建词表
        if (TransactionCategoryAnalyzer.isCashRecord(r) && TransactionClassifier.isInflow(r)) {
            s.blankCashIn = s.blankCashIn.add(amount);
            s.blankCashInCount++;
        }
    }

    /** 原始对手方清洗值；不参与任何补全 */
    private static String rawCounterparty(TransactionRecord r) {
        return r.counterpartyClean != null
                ? cleanName(r.counterpartyClean) : cleanName(r.counterparty);
    }

    /**
     * 统一对手方解析入口：与交易分类、关系汇总共用
     * {@link RelationshipAnalyzer#resolveRelatedParty}，不另写一套。
     * 返回 null 表示仍无可用对手方；本人划转由调用方先按对划/同名剔除。
     */
    private static String resolveCounterparty(TransactionRecord r, String personClean) {
        return RelationshipAnalyzer.resolveRelatedParty(r.name, r.counterparty, r.debitCredit,
                r.summary, r.remark, r.merchant, personClean);
    }

    /**
     * 按对手方 + 方向归堆：直接取分类落库的对手方汇总，不再自己遍历流水。
     * 工资/理财标记仍用家庭资产同源判定回填，供结论层区分「工资来源」「理财回流」。
     */
    private static List<CounterpartyFlow> aggregateCounterparties(
            TransactionCategoryAnalyzer.Summary categorySummary,
            Map<String, BigDecimal[]> salaryCpFlows,
            Map<String, BigDecimal[]> investCpFlows) {
        List<CounterpartyFlow> list = new ArrayList<>();
        if (categorySummary != null) {
            for (TransactionCategoryAnalyzer.PartyStat party : categorySummary.partyStats.values()) {
                CounterpartyFlow flow = new CounterpartyFlow();
                flow.name = party.name;
                flow.inflow = party.income;
                flow.inflowCount = party.incomeCount;
                flow.outflow = party.expense;
                flow.outflowCount = party.expenseCount;
                flow.salarySource = salaryCpFlows.containsKey(flow.name);
                // 与集中度、去向归类共用同一判定，不再只看 investCpFlows 的精确键
                flow.investment = FamilyFlowClassifier.isWealthCounterparty(
                        flow.name, investCpFlows.keySet());
                list.add(flow);
            }
        }
        list.sort((a, b) -> {
            int c = b.gross().compareTo(a.gross());
            return c != 0 ? c : a.name.compareTo(b.name);
        });
        return list;
    }

    private static GapRow rowOf(int year, int month) {
        GapRow row = new GapRow();
        row.year = year;
        row.month = month;
        return row;
    }

    /**
     * 把分类落库的年度/月度结果灌进台账行：消费类转出、理财类转入/转出、家庭保险转入/转出、工资流入。
     * 分类汇总缺失时不再退回任何旧口径：台账保持分类空态并打出告警，由上游保证分类先于缺口落库。
     */
    private static void applyCategoryExpense(Map<Integer, GapRow> yearMap,
                                             Map<String, GapRow> monthMap,
                                             TransactionCategoryAnalyzer.Summary summary) {
        boolean hasPeriods = summary != null
                && (!summary.yearStats.isEmpty() || !summary.monthStats.isEmpty());
        if (!hasPeriods) {
            log.warn("[IncomeGapAnalyzer] 分类结果缺失，收支缺口按分类空态输出（不再退回旧五段口径）");
            return;
        }
        for (TransactionCategoryAnalyzer.PeriodStat stat : summary.yearStats) {
            applyCategoryPeriod(yearMap.computeIfAbsent(stat.year, k -> rowOf(k, 0)), stat);
        }
        for (TransactionCategoryAnalyzer.PeriodStat stat : summary.monthStats) {
            String key = String.format("%d-%02d", stat.year, stat.month);
            applyCategoryPeriod(monthMap.computeIfAbsent(key,
                    k -> rowOf(stat.year, stat.month)), stat);
        }
    }

    private static void applyCategoryPeriod(GapRow row, TransactionCategoryAnalyzer.PeriodStat stat) {
        GapBucketMapping.Totals totals = GapBucketMapping.aggregate(stat, row.taxIncome);
        row.incomeNet = totals.incomeNet;
        row.consumeNet = totals.consumeNet;
        row.wealthNet = totals.wealthNet;
        row.loanNet = totals.loanNet;
        row.otherNet = totals.otherNet;
        row.consumeBySub.clear();
        row.consumeBySub.putAll(stat.consumeBySub);
        row.financeOut = stat.financeExpense;
        row.financeIn = stat.financeIncome;
        // 保险与理财同源：直接取分类落库的「家庭保险」期间转入/转出
        row.insuranceBuy = stat.insuranceExpense;
        row.insuranceRedeem = stat.insuranceIncome;
    }

    private static CategoryEntry categoryEntryOf(Item it) {
        CategoryEntry e = new CategoryEntry();
        e.category = it.cat;
        e.income = it.income;
        e.time = it.time;
        // 与分类、集中度同一口径：清洗后的对手方才是对手方名称
        e.counterparty = it.record.counterpartyClean != null
                ? it.record.counterpartyClean : it.record.counterparty;
        e.amount = it.amount;
        e.bank = it.record.bank;
        e.account = it.record.accountClean != null ? it.record.accountClean : it.record.account;
        e.summary = joinText(it.record.summary, it.record.tradeType, it.record.remark).trim();
        e.originalRow = it.record.originalRow;
        e.sourceRowIndex = it.record.getSourceRowIndex();
        return e;
    }

    // ==================== 分类 ====================

    /** 收支方向判定：内部划转分析等同类复用同一口径，避免各分析器各写一套 */
    static boolean isIncome(TransactionRecord r) {
        // 方向判定唯一出口：TransactionClassifier；借贷标志缺失时才按摘要兜底
        if (TransactionClassifier.isInflow(r)) return true;
        if (TransactionClassifier.isOutflow(r)) return false;
        String text = joinText(r.summary, r.tradeType, r.remark);
        return text.contains("存现") || text.contains("转入") || text.contains("入账") || text.contains("存入");
    }

    /** 工资/理财对手方均来自家庭资产的同源判定（先判工资，防止工资对手方的理财字样误吞） */
    private static int classifyIncome(TransactionRecord r, String counterparty,
                                      Map<String, BigDecimal[]> salaryCpFlows,
                                      Map<String, BigDecimal[]> investCpFlows) {
        if (salaryCpFlows.containsKey(counterparty)) return CAT_SALARY;
        if (FamilyFlowClassifier.isWealthCounterparty(counterparty, investCpFlows.keySet())) {
            return CAT_INVEST_REDEEM;
        }
        return CAT_OTHER_IN;
    }

    private static int classifyExpense(TransactionRecord r, String counterparty, String text,
                                       Map<String, BigDecimal[]> salaryCpFlows,
                                       Map<String, BigDecimal[]> investCpFlows) {
        // 现金支取与分类「现金存取」同源：复用异常交易检测的现金判定，不另建词表
        if (TransactionCategoryAnalyzer.isCashRecord(r)) return CAT_CASH;

        // 工资对手方的出账按工资冲减处理（如发错退回），与家庭资产「工资收入」的净额口径一致
        if (salaryCpFlows.containsKey(counterparty)) return CAT_SALARY;
        // 理财对手方的出账按申购处理，与家庭资产「理财」同源
        if (FamilyFlowClassifier.isWealthCounterparty(counterparty, investCpFlows.keySet())) {
            return CAT_INVEST_BUY;
        }
        if (containsAny(counterparty, LOAN_KEYS) || containsAny(text, LOAN_KEYS)) return CAT_LOAN;
        if (containsAny(counterparty, CONSUMPTION_KEYS) || containsAny(text, CONSUMPTION_KEYS)) {
            return CAT_CONSUMPTION;
        }
        return CAT_OTHER_OUT;
    }

    // ==================== 资产对撞 ====================

    private static List<AssetHit> matchProperties(List<Item> items, List<PropertyRecord> properties,
                                                  String personClean, Set<TransactionRecord> candidates) {
        List<AssetHit> hits = new ArrayList<>();
        if (properties == null) return hits;
        for (PropertyRecord p : properties) {
            if (p == null || !cleanName(p.getOwnerName()).equals(personClean)) continue;
            AssetHit hit = new AssetHit();
            hit.assetType = "房产";
            hit.assetName = (p.getLocation() != null ? p.getLocation() : "")
                    + (p.getArea() != null ? "（" + p.getArea().stripTrailingZeros().toPlainString() + "㎡）" : "");
            hit.registerDate = p.getRegisterDate();
            // FamilyAssetParser 解析出的成交价已是元，直接使用，不能再乘 10000 二次换算
            hit.price = p.getTransactionAmount() != null ? p.getTransactionAmount() : BigDecimal.ZERO;
            LocalDate date = parseDate(p.getRegisterDate());
            hit.dateMissing = date == null;
            if (date != null) {
                matchPayments(items, hit, date.minusDays(PROPERTY_DAYS_BEFORE),
                        date.plusDays(PROPERTY_DAYS_AFTER), candidates, hit.price);
            }
            hits.add(hit);
        }
        return hits;
    }

    private static List<AssetHit> matchVehicles(List<Item> items, List<VehicleRecord> vehicles,
                                                String personClean, Set<TransactionRecord> candidates) {
        List<AssetHit> hits = new ArrayList<>();
        if (vehicles == null) return hits;
        for (VehicleRecord v : vehicles) {
            if (v == null || !cleanName(v.getOwnerName()).equals(personClean)) continue;
            AssetHit hit = new AssetHit();
            hit.assetType = "车辆";
            hit.assetName = (v.getBrand() != null ? v.getBrand() : "") + " "
                    + (v.getPlateNumber() != null ? v.getPlateNumber() : "");
            hit.registerDate = v.getRegisterDate();
            LocalDate date = parseDate(v.getRegisterDate());
            hit.dateMissing = date == null;
            if (date != null) {
                matchPayments(items, hit, date.minusDays(VEHICLE_DAYS_AROUND),
                        date.plusDays(VEHICLE_DAYS_AROUND), candidates, null, MIN_VEHICLE_PAYMENT);
            }
            hits.add(hit);
        }
        return hits;
    }

    private static void matchPayments(List<Item> items, AssetHit hit, LocalDate from, LocalDate to,
                                      Set<TransactionRecord> candidates, BigDecimal price) {
        matchPayments(items, hit, from, to, candidates, price, MIN_ASSET_PAYMENT);
    }

    /**
     * 对撞付款判定：付款候选由分类的「房产和车位」「机动车」子类派生（不再按关键词另判一套），
     * 再叠加登记日窗口与最低付款门槛，避免把名字带「建设」的银行付款当成购房款。
     * 刻意不做金额比例兜底——纯个人/个体户转账、取现哪怕金额落在成交价区间，也不能据此认定为
     * 购置付款（取现进一步整体排除：现金买房无法对撞到对手方）。
     */
    private static void matchPayments(List<Item> items, AssetHit hit, LocalDate from, LocalDate to,
                                      Set<TransactionRecord> candidates, BigDecimal price, BigDecimal minPayment) {
        if (candidates == null || candidates.isEmpty()) return;
        BigDecimal minAmount = price != null && price.compareTo(BigDecimal.ZERO) > 0
                ? price.multiply(new BigDecimal("0.05")).max(minPayment) : minPayment;
        for (Item it : items) {
            if (it.income || it.cat == CAT_ASSET || it.cat == CAT_CASH) continue;
            if (!candidates.contains(it.record)) continue;
            LocalDate day = it.time.toLocalDate();
            if (day.isBefore(from) || day.isAfter(to)) continue;
            if (it.amount.compareTo(minAmount) < 0) continue;

            it.cat = CAT_ASSET;
            AssetPayment pay = new AssetPayment();
            pay.time = it.time;
            pay.counterparty = it.record.counterparty;
            pay.summary = it.record.summary;
            pay.bank = it.record.bank;
            pay.account = it.record.account;
            pay.amount = it.amount;
            pay.originalRow = it.record.originalRow;
            pay.sourceRowIndex = it.record.sourceRowIndex;
            hit.payments.add(pay);
        }
        hit.payments.sort(Comparator.comparing(p -> p.time));
    }

    // ==================== 工具 ====================

    private static boolean containsAny(String text, String[] keys) {
        if (text == null || text.isEmpty()) return false;
        for (String key : keys) {
            if (text.contains(key)) return true;
        }
        return false;
    }

    private static String joinText(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isEmpty()) sb.append(' ').append(part);
        }
        return sb.toString();
    }

    /** 姓名/对手方清洗唯一出口：全案归一化口径，不再各自写正则 */
    private static String cleanName(String raw) {
        return com.bankflow.util.DataFilterUtil.normalizePersonName(raw);
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String text = raw.trim().replace('/', '-').replace('.', '-').replace("年", "-")
                .replace("月", "-").replace("日", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([\\d]{4})-([\\d]{1,2})-([\\d]{1,2})").matcher(text);
        try {
            if (m.find()) {
                return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)));
            }
            m = java.util.regex.Pattern.compile("([\\d]{4})-([\\d]{1,2})").matcher(text);
            if (m.find()) {
                return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), 1);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    /** 金额显示：元 → 万元 */
    public static String wan(BigDecimal amount) {
        if (amount == null) return "0.00";
        return amount.divide(new BigDecimal("10000"), 2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 天数差（供界面提示对撞窗口） */
    public static long daysBetween(LocalDate a, LocalDate b) {
        return ChronoUnit.DAYS.between(a, b);
    }
}
