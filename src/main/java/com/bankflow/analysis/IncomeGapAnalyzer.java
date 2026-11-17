package com.bankflow.analysis;

import com.bankflow.model.PropertyRecord;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.model.VehicleRecord;
import com.bankflow.util.FamilyFlowClassifier;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 「合法收入 vs 资产消费缺口」审计。
 *
 * 口径（务必与界面说明保持一致）：
 *   未解释差额 = 消费性支出 + 现金支取 + 理财净投入 + 资产购置付款 − max(工资流水, 个税申报收入)
 *
 * 刻意不计入缺口的两类，单独展示以免口径被质疑：
 *   - 其他流入（他人转账、借款、还款等）：不计为合法收入，但列出来供人工核实
 *   - 其他转出（转给个人、贷款还款本金等）：不计为消费性支出
 *
 * 资产（房产/车辆）本身不计入支出，只用于和付款流水对撞；找不到付款痕迹的资产单独标记。
 */
public class IncomeGapAnalyzer {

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

    /** 现金支取 */
    private static final String[] CASH_KEYS = {"取现", "取款", "提现", "ATM"};

    /**
     * 现金存入（与 {@link #CASH_KEYS} 对称）。
     * 只认明确的现金语义，不含裸「存款/存入」：后者会把「转帐存入」「利息存入」「存款利息」算成存现。
     */
    private static final String[] CASH_IN_KEYS = {
            "存现", "现金存入", "现金存款", "ATM存款", "无卡存款", "自助存款",
            "柜台存现", "柜面存款", "存入现金"
    };

    /** 房产购置付款对手方特征 */
    private static final String[] PROPERTY_PAYEE_KEYS = {
            "开发", "置业", "地产", "不动产", "房产", "房管", "土地", "建设", "置业发展",
            "中介", "经纪", "物业", "房屋"
    };

    /** 车辆购置付款对手方特征 */
    private static final String[] VEHICLE_PAYEE_KEYS = {
            "汽车", "车行", "机动车", "4S", "销售服务", "车辆", "汽贸"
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
        public BigDecimal salaryFlow = BigDecimal.ZERO;      // 工资/薪金类流水净额（进账−出账）
        /** 工资/代发流入毛额：只累加进账，不抵出账；salaryFlow 的净额语义不变 */
        public BigDecimal salaryGrossInflow = BigDecimal.ZERO;
        public BigDecimal taxIncome = BigDecimal.ZERO;       // 个税申报收入
        public BigDecimal consumption = BigDecimal.ZERO;     // 消费性支出
        public BigDecimal cashWithdraw = BigDecimal.ZERO;    // 现金支取
        public BigDecimal investBuy = BigDecimal.ZERO;       // 理财申购（不含保险）
        public BigDecimal investRedeem = BigDecimal.ZERO;    // 理财赎回（不含保险）
        /** 保险支出：单列，不并入理财申购；缺口口径仍按资产形态转换计入 */
        public BigDecimal insuranceBuy = BigDecimal.ZERO;
        /** 保险流入（理赔/退保）：单列，不并入理财赎回 */
        public BigDecimal insuranceRedeem = BigDecimal.ZERO;
        public BigDecimal assetPurchase = BigDecimal.ZERO;   // 房产/车辆购置付款（已对撞确认）
        public BigDecimal otherInflow = BigDecimal.ZERO;     // 其他流入（不计入合法收入）
        public BigDecimal otherOutflow = BigDecimal.ZERO;    // 其他转出（不计入消费）
        /** 其他流入中属于本人账户对划/理财申赎、应从「来源」中剔除的金额（保险不扣） */
        public BigDecimal internalInflow = BigDecimal.ZERO;
        /** 与 internalInflow 同口径的剔除笔数 */
        public int internalCount;

        /** 剔除本人对划/理财申赎后的其他流入，结论层直接取此值，不再自行扣减 */
        public BigDecimal otherInflowNet() {
            return otherInflow.subtract(internalInflow);
        }

        public BigDecimal investNet() {
            return investBuy.subtract(investRedeem);
        }

        public BigDecimal insuranceNet() {
            return insuranceBuy.subtract(insuranceRedeem);
        }

        public BigDecimal legalIncome() {
            // 双口径取大：工资流水与个税申报通常指向同一笔收入，相加会重复计算、虚增合法收入
            return salaryFlow.max(taxIncome);
        }

        public BigDecimal gap() {
            // 保险与理财同为资产形态转换，计入支出侧；单列只为口径可核，不改变缺口算法
            return consumption.add(cashWithdraw).add(investNet()).add(insuranceNet())
                    .add(assetPurchase).subtract(legalIncome());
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

    /** 一笔分类后的交易明细（通用，供台账各列双击穿透核实；原"不明流入"专用条目泛化而来） */
    public static class CategoryEntry {
        public int category;           // CAT_*
        public boolean income;         // 进账方向（工资冲减/理财申购等为出账方向）
        public LocalDateTime time;
        public String counterparty;
        public BigDecimal amount = BigDecimal.ZERO;
        public String bank;
        public String summary;
        /** 原始行（用于在汇总流水中定位） */
        public List<String> originalRow;
    }

    /** 按对手方 + 方向的归堆结果，供结论层直接取用，不再自行累加 entries */
    public static class CounterpartyFlow {
        /** 对手方名称（已清洗空白）；空串表示流水未记录交易对方 */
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
        /** 本人内部划转结果，供结论层/面板共用，避免各自再跑一遍 */
        public InternalTransferAnalyzer.Result transfers;
        /** 按对手方 + 方向的归堆结果，按发生额（进+出）降序 */
        public List<CounterpartyFlow> counterparties = new ArrayList<>();
        /** 未配对的本人同名对手方贷记：分类时整体跳过，也不在规则①配对中的流入 */
        public BigDecimal selfCreditInflow = BigDecimal.ZERO;
        public int selfCreditCount;
        /** 已被规则①配对的本人同名贷记金额，仅供来源各块去重，不单独展示 */
        public BigDecimal pairedSelfCreditInflow = BigDecimal.ZERO;
        /** 工资/代发对手方（清洗后）：全案只在此处判定一次，风险层直接读取 */
        public Set<String> salaryCounterparties = new LinkedHashSet<>();
        /** 账户总支出五桶拆分：与总流入/总流出同一批记录，加总闭合到账户总支出 */
        public OutflowSplit outflowSplit = new OutflowSplit();

        public BigDecimal totalGap() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.gap());
            return sum;
        }

        public BigDecimal totalSalary() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.salaryFlow);
            return sum;
        }

        /** 全期工资/代发流入毛额（只累加进账，不抵出账） */
        public BigDecimal totalSalaryGrossInflow() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.salaryGrossInflow);
            return sum;
        }

        /** 全期理财赎回总额（Σ GapRow.investRedeem，纯理财，不含保险） */
        public BigDecimal totalInvestRedeem() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.investRedeem);
            return sum;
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

        public BigDecimal totalConsumption() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) {
                sum = sum.add(r.consumption).add(r.cashWithdraw).add(r.investNet())
                        .add(r.insuranceNet()).add(r.assetPurchase);
            }
            return sum;
        }

        public BigDecimal totalOtherInflow() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.otherInflow);
            return sum;
        }

        /** 全期从「其他流入」中剔除的本人对划/理财申赎金额（保险不扣） */
        public BigDecimal totalInternalInflow() {
            BigDecimal sum = BigDecimal.ZERO;
            for (GapRow r : years) sum = sum.add(r.internalInflow);
            return sum;
        }

        /** 剔除本人对划/理财申赎后的其他流入：来源结论应使用该口径 */
        public BigDecimal totalOtherInflowNet() {
            return totalOtherInflow().subtract(totalInternalInflow());
        }

        /** 按名称取对手方汇总，未找到返回 null */
        public CounterpartyFlow counterparty(String name) {
            String key = name == null ? "" : cleanName(name);
            for (CounterpartyFlow f : counterparties) {
                if (key.equals(f.name)) return f;
            }
            return null;
        }

        /** 转入金额降序，limit<=0 返回全部；含未记录交易对方的空名桶 */
        public List<CounterpartyFlow> topByInflow(int limit) {
            List<CounterpartyFlow> list = new ArrayList<>(counterparties);
            list.removeIf(f -> f.inflowCount == 0);
            list.sort((a, b) -> {
                int c = b.inflow.compareTo(a.inflow);
                return c != 0 ? c : b.outflow.compareTo(a.outflow);
            });
            return limit > 0 && list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
        }

        /** 转出金额降序，limit<=0 返回全部；含未记录交易对方的空名桶 */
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
     * 对划（含已配对 + 本人同名未配对）＋ 收款方 ＋ 无交易对方 ＋ 保险 ＋ 理财申购 ＋ 残差。
     */
    public static class OutflowSplit {
        public BigDecimal total = BigDecimal.ZERO;
        /** 已配对的本人账户间划转 */
        public BigDecimal pair = BigDecimal.ZERO;
        /** 对手方为本人姓名、但没有可配对的转入流水；单列，不并入对划 */
        public BigDecimal selfUnpaired = BigDecimal.ZERO;
        public BigDecimal blank = BigDecimal.ZERO;
        public int blankCount;
        /** 空对手方中可识别为现金支取的部分，仅用于文案拆分，不重复计入盈亏 */
        public BigDecimal blankCash = BigDecimal.ZERO;
        public int blankCashCount;
        /** 空对手方流入中可识别为现金存入的部分，与 {@link #blankCash} 对称，仅用于文案拆分 */
        public BigDecimal blankCashIn = BigDecimal.ZERO;
        public int blankCashInCount;
        public BigDecimal insurance = BigDecimal.ZERO;
        public int insuranceCount;
        public BigDecimal wealth = BigDecimal.ZERO;
        public int wealthCount;
        public BigDecimal receiver = BigDecimal.ZERO;
        public int receiverCount;
        /** 真实收款方按名称的转出额与笔数（已剔除对划、同名、空名、保险、理财） */
        public Map<String, BigDecimal> receiverOut = new LinkedHashMap<>();
        public Map<String, Integer> receiverCounts = new LinkedHashMap<>();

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
    public static final int CAT_INSURANCE = 10;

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

        for (TransactionRecord r : records) {
            if (r == null) continue;
            if (r.time == null) continue;
            if (TransactionClassifier.isInflow(r) || TransactionClassifier.isOutflow(r)) flowCount++;
            BigDecimal amount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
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
            int cat = income ? classifyIncome(counterparty, salaryCpFlows, investCpFlows)
                             : classifyExpense(r, counterparty, text, salaryCpFlows, investCpFlows);

            items.add(new Item(r, income, amount, r.time, cat));
            if (r.accountClean != null && !r.accountClean.isEmpty()) accounts.add(r.accountClean);
        }

        // 资产购置对撞（只认对手方/摘要命中房产、车辆特征词的付款；命中后改判为 CAT_ASSET，避免与消费重复计数）
        result.propertyHits = matchProperties(items, properties, personClean);
        result.vehicleHits = matchVehicles(items, vehicles, personClean);

        // 个税申报收入按年/月归集
        Map<Integer, BigDecimal> taxByYear = new HashMap<>();
        Map<String, BigDecimal> taxByMonth = new HashMap<>();
        if (taxIncomes != null) {
            for (TaxIncomeRecord t : taxIncomes) {
                if (t == null || t.getAmount().compareTo(BigDecimal.ZERO) == 0) continue;
                if (!cleanName(t.getSubjectName()).equals(personClean)) continue;
                result.hasTaxData = true;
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
            apply(y, it);
            apply(m, it);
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
        InternalTransferAnalyzer.Result transfers = InternalTransferAnalyzer.analyze(
                person, records, salaryCpFlows.keySet());
        result.transfers = transfers;
        result.salaryCounterparties.addAll(salaryCpFlows.keySet());
        applyInternalDeduction(transfers, personClean, salaryCpFlows, investCpFlows, yearMap, monthMap);

        // 本人同名贷记：已被规则①配对的计入「本人对划」块，未配对的单独成块
        for (TransactionRecord r : selfCredits) {
            BigDecimal amount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
            if (transfers.internalInflowSet().contains(r)) {
                result.pairedSelfCreditInflow = result.pairedSelfCreditInflow.add(amount);
            } else {
                result.selfCreditInflow = result.selfCreditInflow.add(amount);
                result.selfCreditCount++;
            }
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
        result.counterparties = aggregateCounterparties(result.entries, salaryCpFlows, investCpFlows);
        result.outflowSplit = splitOutflows(records, personClean, transfers);
        return result;
    }

    /**
     * 账户总支出五桶拆分：与总流出同一批记录（{@link TransactionClassifier#isOutflow}），
     * 逐笔先判对划，再判同名、空名、保险、理财，剩下才是真实收款方，保证互斥且加总闭合。
     */
    private static OutflowSplit splitOutflows(List<TransactionRecord> records, String personClean,
                                              InternalTransferAnalyzer.Result transfers) {
        OutflowSplit s = new OutflowSplit();
        for (TransactionRecord r : records) {
            if (r == null) continue;
            // 流入侧只取「无交易对方里的现金存入」，与下方 blankCash 同构，供来源文案直接读取
            if (TransactionClassifier.isInflow(r)) {
                accumulateBlankCashIn(s, r);
                continue;
            }
            if (!TransactionClassifier.isOutflow(r)) continue;
            BigDecimal amount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
            if (amount.signum() <= 0) continue;
            String cp = r.counterpartyClean != null
                    ? cleanName(r.counterpartyClean) : cleanName(r.counterparty);
            s.total = s.total.add(amount);
            if (transfers != null && transfers.internalOutflowSet().contains(r)) {
                s.pair = s.pair.add(amount);
            } else if (!cp.isEmpty() && cp.equals(personClean)) {
                s.selfUnpaired = s.selfUnpaired.add(amount);
            } else if (transfers != null && transfers.insuranceOutflowSet().contains(r)) {
                // 保险、理财先于空名判定：空对手方不应把保费/申购算成「付给外人」
                s.insurance = s.insurance.add(amount);
                s.insuranceCount++;
            } else if (transfers != null && transfers.wealthOutflowSet().contains(r)) {
                s.wealth = s.wealth.add(amount);
                s.wealthCount++;
            } else if (cp.isEmpty()) {
                s.blank = s.blank.add(amount);
                s.blankCount++;
                String cashText = joinText(r.summary, r.remark, r.tradeType);
                if ((r.isCashTransaction && "取款".equals(r.cashType))
                        || containsAny(cashText, CASH_KEYS)) {
                    s.blankCash = s.blankCash.add(amount);
                    s.blankCashCount++;
                }
            } else {
                s.receiver = s.receiver.add(amount);
                s.receiverCount++;
                s.receiverOut.merge(cp, amount, BigDecimal::add);
                s.receiverCounts.merge(cp, 1, Integer::sum);
            }
        }
        return s;
    }

    /**
     * 「无交易对方」桶内的现金存入：与 {@link #splitOutflows} 里 blankCash 的判定键对称
     * （现金标志 + 现金语义关键词），同一批记录、同一个空对手方判定、同一处结果对象。
     */
    private static void accumulateBlankCashIn(OutflowSplit s, TransactionRecord r) {
        if (r.time == null) return;
        BigDecimal amount = r.amountAbs != null ? r.amountAbs
                : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
        if (amount.signum() <= 0) return;
        String cp = r.counterpartyClean != null
                ? cleanName(r.counterpartyClean) : cleanName(r.counterparty);
        if (!cp.isEmpty()) return;
        String cashText = joinText(r.summary, r.remark, r.tradeType);
        if ((r.isCashTransaction && "存款".equals(r.cashType))
                || containsAny(cashText, CASH_IN_KEYS)) {
            s.blankCashIn = s.blankCashIn.add(amount);
            s.blankCashInCount++;
        }
    }

    /**
     * 按对手方 + 方向归堆：每个对手方分别累加转入、转出的金额和笔数，
     * 并标注是否已被工资/理财分析认定，供结论层直接取用。
     */
    private static List<CounterpartyFlow> aggregateCounterparties(List<CategoryEntry> entries,
                                                                  Map<String, BigDecimal[]> salaryCpFlows,
                                                                  Map<String, BigDecimal[]> investCpFlows) {
        Map<String, CounterpartyFlow> map = new LinkedHashMap<>();
        for (CategoryEntry entry : entries) {
            String name = cleanName(entry.counterparty);
            CounterpartyFlow flow = map.computeIfAbsent(name, key -> {
                CounterpartyFlow created = new CounterpartyFlow();
                created.name = key;
                return created;
            });
            BigDecimal amount = entry.amount == null ? BigDecimal.ZERO : entry.amount;
            if (entry.income) {
                flow.inflow = flow.inflow.add(amount);
                flow.inflowCount++;
            } else {
                flow.outflow = flow.outflow.add(amount);
                flow.outflowCount++;
            }
        }
        for (CounterpartyFlow flow : map.values()) {
            flow.salarySource = salaryCpFlows.containsKey(flow.name);
            // 与集中度、去向归类共用同一判定，不再只看 investCpFlows 的精确键
            flow.investment = FamilyFlowClassifier.isWealthCounterparty(
                    flow.name, investCpFlows.keySet());
        }
        List<CounterpartyFlow> list = new ArrayList<>(map.values());
        list.sort((a, b) -> {
            int c = b.gross().compareTo(a.gross());
            return c != 0 ? c : a.name.compareTo(b.name);
        });
        return list;
    }

    /**
     * 把本人账户对划、理财申赎流入从「其他流入」中剔除。
     * 工资/理财对手方已由工资列、理财赎回列承接，不再重复扣；本人姓名互转两侧本就不计入。
     */
    private static void applyInternalDeduction(InternalTransferAnalyzer.Result transfers,
                                               String personClean,
                                               Map<String, BigDecimal[]> salaryCpFlows,
                                               Map<String, BigDecimal[]> investCpFlows,
                                               Map<Integer, GapRow> yearMap,
                                               Map<String, GapRow> monthMap) {
        if (transfers == null) return;
        for (InternalTransferAnalyzer.TransferPair pair : transfers.getPairs()) {
            addInternalDeduction(pair.in, pair.amount(), personClean, salaryCpFlows, investCpFlows,
                    yearMap, monthMap);
        }
        for (InternalTransferAnalyzer.WealthFlow flow : transfers.getWealthFlows()) {
            if (!flow.inflow || flow.insurance) continue;
            addInternalDeduction(flow.record, flow.amount(), personClean, salaryCpFlows, investCpFlows,
                    yearMap, monthMap);
        }
    }

    private static void addInternalDeduction(TransactionRecord record, BigDecimal amount,
                                             String personClean,
                                             Map<String, BigDecimal[]> salaryCpFlows,
                                             Map<String, BigDecimal[]> investCpFlows,
                                             Map<Integer, GapRow> yearMap,
                                             Map<String, GapRow> monthMap) {
        if (record == null || record.time == null || amount == null || amount.signum() == 0) return;
        String cp = record.counterpartyClean != null ? record.counterpartyClean : cleanName(record.counterparty);
        if (!cp.isEmpty() && cp.equals(personClean)) return;
        if (salaryCpFlows.containsKey(cp) || investCpFlows.containsKey(cp)) return;

        GapRow yearRow = yearMap.computeIfAbsent(record.time.getYear(), k -> rowOf(k, 0));
        yearRow.internalInflow = yearRow.internalInflow.add(amount);
        yearRow.internalCount++;

        String monthKey = String.format("%d-%02d", record.time.getYear(), record.time.getMonthValue());
        GapRow monthRow = monthMap.computeIfAbsent(monthKey,
                k -> rowOf(record.time.getYear(), record.time.getMonthValue()));
        monthRow.internalInflow = monthRow.internalInflow.add(amount);
        monthRow.internalCount++;
    }

    private static GapRow rowOf(int year, int month) {
        GapRow row = new GapRow();
        row.year = year;
        row.month = month;
        return row;
    }

    private static void apply(GapRow row, Item it) {
        switch (it.cat) {
            case CAT_SALARY:
                // 进账加、出账冲减（净额口径），与家庭资产「工资收入」一致；毛额只累加进账
                if (it.income) {
                    row.salaryFlow = row.salaryFlow.add(it.amount);
                    row.salaryGrossInflow = row.salaryGrossInflow.add(it.amount);
                } else {
                    row.salaryFlow = row.salaryFlow.subtract(it.amount);
                }
                break;
            case CAT_INVEST_REDEEM: row.investRedeem = row.investRedeem.add(it.amount); break;
            case CAT_OTHER_IN: row.otherInflow = row.otherInflow.add(it.amount); break;
            case CAT_CONSUMPTION: row.consumption = row.consumption.add(it.amount); break;
            case CAT_CASH: row.cashWithdraw = row.cashWithdraw.add(it.amount); break;
            case CAT_INVEST_BUY: row.investBuy = row.investBuy.add(it.amount); break;
            case CAT_INSURANCE:
                if (it.income) row.insuranceRedeem = row.insuranceRedeem.add(it.amount);
                else row.insuranceBuy = row.insuranceBuy.add(it.amount);
                break;
            case CAT_ASSET: row.assetPurchase = row.assetPurchase.add(it.amount); break;
            case CAT_LOAN:
            case CAT_OTHER_OUT: row.otherOutflow = row.otherOutflow.add(it.amount); break;
            default: break;
        }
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
        e.summary = joinText(it.record.summary, it.record.tradeType, it.record.remark).trim();
        e.originalRow = it.record.originalRow;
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
    private static int classifyIncome(String counterparty,
                                      Map<String, BigDecimal[]> salaryCpFlows,
                                      Map<String, BigDecimal[]> investCpFlows) {
        if (salaryCpFlows.containsKey(counterparty)) return CAT_SALARY;
        // 保险与理财同一判定出口：保险机构优先单列，不再并入理财赎回
        if (InternalTransferAnalyzer.isInsuranceCounterparty(counterparty)) return CAT_INSURANCE;
        if (FamilyFlowClassifier.isWealthCounterparty(counterparty, investCpFlows.keySet())) {
            return CAT_INVEST_REDEEM;
        }
        return CAT_OTHER_IN;
    }

    private static int classifyExpense(TransactionRecord r, String counterparty, String text,
                                       Map<String, BigDecimal[]> salaryCpFlows,
                                       Map<String, BigDecimal[]> investCpFlows) {
        String cashText = joinText(r.summary, r.remark, r.tradeType);
        boolean cashOut = (r.isCashTransaction && "取款".equals(r.cashType))
                || containsAny(cashText, CASH_KEYS);
        if (cashOut) return CAT_CASH;

        // 工资对手方的出账按工资冲减处理（如发错退回），与家庭资产「工资收入」的净额口径一致
        if (salaryCpFlows.containsKey(counterparty)) return CAT_SALARY;
        // 保险机构出账单列，不并入理财申购
        if (InternalTransferAnalyzer.isInsuranceCounterparty(counterparty)) return CAT_INSURANCE;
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
                                                  String personClean) {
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
                        date.plusDays(PROPERTY_DAYS_AFTER), PROPERTY_PAYEE_KEYS, hit.price);
            }
            hits.add(hit);
        }
        return hits;
    }

    private static List<AssetHit> matchVehicles(List<Item> items, List<VehicleRecord> vehicles,
                                                String personClean) {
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
                        date.plusDays(VEHICLE_DAYS_AROUND), VEHICLE_PAYEE_KEYS, null, MIN_VEHICLE_PAYMENT);
            }
            hits.add(hit);
        }
        return hits;
    }

    private static void matchPayments(List<Item> items, AssetHit hit, LocalDate from, LocalDate to,
                                      String[] payeeKeys, BigDecimal price) {
        matchPayments(items, hit, from, to, payeeKeys, price, MIN_ASSET_PAYMENT);
    }

    /**
     * 对撞付款判定：只认「对手方或摘要命中资产特征词」的支出，且设最低付款门槛过滤小额。
     * 刻意不做金额比例兜底——纯个人/个体户转账、取现哪怕金额落在成交价区间，也不能据此认定为
     * 购置付款（取现进一步整体排除：现金买房无法对撞到对手方）。
     */
    private static void matchPayments(List<Item> items, AssetHit hit, LocalDate from, LocalDate to,
                                      String[] payeeKeys, BigDecimal price, BigDecimal minPayment) {
        BigDecimal minAmount = price != null && price.compareTo(BigDecimal.ZERO) > 0
                ? price.multiply(new BigDecimal("0.05")).max(minPayment) : minPayment;
        for (Item it : items) {
            if (it.income || it.cat == CAT_ASSET || it.cat == CAT_CASH) continue;
            LocalDate day = it.time.toLocalDate();
            if (day.isBefore(from) || day.isAfter(to)) continue;
            if (it.amount.compareTo(minAmount) < 0) continue;

            String counterparty = it.record.counterpartyClean != null ? it.record.counterpartyClean
                    : cleanName(it.record.counterparty);
            if (!containsAny(counterparty, payeeKeys)
                    && !containsAny(joinText(it.record.summary, it.record.remark), payeeKeys)) continue;

            it.cat = CAT_ASSET;
            AssetPayment pay = new AssetPayment();
            pay.time = it.time;
            pay.counterparty = it.record.counterparty;
            pay.summary = it.record.summary;
            pay.bank = it.record.bank;
            pay.account = it.record.account;
            pay.amount = it.amount;
            pay.originalRow = it.record.originalRow;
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
