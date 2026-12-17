package com.bankflow.analysis;

import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.config.ConfigUtils;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.EntityClassifier;
import com.bankflow.util.SalaryDetector;
import com.bankflow.util.TextNormalizer;
import com.bankflow.util.TransactionClassifier;
import com.bankflow.util.TransactionFingerprint;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 交易类型统计：把 32 个子类映射到 6 个大类，并判定对手方性质。
 * <p>
 * 只读 {@link RelationshipAnalyzer.Relationship}（分析师已算好的类型/笔数/金额），
 * 不重扫流水。结果写入 AnalysisResultStore，界面只负责展示与筛选。
 * <p>
 * 判定顺序（逐笔口径）：
 * 缺失 → 工资 → 保险 → 现金存取 → 信用卡还款 → 存管/证券清算户 → 信用卡清算户
 * → 利息收入/租金收入/经营收入 → 贷款利息 → 通道（先还原用途；认不出时按对手方是否有转入落
 * 「第三方支付」或「支付通道（用途不明）」）→ 内部户
 * → 消费（房产和车位/机动车/交通出行/医疗/生活/日常/第三方支付）
 * → 证券 → 贷款 → 理财 → 称谓人名 → 店铺 → 拼音人名 → 机构 → 自然人 → 待核实。
 * <ul>
 *   <li>工资薪酬：优先复用 RelationshipAnalyzer 已用 SalaryDetector 判出的工资类型（SUB_SALARY），
 *       与家庭资产页签共用同一套工资口径，不自建关键词表，也不覆盖它的结论；
 *       另补一道逐笔薪资文本（备注/摘要写明工资的转入），与空对手方分支共用同一词表与排除规则，
 *       避免对手方是「XX银行股份有限公司」时整体行为判定不过而漏成机构往来。</li>
 *   <li>现金存取：复用异常交易检测的现金判定与存现/取现词表，去掉 1 万元门槛，
 *       只决定子类归属，不改异常检测页本身的阈值行为。</li>
 *   <li>通道优先于专户：名字命中通道词或八个裸品牌名，即使含「专户」也判支付通道；
 *       但通道内先按商户/备注/摘要/交易类型还原用途，命中即归对应子类；
 *       认不出时按对手方整体方向分流（对手方级，同一对手方整组同进同退）：
 *       该对手方只有转出、没有任何转入 → 整组落「第三方支付」（消费类）；
 *       只要有一笔转入（备付金回流、通道提现等）→ 整组留「支付通道（用途不明）」（资金往来）。</li>
 *   <li>内部户：产品户/募集/兑付/挂账/现金户/赎回户/赎回账户/申购户/本金户/待处理等记账科目。</li>
 *   <li>外汇兑换：备注/摘要/交易类型/商户写明结汇/售汇/购汇/外汇兑换/外汇买卖/币种折算，
 *       且对手方是银行或本人账户才成立；币种不是人民币只作辅助线索，单看币种不算，
 *       外币账户的工资、消费、理财仍走各自子类。本人账户互转先于这里剔除，不会被收进兑换。</li>
 *   <li>机构类：单笔转入直接留「机构往来」；本笔是出账时才按对手方净额分流，
 *       净流出（≤0）并入「日常消费」，净流入仍留「机构往来」；不设独立的机构支出子类。</li>
 * </ul>
 */
public class TransactionCategoryAnalyzer {

    /** nameKey 是逐笔热路径：Pattern 只编译一次，避免每笔 replaceAll 重新编译 */
    private static final Pattern NAME_KEY_PATTERN = Pattern.compile("[\\s\\u3000\\u200B]");
    private static final Pattern MISSING_NAME_STRIP_PATTERN = Pattern.compile("[\\s*＊]+");

    public static final String MAJOR_INCOME = "收入类";
    /** 理财类：证券基金、家庭保险、信托理财（申赎/保费，净额通常只是资产搬家） */
    public static final String MAJOR_WEALTH = "理财类";
    /** 贷款类：信用卡还款/房贷按揭/车贷/经营贷/消费贷 + 用途不明兜底（净额通常为负，读作净还贷） */
    public static final String MAJOR_LOAN = "贷款类";
    /**
     * 资金往来：语义已收窄为通道转入（支付通道（用途不明））、自然人往来、家庭往来、机构往来。
     * 常量名与字符串保持不变，避免旧引用失效。
     */
    public static final String MAJOR_TRANSFER = "资金往来";
    public static final String MAJOR_CONSUME = "消费类";
    public static final String MAJOR_PENDING = "待核实";
    public static final String[] MAJOR_ORDER = {
            MAJOR_INCOME, MAJOR_WEALTH, MAJOR_LOAN, MAJOR_TRANSFER, MAJOR_CONSUME, MAJOR_PENDING};

    public static final String SUB_SALARY = "工资薪酬";
    public static final String SUB_INTEREST_INCOME = "利息收入";
    public static final String SUB_RENT_INCOME = "租金收入";
    public static final String SUB_OPERATING_INCOME = "经营收入";
    public static final String SUB_DAILY = "日常消费";
    public static final String SUB_MEDICAL = "医疗教育";
    public static final String SUB_UTILITY = "生活缴费";
    /** 消费类：置业/地产/车位等不动产类消费 */
    public static final String SUB_HOUSING = "房产和车位";
    /** 消费类：汽车销售/汽贸/车管所等机动车类消费 */
    public static final String SUB_VEHICLE = "机动车";
    /** 消费类：交通使用成本（加油/停车/过路/打车/机票/火车票/公交地铁/租车共享），不含购车与维修保养 */
    public static final String SUB_TRANSPORT = "交通出行";
    /** 理财类：券商/基金/第三方存管 */
    public static final String SUB_SECURITIES = "证券基金";
    public static final String SUB_FINANCE = "信托理财";
    public static final String SUB_INSURANCE = "家庭保险";
    /** 贷款类子类：贷款利息（含罚息、复利） */
    public static final String SUB_LOAN_INTEREST = "贷款利息";
    /** 贷款类子类：信用卡还款 */
    public static final String SUB_CREDIT_CARD_REPAY = "信用卡还款";
    /** 贷款类子类：房贷按揭 */
    public static final String SUB_MORTGAGE = "房贷按揭";
    /** 贷款类子类：车贷 */
    public static final String SUB_CAR_LOAN = "车贷";
    /** 贷款类子类：消费贷（含花呗/借呗/白条等网络消费贷） */
    public static final String SUB_CONSUMER_LOAN = "消费贷";
    /** 贷款类子类：经营贷 */
    public static final String SUB_BUSINESS_LOAN = "经营贷";
    /** 贷款类兜底：能进贷款类但用途无法从文本判定的记录（如只有「XX银行个人贷款户」） */
    public static final String SUB_LOAN = "贷款还款（用途不明）";
    /** 消费类：通道用途不明、且该对手方只有转出没有转入的记录（微信/支付宝等第三方支付平台） */
    public static final String SUB_CHANNEL = "第三方支付";
    /** 资金往来：通道用途不明、且该对手方有转入（备付金回流、通道提现等）的记录，整组留在原处 */
    public static final String SUB_CHANNEL_INBOUND = "支付通道（用途不明）";
    public static final String SUB_NATURAL = "自然人往来";
    /** 家庭成员往来：沿用 FamilyFlowClassifier 的认定结果，留在资金往来 */
    public static final String SUB_FAMILY = "家庭往来";
    public static final String SUB_ORG = "机构往来";
    /** 资金往来：结汇/售汇/购汇等外汇兑换，对手方须是银行或本人账户，只看币种不成立 */
    public static final String SUB_FX = "外汇兑换";
    /** 待核实的五个子类 */
    public static final String SUB_CASH = "现金存取";
    public static final String SUB_BANK_INTERNAL = "银行内部户";
    public static final String SUB_ACCOUNT = "账户类";
    public static final String SUB_MISSING_PARTY = "对手方缺失";
    public static final String SUB_UNKNOWN = "其他未识别";

    /** 子类展示顺序（也是胶囊行顺序）：按大类 收入类 → 理财类 → 贷款类 → 资金往来 → 消费类 → 待核实 */
    public static final String[] SUB_ORDER = {SUB_SALARY,
            SUB_INTEREST_INCOME, SUB_RENT_INCOME, SUB_OPERATING_INCOME,
            SUB_SECURITIES, SUB_INSURANCE, SUB_FINANCE,
            SUB_LOAN_INTEREST, SUB_CREDIT_CARD_REPAY, SUB_MORTGAGE, SUB_CAR_LOAN, SUB_BUSINESS_LOAN, SUB_CONSUMER_LOAN, SUB_LOAN,
            SUB_CHANNEL_INBOUND, SUB_NATURAL, SUB_FAMILY, SUB_ORG, SUB_FX,
            SUB_HOUSING, SUB_VEHICLE, SUB_TRANSPORT, SUB_MEDICAL, SUB_UTILITY, SUB_DAILY, SUB_CHANNEL,
            SUB_CASH, SUB_BANK_INTERNAL, SUB_ACCOUNT, SUB_MISSING_PARTY, SUB_UNKNOWN};

    public static final String NATURE_NATURAL = "自然人";
    public static final String NATURE_ORG = "机构";
    public static final String NATURE_CHANNEL = "支付通道";
    public static final String NATURE_MISSING = "缺失";

    /** 子类 → 大类。新增子类时只改这张表与分类规则，界面不用动。 */
    private static final Map<String, String> SUB_TO_MAJOR = new LinkedHashMap<>();

    static {
        SUB_TO_MAJOR.put(SUB_SALARY, MAJOR_INCOME);
        SUB_TO_MAJOR.put(SUB_INTEREST_INCOME, MAJOR_INCOME);
        SUB_TO_MAJOR.put(SUB_RENT_INCOME, MAJOR_INCOME);
        SUB_TO_MAJOR.put(SUB_OPERATING_INCOME, MAJOR_INCOME);

        SUB_TO_MAJOR.put(SUB_DAILY, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_MEDICAL, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_UTILITY, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_HOUSING, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_VEHICLE, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_TRANSPORT, MAJOR_CONSUME);
        SUB_TO_MAJOR.put(SUB_CHANNEL, MAJOR_CONSUME);

        SUB_TO_MAJOR.put(SUB_SECURITIES, MAJOR_WEALTH);
        SUB_TO_MAJOR.put(SUB_FINANCE, MAJOR_WEALTH);
        SUB_TO_MAJOR.put(SUB_INSURANCE, MAJOR_WEALTH);
        SUB_TO_MAJOR.put(SUB_LOAN_INTEREST, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_LOAN, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_CREDIT_CARD_REPAY, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_MORTGAGE, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_CAR_LOAN, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_BUSINESS_LOAN, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_CONSUMER_LOAN, MAJOR_LOAN);
        SUB_TO_MAJOR.put(SUB_CHANNEL_INBOUND, MAJOR_TRANSFER);
        SUB_TO_MAJOR.put(SUB_NATURAL, MAJOR_TRANSFER);
        SUB_TO_MAJOR.put(SUB_FAMILY, MAJOR_TRANSFER);
        SUB_TO_MAJOR.put(SUB_ORG, MAJOR_TRANSFER);
        SUB_TO_MAJOR.put(SUB_FX, MAJOR_TRANSFER);

        SUB_TO_MAJOR.put(SUB_CASH, MAJOR_PENDING);
        SUB_TO_MAJOR.put(SUB_BANK_INTERNAL, MAJOR_PENDING);
        SUB_TO_MAJOR.put(SUB_ACCOUNT, MAJOR_PENDING);
        SUB_TO_MAJOR.put(SUB_MISSING_PARTY, MAJOR_PENDING);
        SUB_TO_MAJOR.put(SUB_UNKNOWN, MAJOR_PENDING);
    }

    /** 对手方缺失的占位写法 */
    private static final Set<String> MISSING_NAMES = new LinkedHashSet<>(Arrays.asList(
            "", "-", "—", "－", "/", "\\N", "null", "NULL", "Null", "N/A", "未知", "未知对方", "不详",
            "无", "其他", "其它", "特约商户", "充值服务", "消费", "转账"));

    /** 支付通道形态词（命中即通道，优先于专户）；裸「清算」交给下面的语境组合判定 */
    private static final String[] CHANNEL_WORDS = {
            "支付", "快捷", "备付金", "收单", "代付", "无卡", "扫码"};

    /**
     * 「清算」只有在带上支付语境词时才算支付通道，避免把存管/证券/信用卡的清算户收进通道。
     * 「清算中心」刻意保留：中国铁路总公司资金清算中心维持现状仍落支付通道。
     */
    private static final String[] PAY_CLEARING_CONTEXT_WORDS = {
            "支付", "网络", "银联", "网联", "第三方", "备付金", "收单", "商务", "快捷", "代付", "清算中心"};

    /** 八个只有品牌、没有「支付」二字的通道名兜底 */
    private static final String[] CHANNEL_BRANDS = {
            "财付通", "微信", "支付宝", "银联", "钱袋宝", "合众易宝", "拼多多", "美团"};

    /**
     * 账户类（产品 / 申购赎回 / 募集 / 兑付）形态词，待核实下单独成子类。
     * 「产品」刻意收窄成带账户形态的组合，避免误伤「农副产品/农产品/水产品」商户；
     * 也刻意不含裸「理财」，避免误伤「招银理财」等真实机构名。
     */
    private static final String[] ACCOUNT_WORDS = {
            "产品户", "产品专户", "产品资金", "产品申购", "产品赎回", "产品本金", "产品收益",
            "募集", "兑付", "申购户", "赎回户", "赎回账户", "本金户"};

    /** 银行内部户（过渡户 / 专户 / 清算 / 挂账 / 归集等记账科目） */
    private static final String[] BANK_INTERNAL_WORDS = {
            "待清算", "清算账户", "专户", "过渡户", "汇差", "内部户", "归集户", "归集", "尾箱",
            "平账", "暂收", "暂付", "应付", "应收", "挂账", "现金户", "待处理"};

    /**
     * 个贷条线的平账科目（如「个贷系统平账专户」「个贷系统平账专户A户」）：
     * 虽含「专户」会命中内部户，但它服务个贷放款/还款清算，按用户口径整组归贷款类（用途不明），
     * 因此在内部户判定之前单独拦一道。
     */
    private static final String[] LOAN_BALANCING_WORDS = {"个贷系统平账", "个贷平账", "贷款平账"};

    /** 逐笔信用卡还款：备注/摘要/交易类型/商户任一命中还款词，且本笔为转出 → 信用卡还款 */
    private static final String[] CREDIT_CARD_REPAY_WORDS = {
            "信用卡预约还款", "贷记卡预约还款", "贷记卡约定扣款", "信用卡约定还款",
            "信用卡一键还款", "信用卡卡号还款", "信用卡还款"};

    /** 信用卡还款机构名：名字命中即归「信用卡还款」（备注缺失时兜底） */
    private static final String[] CREDIT_CARD_NAME_WORDS = {
            "信用卡存放清算款项户", "人民币应收清算户", "信用卡中心"};

    /** 房贷/按揭 */
    private static final String[] MORTGAGE_WORDS = {
            "按揭", "房贷", "个人住房贷款", "住房贷款", "公积金贷款", "公积金还款", "住房抵押", "贷款本息"};

    /** 本人互转例外：摘要/交易类型/备注/商户命中贷款语境词即不按本人互转剔除，交正常分类 */
    private static final String[] OWN_TRANSFER_LOAN_WORDS = {"贷款", "房贷", "按揭"};

    /** 车贷 */
    private static final String[] CAR_LOAN_WORDS = {"车贷", "汽车贷款", "购车贷款", "车辆贷款", "汽车金融"};

    /** 车贷金融/租赁机构：名称命中且带汽车/车辆/购车语境 → 车贷，不依赖 LOAN_WORDS 触发 */
    private static final String[] CAR_FINANCE_WORDS = {"汽车金融", "汽车财务", "汽车租赁", "融资租赁"};

    /** 经营贷（微贷：小微企业贷款，与小微贷同族） */
    private static final String[] BUSINESS_LOAN_WORDS = {
            "经营贷", "小微贷", "微贷", "商户贷", "生意贷", "助业贷", "税贷"};

    /** 消费贷/网络消费贷 */
    private static final String[] CONSUMER_LOAN_WORDS = {
            "消费贷", "消费金融", "借呗", "花呗", "白条", "月付", "微粒贷", "网商贷", "金条", "分期"};

    /** 存管/证券清算户形态：名字侧判定为证券基金 */
    private static final String[] CLEARING_ACCOUNT_SHAPE_WORDS = {"清算", "资金户", "美元户"};

    /** 信用卡清算/款项户形态：备注为空时按名字兜底判「信用卡还款」 */
    private static final String[] CREDIT_CARD_CLEARING_WORDS = {"清算", "款项户", "还款"};

    private static final String[] MEDICAL_WORDS = {
            "医院", "卫生院", "诊所", "药房", "药店", "医药", "医疗", "门诊", "住院", "体检", "卫生",
            "学校", "大学", "学院", "中学", "小学", "幼儿园", "教育", "培训", "学费", "考试",
            "书店", "图书馆"};

    private static final String[] UTILITY_WORDS = {
            "水费", "电费", "燃气", "煤气", "天然气", "供电", "电力", "电业", "自来水", "水务",
            "物业", "供暖", "热力", "电信", "移动", "联通", "宽带", "话费", "缴费", "有线电视"};

    private static final String[] DAILY_WORDS = {
            "超市", "商场", "百货", "便利店", "餐饮", "饭店", "餐厅", "酒店", "宾馆", "食品", "加油",
            "石化", "石油", "购物", "商城", "专卖", "烟酒", "服饰", "服装", "母婴", "生鲜", "菜市场",
            "外卖", "咖啡", "影城", "影院", "健身", "美容", "美发",
            // 「沃尔玛（中国）投资有限公司」含「投资」，会被理财误收，先按商超抢到日常消费
            "沃尔玛",
            // 汽车后市场：汽修/汽配/养护属使用成本，不归机动车（购车）；
            // 机动车分支命中 VEHICLE_EXCLUDE_WORDS（维修/保养/充电）后会落回普通规则，由这里接住
            "汽修", "汽车维修", "修车", "汽配", "汽车配件", "汽车养护", "养车",
            "汽车保养", "汽车美容"};

    /**
     * 交通出行（只装使用成本，不含购车/车贷/维修保养）。
     * 刻意不使用裸词「出行」「交通」「高铁」「T3」，避免误伤易行出行旅游、交通银行、高铁磊等人名；
     * 「T3出行」按完整短语保留。
     */
    private static final String[] TRANSPORT_WORDS = {
            // 加油
            "加油", "中国石化", "中石化", "中国石油", "中石油", "石化", "石油", "壳牌", "中海油",
            // 停车
            "停车", "泊车", "停车场", "速泊",
            // 过路 / ETC
            "ETC", "通行费", "高速通行", "收费公路", "路桥", "速通",
            // 打车 / 网约车
            "滴滴", "首汽约车", "曹操出行", "T3出行", "高德打车", "花小猪", "网约车", "出租车", "优步",
            // 机票
            "航空", "机票", "民航", "携程", "去哪儿", "飞猪", "同程", "航旅",
            // 火车票
            "中国铁路", "铁路网络", "12306", "火车票",
            // 公交地铁
            "地铁", "轨道交通", "公交", "一卡通", "交通卡",
            // 租车 / 共享单车
            "共享单车", "哈啰", "摩拜", "青桔", "美团单车", "神州租车", "一嗨租车", "租车"};

    /**
     * 外汇兑换（资金往来）：只认明确的兑换动作用语。
     * 币种不是人民币只是辅助线索，单看币种不成立——外币账户的工资、消费、理财仍走各自子类。
     */
    private static final String[] FX_WORDS = {
            "结汇", "售汇", "购汇", "外汇兑换", "外汇买卖", "币种折算", "外汇折算"};

    /** 外汇兑换误伤排除：「零售汇款」里恰好含「售汇」二字，属汇款业务，不是兑换 */
    private static final String[] FX_EXCLUDE_WORDS = {"零售汇款"};

    private static final String[] LOAN_WORDS = {"贷款", "放款", "还款", "按揭", "分期", "信用卡", "消费金融", "汽车金融"};

    /** 利息收入：只认转入；贷款利息/罚息等支出由方向与贷款利息词表挡掉 */
    private static final String[] INTEREST_INCOME_WORDS = {
            "利息收入", "存款利息", "结息", "通知存款", "债券利息", "利息"};
    private static final String[] INTEREST_INCOME_EXCLUDE_WORDS = {
            "利息支出", "贷款利息", "按揭利息", "房贷利息", "车贷利息", "罚息", "复利", "利息费用", "手续费"};

    /** 租金收入：只认转入；租金支出/物业费不得归入 */
    private static final String[] RENT_INCOME_WORDS = {
            "租金", "房租", "房屋出租", "租赁收入", "场地租金", "商铺租金"};
    private static final String[] RENT_INCOME_EXCLUDE_WORDS = {
            "租金支出", "房租支出", "物业费", "租赁费"};

    /** 经营收入：只认转入；经营贷/还款/退款不得归入 */
    private static final String[] OPERATING_INCOME_WORDS = {
            "经营收入", "营业收入", "销售款", "货款", "服务费", "营业额", "承包款", "工程款", "结算款"};
    private static final String[] OPERATING_INCOME_EXCLUDE_WORDS = {
            "经营贷", "贷款", "还款", "退款", "退货"};

    /** 贷款利息：含罚息、复利；只认转出 */
    private static final String[] LOAN_INTEREST_WORDS = {
            "贷款利息", "按揭利息", "房贷利息", "车贷利息", "利息支出", "罚息", "复利", "信用卡利息"};

    private static final String[] FINANCE_WORDS = {
            "理财", "信托", "期货", "资管", "资产管理", "财富管理", "投资", "交易所"};

    /**
     * 券商 / 基金公司 / 第三方存管：命中即「证券基金」，优先于「信托理财」。
     * 平安、中信等兼营品牌靠顺序区分：含「保险/人寿/财险/寿险」的先判家庭保险（见 subTypeOf）。
     */
    private static final String[] SECURITIES_WORDS = {
            "证券", "基金", "第三方存管", "证银转账", "证券资金", "券商", "股票",
            "国泰君安", "东方财富", "易方达", "嘉实", "博时", "汇添富"};

    /** 置业/不动产类消费：必须先于机构净额分流判定，否则会被日常消费/机构往来吸走 */
    private static final String[] HOUSING_WORDS = {
            "置业", "地产", "房产", "不动产", "车位", "车库", "房地产开发"};

    /** 机动车类消费：必须先于机构净额分流判定 */
    private static final String[] VEHICLE_WORDS = {
            "汽车销售", "汽贸", "汽车贸易", "4S", "车管所", "机动车"};

    /** 机动车排除词：保养、维修、充电一类小额支出不算购车 */
    private static final String[] VEHICLE_EXCLUDE_WORDS = {"维修", "保养", "充电", "超充"};

    /** 房产和车位：单笔转出达到该金额才认定为购房 */
    private static final BigDecimal HOUSING_MIN_AMOUNT = new BigDecimal("100000");
    /** 机动车：单笔金额达到该金额才认定为购车 */
    private static final BigDecimal VEHICLE_MIN_AMOUNT = new BigDecimal("50000");

    /** 证券基金排除词：慈善/行业协会/监管机构/公益救助不是证券交易 */
    private static final String[] SECURITIES_EXCLUDE_WORDS = {
            "慈善", "基金会", "监督管理委员会", "协会", "救助", "公益"};

    /** 「基金」裸词误判排除：基金会/慈善/救助/公益不是理财主体 */
    private static final String[] FUND_EXCLUDE_WORDS = {"基金会", "慈善", "救助", "公益"};

    /** 证券基金排除：银行货基与内部记账科目（错误字「代消」一并收），强制落账户类 */
    private static final String[] SECURITIES_BANK_WORDS = {
            "朝朝盈", "薪金煲", "待转购买", "上划款", "暂挂", "代销", "代消", "货币基金"};

    /**
     * 理财类产品本体名（不含账户形态）：即使名称里带年份、地区或数字，
     * 也要在店铺/机构分流之前判成信托理财，避免被当成机构往来。
     * 带申购户/赎回户/募集户/兑付户/本金户/收益户等账户形态的，
     * 仍由更靠前的 {@link #isBankInternalAccount(String)} 落到「账户类」。
     */
    private static final String[] WEALTH_PRODUCT_WORDS = {
            "乾元", "日新月异", "日日鑫", "日鑫月溢", "鑫享", "稳赢", "净值型", "平衡型",
            "开放式", "结构化", "优先级", "次级", "收益类", "理财产品", "集合资产管理计划",
            "信托计划", "资管计划"};

    /** 店铺/平台前缀与后缀 */
    private static final String[] SHOP_WORDS = {
            "淘宝", "天猫", "善融商务", "旗舰店", "专卖店", "专营店", "商店", "商铺", "店铺"};

    /** 机构名称形态词 */
    private static final String[] ORG_WORDS = {
            "公司", "有限", "集团", "股份", "厂", "中心", "医院", "学校", "大学", "学院",
            "银行", "农信", "农商", "信用社", "邮储", "银联", "保险", "证券", "基金", "信托", "支付",
            "平台", "商户", "事务所", "管理", "服务", "商贸", "贸易", "实业", "科技", "网络", "信息",
            "技术", "文化", "传媒", "地产", "置业", "物业", "建筑", "工程", "制造", "能源", "矿业",
            "合作社", "协会", "基金会", "政府", "局", "税务", "委员会", "办公室", "街道", "社区",
            "村民委员会", "支付宝", "微信", "财付通", "美团", "拼多多", "京东", "抖音", "快手",
            "云闪付", "航空", "铁路", "电力", "燃气", "水务", "通信", "电信", "移动", "联通"};

    private TransactionCategoryAnalyzer() {
    }

    /** 大类汇总行 */
    public static class MajorStat {
        public String major;
        public BigDecimal amount = BigDecimal.ZERO;
        public int transactionCount;
        public int counterpartyCount;
        /** 转入 */
        public BigDecimal income = BigDecimal.ZERO;
        /** 转出 */
        public BigDecimal expense = BigDecimal.ZERO;
        /** 净流入 = 转入 - 转出 */
        public BigDecimal net = BigDecimal.ZERO;
        /** 占全部转出总额的百分比，已保留 1 位小数 */
        public BigDecimal percent = BigDecimal.ZERO;
        /** 对手方性质细分（与 counterpartyCount 同步累计） */
        public int naturalCount;
        public int orgCount;
        public int channelCount;
        public int missingCount;

        MajorStat(String major) {
            this.major = major;
        }
    }

    /** 子类汇总行（按子类累计，界面胶囊筛选可直接用） */
    public static class SubStat {
        public String subType;
        public String major;
        public BigDecimal amount = BigDecimal.ZERO;
        public BigDecimal income = BigDecimal.ZERO;
        public BigDecimal expense = BigDecimal.ZERO;
        public BigDecimal net = BigDecimal.ZERO;
        public int transactionCount;
        public int counterpartyCount;
        /** 占全部转出总额的百分比，已保留 1 位小数（收入类子类分子用转入） */
        public BigDecimal percent = BigDecimal.ZERO;
        /** 对手方性质细分（与 counterpartyCount 同步累计） */
        public int naturalCount;
        public int orgCount;
        public int channelCount;
        public int missingCount;

        SubStat(String subType, String major) {
            this.subType = subType;
            this.major = major;
        }
    }

    /** 期间单元格：某大类/子类在某个年/月的转入、转出、笔数与净额 */
    public static class CellStat {
        public BigDecimal income = BigDecimal.ZERO;
        public BigDecimal expense = BigDecimal.ZERO;
        public int count;
        /** 转入笔数（下游按方向取笔数时不再自己数流水） */
        public int incomeCount;
        /** 转出笔数（下游按方向取笔数时不再自己数流水） */
        public int expenseCount;

        /** 净流入 = 转入 − 转出 */
        public BigDecimal net() {
            return income.subtract(expense);
        }
    }

    /** 期间逐笔记录：供台账两级穿透（大类 → 子类构成 → 明细记录 → 原始流水） */
    public static class PeriodRecord {
        public int year;
        public int month;
        public String major;
        public String sub;
        /** true=转入，false=转出 */
        public boolean income;
        public BigDecimal amount = BigDecimal.ZERO;
        /** 关联对手方（与关系汇总同一套解析规则） */
        public String counterparty;
        /** 归一后的对手方键，回填对手方集合时直接复用，避免再跑一遍 nameKey */
        public String partyKey;
        /** 原始流水，双击明细行时用于在汇总流水中定位 */
        public TransactionRecord record;
        /** 时间性质：分析阶段一次性算好并缓存，界面筛选用，不在渲染时逐行判定 */
        public HolidayCalendar.TimeNature timeNature = HolidayCalendar.TimeNature.OTHER;
        /** 是否现金存取（沿用 {@link TransactionCategoryAnalyzer#isCashRecord}，同样在分析阶段算好） */
        public boolean cash;
        /** 子类是否来自手工调整覆盖表：界面据此给改过的行加可见标记 */
        public boolean manual;
    }

    /** 期间汇总（年度 / 月度）：六个大类的期间转入/转出/净额 */
    public static class PeriodStat {
        public int year;
        /** 0 表示年度行 */
        public int month;
        /** 六大类期间单元格：key = 大类名 */
        public final Map<String, CellStat> majorCells = new LinkedHashMap<>();
        /** 子类期间单元格：key = 子类名（大类穿透的第一层） */
        public final Map<String, CellStat> subCells = new LinkedHashMap<>();
        /** 该期间逐笔记录；年度/月度共用同一批对象，不复制 */
        public final List<PeriodRecord> records = new ArrayList<>();

        /** 旧口径字段：消费类五子类转出合计 */
        public BigDecimal consumeExpense = BigDecimal.ZERO;
        /** 各消费子类各自的转出，供旧口径台账穿透展示 */
        public final Map<String, BigDecimal> consumeBySub = new LinkedHashMap<>();
        /** 信托理财转出（申购） */
        public BigDecimal financeExpense = BigDecimal.ZERO;
        /** 信托理财转入（赎回） */
        public BigDecimal financeIncome = BigDecimal.ZERO;
        /** 家庭保险转出（保费）：收支缺口唯一取数来源 */
        public BigDecimal insuranceExpense = BigDecimal.ZERO;
        /** 家庭保险转入（理赔/退保）：收支缺口唯一取数来源 */
        public BigDecimal insuranceIncome = BigDecimal.ZERO;

        public PeriodStat(int year, int month) {
            this.year = year;
            this.month = month;
        }

        public CellStat cell(String major) {
            return majorCells.get(major);
        }

        public BigDecimal netOf(String major) {
            CellStat c = majorCells.get(major);
            return c != null ? c.net() : BigDecimal.ZERO;
        }

        /** 期间六类转入合计（已剔除本人互转，与 Summary.totalIncome 同口径） */
        public BigDecimal totalIncome() {
            BigDecimal total = BigDecimal.ZERO;
            for (String major : MAJOR_ORDER) {
                CellStat c = majorCells.get(major);
                if (c != null) total = total.add(c.income);
            }
            return total;
        }

        /** 期间六类转出合计（已剔除本人互转，与 Summary.totalExpense 同口径） */
        public BigDecimal totalExpense() {
            BigDecimal total = BigDecimal.ZERO;
            for (String major : MAJOR_ORDER) {
                CellStat c = majorCells.get(major);
                if (c != null) total = total.add(c.expense);
            }
            return total;
        }

        /** 差额 = 六个大类净额相加 */
        public BigDecimal netTotal() {
            BigDecimal total = BigDecimal.ZERO;
            for (String major : MAJOR_ORDER) total = total.add(netOf(major));
            return total;
        }

        /**
         * 其他流入：本期间全部子类转入 − 合法收入子类（工资/利息/租金/经营收入）
         * − 信托理财、家庭保险、证券基金转入。理财申购/赎回、保险理赔是本金或赔付，
         * 不是“其他不明流入”；合法收入子类也不应被当成不明转入。
         */
        public BigDecimal otherInflow() {
            BigDecimal sum = BigDecimal.ZERO;
            for (Map.Entry<String, CellStat> e : subCells.entrySet()) {
                String sub = e.getKey();
                if (GapBucketMapping.isLegalIncome(sub)
                        || SUB_FINANCE.equals(sub) || SUB_INSURANCE.equals(sub) || SUB_SECURITIES.equals(sub)) {
                    continue;
                }
                CellStat c = e.getValue();
                // 其他转入是“毛转入”，负的 income 是方向/金额符号问题（如贷款还款），不能把外部转入冲成负数
                if (c != null && c.income.signum() > 0) sum = sum.add(c.income);
            }
            return sum;
        }

        public String label() {
            return month > 0 ? String.format("%d-%02d", year, month) : String.valueOf(year);
        }
    }

    /**
     * 对手方汇总：转入、转出、净额、转入/转出笔数，并带所属子类明细。
     * <p>
     * 键为姓名归一后的写法（{@link #nameKey}）；空串是「对手方缺失」桶。
     * 同一对手方可能跨子类（例如既有保费又有普通往来），{@link #subCells} 保留逐子类金额，
     * 下游按分类筛时直接取对应子类，不看主导子类。
     */
    public static class PartyStat {
        /** 归一后的对手方名；空串表示流水本身没有可用对手方 */
        public String name = "";
        /** 展示名；缺失桶固定为「对手方缺失」 */
        public String displayName = "";
        public BigDecimal income = BigDecimal.ZERO;
        public int incomeCount;
        public BigDecimal expense = BigDecimal.ZERO;
        public int expenseCount;
        /** 子类 → 转入/转出/笔数（按分类筛的唯一依据） */
        public final Map<String, CellStat> subCells = new LinkedHashMap<>();
        /** 金额最大的子类 / 大类，回填阶段计算，仅用于「所属子类」展示 */
        public String sub;
        public String major;

        public BigDecimal net() {
            return income.subtract(expense);
        }

        public BigDecimal gross() {
            return income.add(expense);
        }

        public int totalCount() {
            return incomeCount + expenseCount;
        }

        /** 是否「对手方缺失」：空名桶，或被判定为缺失写法（如「-」「未知」） */
        public boolean missing() {
            return name.isEmpty() || SUB_MISSING_PARTY.equals(sub);
        }

        /** 某子类的转出金额（无该子类返回 0） */
        public BigDecimal expenseOf(String subType) {
            CellStat cell = subCells.get(subType);
            return cell != null ? cell.expense : BigDecimal.ZERO;
        }

        /** 收款方口径转出：剔除「对手方缺失」「家庭保险」「信托理财」三个子类 */
        public BigDecimal receiverExpense() {
            BigDecimal sum = BigDecimal.ZERO;
            for (Map.Entry<String, CellStat> e : subCells.entrySet()) {
                String key = e.getKey();
                if (SUB_MISSING_PARTY.equals(key) || SUB_INSURANCE.equals(key)
                        || SUB_FINANCE.equals(key)) continue;
                sum = sum.add(e.getValue().expense);
            }
            return sum;
        }

        /** 收款方口径转出笔数：与 {@link #receiverExpense()} 同一批子类 */
        public int receiverCount() {
            int count = 0;
            for (Map.Entry<String, CellStat> e : subCells.entrySet()) {
                String key = e.getKey();
                if (SUB_MISSING_PARTY.equals(key) || SUB_INSURANCE.equals(key)
                        || SUB_FINANCE.equals(key)) continue;
                count += e.getValue().expenseCount;
            }
            return count;
        }
    }

    /** 分析层结果：六张卡 + 子类汇总 + 对手方概览，界面只读 */
    public static class Summary {
        /** 分析主体：界面据此判断结果是否属于当前人员 */
        public String person;
        public final List<MajorStat> majors = new ArrayList<>();
        public final List<SubStat> subs = new ArrayList<>();
        /** 年度 / 月度口径，供收支缺口台账直接取数 */
        public final List<PeriodStat> yearStats = new ArrayList<>();
        public final List<PeriodStat> monthStats = new ArrayList<>();
        /** 全部期间逐笔记录（与 yearStats/monthStats 共用同一批对象），供两级穿透 */
        public final List<PeriodRecord> periodRecords = new ArrayList<>();
        /** 全期（逐笔口径）：与年度合计一致，供台账汇总行直接取数 */
        public final PeriodStat allPeriod = new PeriodStat(0, 0);
        public BigDecimal totalAmount = BigDecimal.ZERO;
        /** 全部转入 / 转出（占比分母统一用 totalExpense） */
        public BigDecimal totalIncome = BigDecimal.ZERO;
        public BigDecimal totalExpense = BigDecimal.ZERO;

        public int counterpartyTotal;
        public int naturalCount;
        public int orgCount;
        public int channelCount;
        public int missingCount;

        /**
         * 大类 / 子类 → 该范围内出现过的对手方（姓名已归一）。
         * 界面按这张表筛选明细行，保证行数与概览条的对手方数逐一对齐，
         * 不在界面层重新判定或重新聚合。
         */
        public final Map<String, Set<String>> partiesByMajor = new LinkedHashMap<>();
        public final Map<String, Set<String>> partiesBySub = new LinkedHashMap<>();

        /** 某子类下的对手方姓名集合（无逐笔流水时为空） */
        public Set<String> partiesOfSub(String sub) {
            return partiesBySub.getOrDefault(sub, Collections.emptySet());
        }

        /** 某大类下的对手方姓名集合（无逐笔流水时为空） */
        public Set<String> partiesOfMajor(String major) {
            return partiesByMajor.getOrDefault(major, Collections.emptySet());
        }

        /**
         * 对手方金额汇总（全期）：键为姓名归一后的写法，空串是「对手方缺失」桶。
         * 转入/转出合计与六大类合计相等，是「按对手方汇总」的唯一来源。
         */
        public final Map<String, PartyStat> partyStats = new LinkedHashMap<>();
        /**
         * 对手方金额汇总（年度）：年份 → 姓名键 → 汇总。
         * 月度不单独保存（对手方上千时体积过大），需要月度时从 {@link #monthStats} 的逐笔记录按需还原。
         */
        public final Map<Integer, Map<String, PartyStat>> yearPartyStats = new TreeMap<>();

        /** 按名称取全期对手方汇总，未找到返回 null */
        public PartyStat party(String name) {
            return partyStats.get(nameKey(name));
        }

        /** 某年度的对手方汇总（空年份返回空表） */
        public Map<String, PartyStat> partyStatsOfYear(int year) {
            Map<String, PartyStat> map = yearPartyStats.get(year);
            return map != null ? map : Collections.emptyMap();
        }

        /** 本人账户互转（已配对对划 + 同名本人划转）：不进入分类，仅用于页签明示与原始流水对账 */
        public BigDecimal excludedOutflow = BigDecimal.ZERO;
        public int excludedOutflowCount;
        public BigDecimal excludedInflow = BigDecimal.ZERO;
        public int excludedInflowCount;

        public MajorStat get(String major) {
            for (MajorStat s : majors) if (s.major.equals(major)) return s;
            return null;
        }

        /** 大类净额（全期，逐笔口径）：转入 − 转出 */
        public BigDecimal netOf(String major) {
            return allPeriod.netOf(major);
        }

        /** 全期差额 = 六个大类净额相加（逐笔口径，与年度合计一致） */
        public BigDecimal netTotal() {
            return allPeriod.netTotal();
        }

        public SubStat getSub(String subType) {
            for (SubStat s : subs) if (s.subType.equals(subType)) return s;
            return null;
        }

        public PeriodStat yearStat(int year) {
            for (PeriodStat s : yearStats) if (s.year == year) return s;
            return null;
        }

        public PeriodStat monthStat(int year, int month) {
            for (PeriodStat s : monthStats) {
                if (s.year == year && s.month == month) return s;
            }
            return null;
        }
    }

    public static Summary analyze(List<Relationship> relationships) {
        return analyze(relationships, null, null);
    }

    /**
     * @param familyNames 家庭成员对手方姓名（沿用 FamilyFlowClassifier 的认定结果）；
     *                    命中的对手方并入资金往来的「家庭往来」子类，不再剔除，可为 null
     */
    public static Summary analyze(List<Relationship> relationships, Set<String> familyNames) {
        return analyze(relationships, familyNames, null);
    }

    /**
     * @param records 本人流水：给出时按同一套 name→子类规则逐笔归年/归月，
     *                产出 {@link Summary#yearStats}/{@link Summary#monthStats}，
     *                供收支缺口台账直接取数；为 null 时只做对手方汇总
     */
    public static Summary analyze(List<Relationship> relationships, Set<String> familyNames,
                                  List<TransactionRecord> records) {
        return analyze(relationships, familyNames, records, null);
    }

    /**
     * @param targetPerson 目标人员姓名：逐笔归期时用与关系汇总完全相同的「关联对手方」规则
     *                     （空对手方/信用卡还款兜底/自身划转跳过），保证期间合计 = 子类合计
     */
    public static Summary analyze(List<Relationship> relationships, Set<String> familyNames,
                                  List<TransactionRecord> records, String targetPerson) {
        return analyze(relationships, familyNames, records, targetPerson, null);
    }

    /**
     * @param transfers 本人账户互转结果：用于把「对划 / 同名本人划转」与「空对手方」区分开。
     *                  为 null 时暂无法区分，空对手方一律落「对手方缺失」
     */
    public static Summary analyze(List<Relationship> relationships, Set<String> familyNames,
                                  List<TransactionRecord> records, String targetPerson,
                                  InternalTransferAnalyzer.Result transfers) {
        return analyze(relationships, familyNames, records, targetPerson, transfers, null);
    }

    /**
     * @param manualSubsByFingerprint 手工分类覆盖表（{@link TransactionFingerprint} → 子类）：
     *                                逐笔分类时先按指纹命中，命中即用手工指定的子类，
     *                                大类随子类自动推导；后续大类/子类汇总、期间台账、
     *                                对手方汇总与导出都直接用这份结果，不再另算一遍。
     *                                为 null 时等同于无手工调整
     */
    public static Summary analyze(List<Relationship> relationships, Set<String> familyNames,
                                  List<TransactionRecord> records, String targetPerson,
                                  InternalTransferAnalyzer.Result transfers,
                                  Map<String, String> manualSubsByFingerprint) {
        Summary summary = new Summary();
        summary.person = targetPerson;
        Map<String, MajorStat> stats = new LinkedHashMap<>();
        for (String major : MAJOR_ORDER) {
            MajorStat st = new MajorStat(major);
            stats.put(major, st);
            summary.majors.add(st);
        }
        Map<String, SubStat> subStats = new LinkedHashMap<>();
        for (String sub : SUB_ORDER) {
            SubStat st = new SubStat(sub, majorOf(sub));
            subStats.put(sub, st);
            summary.subs.add(st);
        }
        Map<String, String> typeByName = new LinkedHashMap<>();
        Map<String, String> typeByKey = new LinkedHashMap<>();
        /** 对手方整体净额：机构类仍按对手方净额分流，避免逐笔拆分改变原有归类 */
        Map<String, BigDecimal> netByName = new LinkedHashMap<>();
        Map<String, BigDecimal> netByKey = new LinkedHashMap<>();
        /** 对手方累计转出：房产和车位、机动车按它定档（整组归入） */
        Map<String, BigDecimal> expenseByName = new LinkedHashMap<>();
        Map<String, BigDecimal> expenseByKey = new LinkedHashMap<>();
        // 有逐笔流水时，大类/子类金额与笔数一律按逐笔口径（金额门槛、转出方向只在这里成立）
        boolean perRecord = records != null && !records.isEmpty();
        if (relationships == null) {
            accumulatePeriods(summary, typeByName, typeByKey, netByName, netByKey,
                    expenseByName, expenseByKey, familyNames, records, targetPerson, transfers,
                    manualSubsByFingerprint);
            rebuildFromPeriods(summary);
            return summary;
        }

        for (Relationship rel : relationships) {
            if (rel == null) continue;
            String name = rel.getName() == null ? "" : rel.getName().trim();
            // 家庭往来只接受自然人：多源关系里可能混入单位名/企业名，企业不得按家庭往来归类
            boolean family = familyNames != null && familyNames.contains(name)
                    && EntityClassifier.isPerson(name);

            BigDecimal income = rel.getIncomeAmount() != null ? rel.getIncomeAmount() : BigDecimal.ZERO;
            BigDecimal expense = rel.getExpenseAmount() != null ? rel.getExpenseAmount() : BigDecimal.ZERO;
            BigDecimal net = income.subtract(expense);

            // 工资薪酬优先于家庭往来：工资对手方即使被误标进家庭名单（如单位为家庭成员），
            // 也应保留工资归类，避免整笔工资被吞进资金往来
            String relType = rel.getRelationshipType();
            String sub;
            if (SUB_SALARY.equals(relType)) sub = SUB_SALARY;
            else if (family) sub = SUB_FAMILY;
            else sub = subTypeOf(name, relType, net);
            String major = majorOf(sub);
            if (!name.isEmpty()) {
                String key = nameKey(name);
                typeByName.put(name, relType);
                typeByKey.put(key, relType);
                netByName.put(name, net);
                netByKey.put(key, net);
                BigDecimal exp = rel.getExpenseAmount() != null ? rel.getExpenseAmount() : BigDecimal.ZERO;
                expenseByName.put(name, exp);
                expenseByKey.put(key, exp);
            }

            String nature = natureOfSub(name, sub);
            summary.counterpartyTotal++;
            switch (nature) {
                case NATURE_NATURAL: summary.naturalCount++; break;
                case NATURE_CHANNEL: summary.channelCount++; break;
                case NATURE_MISSING: summary.missingCount++; break;
                default: summary.orgCount++; break;
            }

            BigDecimal amount = rel.getTotalAmount() != null ? rel.getTotalAmount() : income.add(expense);
            int txns = rel.getTransactionCount();

            if (!perRecord) {
                MajorStat st = stats.get(major);
                if (st != null) {
                    st.amount = st.amount.add(amount);
                    st.income = st.income.add(income);
                    st.expense = st.expense.add(expense);
                    st.net = st.net.add(net);
                    st.transactionCount += txns;
                    st.counterpartyCount++;
                    addNature(st, nature);
                }
                SubStat sst = subStats.get(sub);
                if (sst != null) {
                    sst.amount = sst.amount.add(amount);
                    sst.income = sst.income.add(income);
                    sst.expense = sst.expense.add(expense);
                    sst.net = sst.net.add(net);
                    sst.transactionCount += txns;
                    sst.counterpartyCount++;
                    addNature(sst, nature);
                }
                summary.totalAmount = summary.totalAmount.add(amount);
                summary.totalIncome = summary.totalIncome.add(income);
                summary.totalExpense = summary.totalExpense.add(expense);
            }
        }

        accumulatePeriods(summary, typeByName, typeByKey, netByName, netByKey,
                expenseByName, expenseByKey, familyNames, records, targetPerson, transfers,
                manualSubsByFingerprint);
        rebuildFromPeriods(summary);
        // 占比统一以「全部转出」为分母；收入类用转入做分子（它本来就是转入），其余用转出
        if (summary.totalExpense.signum() > 0) {
            for (MajorStat st : summary.majors) {
                BigDecimal numerator = MAJOR_INCOME.equals(st.major) ? st.income : st.expense;
                st.percent = numerator.multiply(BigDecimal.valueOf(100))
                        .divide(summary.totalExpense, 1, RoundingMode.HALF_UP);
            }
            for (SubStat st : summary.subs) {
                BigDecimal numerator = MAJOR_INCOME.equals(st.major) ? st.income : st.expense;
                st.percent = numerator.multiply(BigDecimal.valueOf(100))
                        .divide(summary.totalExpense, 1, RoundingMode.HALF_UP);
            }
        }
        return summary;
    }

    /**
     * 用已算好的逐笔归属就地重建分类结果（供手工分类调整后的即时刷新）：
     * 不重新判定子类、不计算去重键指纹、不重读流水，只把指定流水换到新子类，
     * 再用与完整分类相同的累计函数重算大类/子类/年度/月度/对手方汇总，口径保持一致。
     *
     * @param previous       当前这份分类结果（逐笔记录里已有各自的子类归属）
     * @param newSubByRecord 本次改判的流水 → 新子类；为 null/空时原样重建
     */
    public static Summary reclassifyRecords(Summary previous,
                                            Map<TransactionRecord, String> newSubByRecord) {
        if (previous == null || previous.periodRecords.isEmpty()) return previous;
        Map<TransactionRecord, String> changes = newSubByRecord != null
                ? newSubByRecord : Collections.emptyMap();

        Summary summary = new Summary();
        summary.person = previous.person;
        summary.excludedInflow = previous.excludedInflow;
        summary.excludedInflowCount = previous.excludedInflowCount;
        summary.excludedOutflow = previous.excludedOutflow;
        summary.excludedOutflowCount = previous.excludedOutflowCount;
        summary.counterpartyTotal = previous.counterpartyTotal;
        summary.naturalCount = previous.naturalCount;
        summary.orgCount = previous.orgCount;
        summary.channelCount = previous.channelCount;
        summary.missingCount = previous.missingCount;
        for (String major : MAJOR_ORDER) summary.majors.add(new MajorStat(major));
        for (String sub : SUB_ORDER) summary.subs.add(new SubStat(sub, majorOf(sub)));

        Map<Integer, PeriodStat> years = new TreeMap<>();
        Map<String, PeriodStat> months = new TreeMap<>();
        for (PeriodRecord old : previous.periodRecords) {
            if (old == null) continue;
            boolean changedHere = old.record != null && changes.containsKey(old.record);
            String sub = changedHere && isKnownSub(changes.get(old.record))
                    ? changes.get(old.record).trim() : old.sub;
            if (sub == null || sub.isEmpty()) sub = SUB_UNKNOWN;
            String major = majorOf(sub);
            String partyKey = old.partyKey != null ? old.partyKey : nameKey(old.counterparty);

            PeriodRecord record = new PeriodRecord();
            record.year = old.year;
            record.month = old.month;
            record.major = major;
            record.sub = sub;
            record.income = old.income;
            record.amount = old.amount;
            record.counterparty = old.counterparty;
            record.partyKey = partyKey;
            record.record = old.record;
            record.timeNature = old.timeNature;
            record.cash = old.cash;
            record.manual = old.manual || changedHere;

            accumulateParty(summary, old.year, old.counterparty, partyKey, sub, old.income, old.amount);
            PeriodStat yearStat = years.get(old.year);
            if (yearStat == null) {
                yearStat = new PeriodStat(old.year, 0);
                years.put(old.year, yearStat);
            }
            String monthKey = formatMonthKey(old.year, old.month);
            PeriodStat monthStat = months.get(monthKey);
            if (monthStat == null) {
                monthStat = new PeriodStat(old.year, old.month);
                months.put(monthKey, monthStat);
            }
            int ledgerBucket = GapBucketMapping.isLivingConsumption(sub) ? 1
                    : (SUB_FINANCE.equals(sub) ? 2 : (SUB_INSURANCE.equals(sub) ? 3 : 0));
            accumulatePeriod(yearStat, major, sub, old.income, old.amount, ledgerBucket);
            accumulatePeriod(monthStat, major, sub, old.income, old.amount, ledgerBucket);
            accumulatePeriod(summary.allPeriod, major, sub, old.income, old.amount, ledgerBucket);
            yearStat.records.add(record);
            monthStat.records.add(record);
            summary.allPeriod.records.add(record);
            summary.periodRecords.add(record);
        }
        summary.yearStats.addAll(years.values());
        summary.monthStats.addAll(months.values());
        finalizePartyStats(summary);
        rebuildFromPeriods(summary);
        // 占比统一以「全部转出」为分母；收入类用转入做分子（它本来就是转入），其余用转出
        if (summary.totalExpense.signum() > 0) {
            for (MajorStat st : summary.majors) {
                BigDecimal numerator = MAJOR_INCOME.equals(st.major) ? st.income : st.expense;
                st.percent = numerator.multiply(BigDecimal.valueOf(100))
                        .divide(summary.totalExpense, 1, RoundingMode.HALF_UP);
            }
            for (SubStat st : summary.subs) {
                BigDecimal numerator = MAJOR_INCOME.equals(st.major) ? st.income : st.expense;
                st.percent = numerator.multiply(BigDecimal.valueOf(100))
                        .divide(summary.totalExpense, 1, RoundingMode.HALF_UP);
            }
        }
        return summary;
    }

    /**
     * 用逐笔期间统计回填大类/子类汇总，保证六张卡、胶囊与台账逐年合计完全对得上。
     * 无逐笔流水时（records 为 null）保持关系汇总的原有口径。
     */
    private static void rebuildFromPeriods(Summary summary) {
        PeriodStat all = summary.allPeriod;
        if (all.records.isEmpty()) return;
        summary.totalIncome = BigDecimal.ZERO;
        summary.totalExpense = BigDecimal.ZERO;
        summary.totalAmount = BigDecimal.ZERO;
        for (MajorStat st : summary.majors) {
            CellStat cell = all.majorCells.get(st.major);
            st.income = cell != null ? cell.income : BigDecimal.ZERO;
            st.expense = cell != null ? cell.expense : BigDecimal.ZERO;
            st.net = st.income.subtract(st.expense);
            st.amount = st.income.add(st.expense);
            st.transactionCount = cell != null ? cell.count : 0;
            st.counterpartyCount = 0;
            st.percent = BigDecimal.ZERO;
            summary.totalIncome = summary.totalIncome.add(st.income);
            summary.totalExpense = summary.totalExpense.add(st.expense);
            summary.totalAmount = summary.totalAmount.add(st.amount);
        }
        Map<String, Set<String>> partiesBySub = new LinkedHashMap<>();
        Map<String, Set<String>> partiesByMajor = new LinkedHashMap<>();
        Map<String, String> natureByName = new HashMap<>();
        for (PeriodRecord r : all.records) {
            // 姓名归一后再去重：界面明细行也按同一归一规则匹配，行数才能与这里的计数一致
            String party = r.partyKey != null ? r.partyKey : nameKey(r.counterparty);
            partiesBySub.computeIfAbsent(r.sub, k -> new HashSet<>()).add(party);
            partiesByMajor.computeIfAbsent(r.major, k -> new HashSet<>()).add(party);
            natureByName.putIfAbsent(party, natureOfSub(r.sub));
        }
        summary.partiesBySub.clear();
        summary.partiesByMajor.clear();
        for (Map.Entry<String, Set<String>> e : partiesBySub.entrySet()) {
            summary.partiesBySub.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
        }
        for (Map.Entry<String, Set<String>> e : partiesByMajor.entrySet()) {
            summary.partiesByMajor.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
        }
        for (SubStat st : summary.subs) {
            CellStat cell = all.subCells.get(st.subType);
            st.income = cell != null ? cell.income : BigDecimal.ZERO;
            st.expense = cell != null ? cell.expense : BigDecimal.ZERO;
            st.net = st.income.subtract(st.expense);
            st.amount = st.income.add(st.expense);
            st.transactionCount = cell != null ? cell.count : 0;
            Set<String> parties = partiesBySub.get(st.subType);
            st.counterpartyCount = parties != null ? parties.size() : 0;
            st.percent = BigDecimal.ZERO;
            st.naturalCount = 0;
            st.orgCount = 0;
            st.channelCount = 0;
            st.missingCount = 0;
            if (parties != null) {
                String nature = natureOfSub(st.subType);
                for (int i = 0; i < parties.size(); i++) addNature(st, nature);
            }
        }
        // 大类对手方数：该大类下所有子类对手方并集（性质按对手方去重后归类）
        for (MajorStat st : summary.majors) {
            Set<String> parties = partiesByMajor.get(st.major);
            st.counterpartyCount = parties != null ? parties.size() : 0;
            st.naturalCount = 0;
            st.orgCount = 0;
            st.channelCount = 0;
            st.missingCount = 0;
            if (parties != null) {
                for (String party : parties) addNature(st, natureByName.getOrDefault(party, NATURE_ORG));
            }
        }
    }

    private static void addNature(MajorStat st, String nature) {
        switch (nature) {
            case NATURE_NATURAL: st.naturalCount++; break;
            case NATURE_CHANNEL: st.channelCount++; break;
            case NATURE_MISSING: st.missingCount++; break;
            default: st.orgCount++; break;
        }
    }

    private static void addNature(SubStat st, String nature) {
        switch (nature) {
            case NATURE_NATURAL: st.naturalCount++; break;
            case NATURE_CHANNEL: st.channelCount++; break;
            case NATURE_MISSING: st.missingCount++; break;
            default: st.orgCount++; break;
        }
    }

    /**
     * 逐笔归年/归月：对手方走与卡片完全相同的 name→子类映射，
     * 六个大类全部累计（转入/转出/笔数），并保留逐笔记录供界面两级穿透。
     */
    private static void accumulatePeriods(Summary summary,
                                          Map<String, String> typeByName,
                                          Map<String, String> typeByKey,
                                          Map<String, BigDecimal> netByName,
                                          Map<String, BigDecimal> netByKey,
                                          Map<String, BigDecimal> expenseByName,
                                          Map<String, BigDecimal> expenseByKey,
                                          Set<String> familyNames,
                                          List<TransactionRecord> records,
                                          String targetPerson,
                                          InternalTransferAnalyzer.Result transfers,
                                          Map<String, String> manualSubsByFingerprint) {
        if (records == null || records.isEmpty()) return;
        Map<Integer, PeriodStat> years = new TreeMap<>();
        Map<String, PeriodStat> months = new TreeMap<>();
        for (TransactionRecord r : records) {
            if (r == null || r.time == null) continue;
            // 冲正口径：金额保留原始符号（借贷方向不变，负数为冲正，反向冲减同方向合计）。
            // amountAbs 只用于“零/空金额”校验，不再抹平符号参与累加。
            BigDecimal absAmount = r.amountAbs != null ? r.amountAbs
                    : (r.amount != null ? r.amount.abs() : BigDecimal.ZERO);
            if (absAmount.signum() <= 0) continue;
            BigDecimal amount = r.amount != null ? r.amount : absAmount;
            boolean income = TransactionClassifier.isInflow(r);
            boolean expense = TransactionClassifier.isOutflow(r);
            if (!income && !expense) continue;
            // 现金判定只做一次：子类归属与时间性质统计共用
            boolean cashRecord = isCashRecord(r);

            // 与关系汇总共用同一套关联对手方解析：信用卡还款/商户补全、自身划转跳过
            String name = targetPerson != null
                    ? RelationshipAnalyzer.resolveRelatedParty(r.name, r.counterparty,
                            r.debitCredit, r.summary, r.remark, r.merchant, targetPerson)
                    : TextNormalizer.normalize(r.counterparty);
            // 占位符（"-"、"\\N"、"/"、"未知"等）统一折成空对手方：
            // 一是与空串合并成同一个「对手方缺失」桶，二是让它走空对手方路径（现金、工资、消费）
            if (name != null && isMissingName(name)) name = "";
            // 本人账户互转（已配对对划 / 同名本人划转）不进分类，单独记账供页签明示。
            // 必须先于空/有名字分支：银行常把对手方写成「本人姓名 + ADD.地址」，
            // 这类转出腿有名字，若只在空对手方分支里判，同一笔对划会被名字判定兜成日常消费
            if (isOwnTransfer(r, income, targetPerson, transfers)) {
                if (income) {
                    summary.excludedInflow = summary.excludedInflow.add(amount);
                    summary.excludedInflowCount++;
                } else {
                    summary.excludedOutflow = summary.excludedOutflow.add(amount);
                    summary.excludedOutflowCount++;
                }
                continue;
            }
            String partyKey = nameKey(name);
            String sub;
            if (name == null || name.isEmpty()) {
                // 占位符（"-"、"\\N" 等）归一后也是空串，必须与空对手方走同一条路径，
                // 否则会进有名字分支、被 isMissingName 直接判成「对手方缺失」，现金判定失效
                // 空对手方先按摘要/备注/交易类型/商户的文本关键词定性（工资、利息、租金、经营收入等），
                // 文本都认不出时才落「对手方缺失」，避免年终奖、批量代发、结息被空对手方吞掉。
                sub = incomeSubTypeOfEmptyCounterparty(r, income);
                // 空对手方的保险/理财仍按业务性质归入对应子类，避免与概览的保险、理财块重复计算
                if (sub == null && transfers != null) {
                    if (income && transfers.insuranceInflowSet().contains(r)) sub = SUB_INSURANCE;
                    else if (!income && transfers.insuranceOutflowSet().contains(r)) sub = SUB_INSURANCE;
                    else if (income && transfers.wealthInflowSet().contains(r)) sub = SUB_FINANCE;
                    else if (!income && transfers.wealthOutflowSet().contains(r)) sub = SUB_FINANCE;
                }
                // 现金存取：空对手方的存现/取现不再落「对手方缺失」
                if (sub == null && cashRecord) sub = SUB_CASH;
                // 结汇/售汇/购汇等兑换文本、对手方列为空但本方开户行是银行：归资金往来的外汇兑换，
                // 不再落「对手方缺失」；「零售汇款」等普通汇款由排除词挡掉
                if (sub == null && isEmptyCounterpartyForeignExchange(r)) sub = SUB_FX;
                // 空对手方接上既有消费判定：摘要/备注/交易类型/商户任一命中现有词表即落对应消费子类；
                // 房产/机动车按单笔金额套阈值（整组只有一个空对手方，累计转出必然超阈值，不能用累计口径）
                if (sub == null) sub = consumeSubTypeOfEmptyCounterparty(r, !income);
                // 空对手方的贷款文本同样还原用途（如摘要「收回贷款本息」「个贷还款」）：
                // 复用有名分支的贷种判定，认不出具体贷种落「贷款还款（用途不明）」，不兜进对手方缺失
                if (sub == null) sub = loanSubTypeOfEmptyCounterparty(r);
                // 其余空对手方一律落「对手方缺失」，保证原始流水全覆盖
                if (sub == null) sub = SUB_MISSING_PARTY;
            } else {
                String relType = typeByName.get(name);
                if (relType == null) relType = typeByKey.get(partyKey);
                BigDecimal cpNet = netByName.get(name);
                if (cpNet == null) cpNet = netByKey.get(partyKey);
                BigDecimal cpOut = expenseByName.get(name);
                if (cpOut == null) cpOut = expenseByKey.get(partyKey);
                // 房产和车位、机动车按对手方累计转出定档；机构分流仍看对手方整体净额
                // 外汇兑换在名字判定之前拦一道：文本口径为主，还要求对手方是银行或本人账户，
                // 单看币种不算，保证外币账户的工资/消费/理财不受影响
                String loanText = loanTextOf(r);
                if (isForeignExchangeRecord(r, name, targetPerson, loanText)) {
                    sub = SUB_FX;
                } else if (SUB_SALARY.equals(relType) || (income && isSalaryTextRecord(r))) {
                    // 工资薪酬优先于家庭往来：对手方即使被误标进家庭名单（如单位为家庭成员），
                    // 关系类型已判工资或本笔文本写明工资时，仍归工资薪酬；
                    // 逐笔薪资文本兜底也覆盖「XX银行股份有限公司」这类机构名，
                    // 与空对手方分支共用同一词表与排除规则
                    sub = SUB_SALARY;
                } else if (familyNames != null && familyNames.contains(name)
                        && EntityClassifier.isPerson(name)) {
                    // 家庭往来只接受自然人，企业/单位名不得进入家庭往来判断
                    sub = SUB_FAMILY;
                } else {
                    sub = subTypeOf(name, relType, !income, cpNet, cpOut,
                            InternalTransferAnalyzer.isInsuranceCounterparty(r),
                            isCreditCardRepayRecord(r),
                            cashRecord,
                            loanText);
                }
            }
            // 手工分类覆盖表优先：按去重键指纹命中即用手工子类，大类随后由子类推导。
            // 命中后不再走任何自动判定，保证汇总/筛选/结余/导出只消费这一份分类结果。
            boolean manual = false;
            if (manualSubsByFingerprint != null && !manualSubsByFingerprint.isEmpty()) {
                String manualSub = manualSubsByFingerprint.get(TransactionFingerprint.of(r));
                if (manualSub != null && isKnownSub(manualSub)) {
                    sub = manualSub.trim();
                    manual = true;
                }
            }
            String major = majorOf(sub);

            int year = r.time.getYear();
            int month = r.time.getMonthValue();
            // 对手方金额汇总：与子类累计同一批记录，空对手方归「对手方缺失」桶
            accumulateParty(summary, year, name, partyKey, sub, income, amount);
            PeriodStat yearStat = years.get(year);
            if (yearStat == null) {
                yearStat = new PeriodStat(year, 0);
                years.put(year, yearStat);
            }
            String monthKey = formatMonthKey(year, month);
            PeriodStat monthStat = months.get(monthKey);
            if (monthStat == null) {
                monthStat = new PeriodStat(year, month);
                months.put(monthKey, monthStat);
            }
            int ledgerBucket = GapBucketMapping.isLivingConsumption(sub) ? 1
                    : (SUB_FINANCE.equals(sub) ? 2 : (SUB_INSURANCE.equals(sub) ? 3 : 0));
            accumulatePeriod(yearStat, major, sub, income, amount, ledgerBucket);
            accumulatePeriod(monthStat, major, sub, income, amount, ledgerBucket);
            accumulatePeriod(summary.allPeriod, major, sub, income, amount, ledgerBucket);

            PeriodRecord record = new PeriodRecord();
            record.year = year;
            record.month = month;
            record.major = major;
            record.sub = sub;
            record.income = income;
            record.amount = amount;
            record.counterparty = name != null ? name : "";
            record.partyKey = partyKey;
            record.record = r;
            // 时间性质、现金标记与手工调整标记在分析阶段一次性算好，界面只读
            record.timeNature = HolidayCalendar.classify(r.time.toLocalDate());
            record.cash = cashRecord;
            record.manual = manual;
            yearStat.records.add(record);
            monthStat.records.add(record);
            summary.allPeriod.records.add(record);
            summary.periodRecords.add(record);
        }
        summary.yearStats.addAll(years.values());
        summary.monthStats.addAll(months.values());
        finalizePartyStats(summary);
    }

    /** 对手方按姓名累加转入/转出/笔数，同时累计全期与年度两个层级（不存月度） */
    private static void accumulateParty(Summary summary, int year, String name, String key, String sub,
                                        boolean income, BigDecimal amount) {
        PartyStat all = summary.partyStats.get(key);
        if (all == null) {
            all = newParty(key, name);
            summary.partyStats.put(key, all);
        }
        Map<String, PartyStat> yearMap = summary.yearPartyStats.get(year);
        if (yearMap == null) {
            yearMap = new LinkedHashMap<>();
            summary.yearPartyStats.put(year, yearMap);
        }
        PartyStat yearly = yearMap.get(key);
        if (yearly == null) {
            yearly = newParty(key, name);
            yearMap.put(key, yearly);
        }
        addPartyRecord(all, sub, income, amount);
        addPartyRecord(yearly, sub, income, amount);
    }

    private static PartyStat newParty(String key, String name) {
        PartyStat party = new PartyStat();
        party.name = key;
        party.displayName = key.isEmpty() ? SUB_MISSING_PARTY : (name == null ? "" : name.trim());
        return party;
    }

    private static void addPartyRecord(PartyStat party, String sub, boolean income, BigDecimal amount) {
        CellStat cell = party.subCells.get(sub);
        if (cell == null) {
            cell = new CellStat();
            party.subCells.put(sub, cell);
        }
        if (income) {
            party.income = party.income.add(amount);
            party.incomeCount++;
            cell.income = cell.income.add(amount);
            cell.incomeCount++;
        } else {
            party.expense = party.expense.add(amount);
            party.expenseCount++;
            cell.expense = cell.expense.add(amount);
            cell.expenseCount++;
        }
        cell.count++;
    }

    /** 回填每个对手方的主导子类/大类，供「所属子类」展示；金额筛选仍走 subCells */
    private static void finalizePartyStats(Summary summary) {
        for (PartyStat party : summary.partyStats.values()) assignDominantSub(party);
        for (Map<String, PartyStat> yearMap : summary.yearPartyStats.values()) {
            for (PartyStat party : yearMap.values()) assignDominantSub(party);
        }
    }

    private static void assignDominantSub(PartyStat party) {
        String bestSub = party.name.isEmpty() ? SUB_MISSING_PARTY : SUB_UNKNOWN;
        BigDecimal best = new BigDecimal("-1");
        for (Map.Entry<String, CellStat> e : party.subCells.entrySet()) {
            CellStat cell = e.getValue();
            BigDecimal gross = cell.income.add(cell.expense);
            if (gross.compareTo(best) > 0) {
                best = gross;
                bestSub = e.getKey();
            }
        }
        party.sub = bestSub;
        party.major = majorOf(bestSub);
    }

    /**
     * 本人账户互转：已配对对划（与收支缺口同一份配对结果）或对手方就是本人姓名。
     * 这类流水不进入分类，金额单独记在 Summary 上供页签明示。
     */
    private static boolean isOwnTransfer(TransactionRecord r, boolean income, String targetPerson,
                                         InternalTransferAnalyzer.Result transfers) {
        // 贷款还款例外：贷款文本（含交易类型列的「贷款本息」）优先于对划/同名判定，放行到正常分类
        if (containsAnyNormalized(loanTextOf(r), OWN_TRANSFER_LOAN_WORDS)) return false;
        if (transfers != null && (income
                ? transfers.internalInflowSet().contains(r)
                : transfers.internalOutflowSet().contains(r))) {
            return true;
        }
        if (targetPerson == null) return false;
        String cp = r.counterpartyClean != null ? r.counterpartyClean.trim()
                : (r.counterparty != null ? r.counterparty.trim() : "");
        // 同名比对与关联人解析共用同一口径：去空白，并忽略银行拼上的「ADD.地址」后缀
        return !cp.isEmpty() && RelationshipAnalyzer.isSamePersonName(cp, targetPerson);
    }

    private static void accumulatePeriod(PeriodStat stat, String major, String sub,
                                         boolean income, BigDecimal amount, int ledgerBucket) {
        CellStat majorCell = stat.majorCells.get(major);
        if (majorCell == null) {
            majorCell = new CellStat();
            stat.majorCells.put(major, majorCell);
        }
        CellStat subCell = stat.subCells.get(sub);
        if (subCell == null) {
            subCell = new CellStat();
            stat.subCells.put(sub, subCell);
        }
        if (income) {
            majorCell.income = majorCell.income.add(amount);
            subCell.income = subCell.income.add(amount);
            majorCell.incomeCount++;
            subCell.incomeCount++;
        } else {
            majorCell.expense = majorCell.expense.add(amount);
            subCell.expense = subCell.expense.add(amount);
            majorCell.expenseCount++;
            subCell.expenseCount++;
        }
        majorCell.count++;
        subCell.count++;

        // 台账口径字段：只把生活消费子类转出计入 consumeExpense，房产和车位/机动车属资产购置，单列排除
        if (ledgerBucket == 1) {
            // 生活消费只取转出；退款等转入不冲减消费
            if (income) return;
            stat.consumeExpense = stat.consumeExpense.add(amount);
            stat.consumeBySub.merge(sub, amount, BigDecimal::add);
        } else if (ledgerBucket == 2) {
            if (income) stat.financeIncome = stat.financeIncome.add(amount);
            else stat.financeExpense = stat.financeExpense.add(amount);
        } else if (ledgerBucket == 3) {
            // 保险与理财同一条链路：期间转入/转出由逐笔分类直接累加，不另算一套
            if (income) stat.insuranceIncome = stat.insuranceIncome.add(amount);
            else stat.insuranceExpense = stat.insuranceExpense.add(amount);
        }
    }

    /** 姓名比对键：与界面一致，去掉普通空格、全角空格与零宽字符 */
    private static String nameKey(String name) {
        return name == null ? "" : NAME_KEY_PATTERN.matcher(name).replaceAll("");
    }

    /** 月度键：与 String.format("%d-%02d", year, month) 等价的快速实现 */
    private static String formatMonthKey(int year, int month) {
        return month < 10 ? year + "-0" + month : year + "-" + month;
    }

    /** 子类 → 大类；未知类型归「待核实」，保证新增子类不会掉出六张卡 */
    public static String majorOf(String subType) {
        String key = subType == null ? "" : subType.trim();
        String major = SUB_TO_MAJOR.get(key);
        return major != null ? major : MAJOR_PENDING;
    }

    /** 当前大类下有哪些子类（用于胶囊行） */
    public static String[] subTypesOf(String major) {
        List<String> list = new ArrayList<>();
        for (String sub : SUB_ORDER) {
            if (majorOf(sub).equals(major)) list.add(sub);
        }
        return list.toArray(new String[0]);
    }

    /** 是否为已登记的 32 个子类之一：界面渲染胶囊/列值前用它挡掉旧版本残留或脏值 */
    public static boolean isKnownSub(String subType) {
        return subType != null && SUB_TO_MAJOR.containsKey(subType.trim());
    }

    /**
     * 核心判定：对手方名称 + 分析器关系类型 → 子类（不带金额，房产/机动车不成立）。
     * 逐笔属性（保险/现金/信用卡还款）在下面的重载里传入，这里只能按名字判。
     * 顺序：缺失 → 工资 → 保险 → 现金存取 → 信用卡还款 → 清算户
     * → 通道 → 内部户 → 消费 → 证券 → 贷款 → 理财 → 称谓人名 → 店铺/机构 → 自然人 → 待核实。
     */
    public static String subTypeOf(String name, String relationshipType) {
        return subTypeOf(name, relationshipType, false, null, null);
    }

    /**
     * 对手方级判定：拿不到逐笔方向/金额时，用整体净额近似（净流出视为转出）。
     */
    public static String subTypeOf(String name, String relationshipType, BigDecimal net) {
        boolean outflow = net != null && net.signum() < 0;
        BigDecimal counterpartyOutflow = net != null && net.signum() < 0 ? net.abs() : BigDecimal.ZERO;
        return subTypeOf(name, relationshipType, outflow, net, counterpartyOutflow);
    }

    /**
     * 核心判定：房产和车位、机动车按对手方累计转出金额定档，整组（转出记录）归入。
     *
     * @param outflow 本笔是否转出；房产和车位、机动车只认转出方向
     * @param counterpartyNet     对手方整体净额；机构类只在本笔出账时用它分流（转入直接留机构往来）
     * @param counterpartyOutflow 对手方累计转出金额；null 表示未知，房产/机动车不成立
     */
    public static String subTypeOf(String name, String relationshipType, boolean outflow,
                                   BigDecimal counterpartyNet, BigDecimal counterpartyOutflow) {
        return subTypeOf(name, relationshipType, outflow, counterpartyNet, counterpartyOutflow, false);
    }

    /**
     * 逐笔判定入口：保险四字段（对手方/备注/交易类型/商户名称）由调用方判定后传入，
     * 保证「家庭保险」子类与全案保险判定同一份规则，下游不再各算一套。
     */
    static String subTypeOf(String name, String relationshipType, boolean outflow,
                            BigDecimal counterpartyNet, BigDecimal counterpartyOutflow,
                            boolean insuranceRecord) {
        return subTypeOf(name, relationshipType, outflow, counterpartyNet, counterpartyOutflow,
                insuranceRecord, false);
    }

    /**
     * 逐笔判定入口：保险四字段（对手方/备注/交易类型/商户名称）与信用卡还款四字段
     * 都由调用方判定后传入，保证与全案口径一致。
     *
     * @param creditCardRepayRecord 本笔备注/摘要/交易类型/商户命中信用卡还款词且为转出
     */
    static String subTypeOf(String name, String relationshipType, boolean outflow,
                            BigDecimal counterpartyNet, BigDecimal counterpartyOutflow,
                            boolean insuranceRecord, boolean creditCardRepayRecord) {
        return subTypeOf(name, relationshipType, outflow, counterpartyNet, counterpartyOutflow,
                insuranceRecord, creditCardRepayRecord, false);
    }

    /**
     * 逐笔判定入口：保险四字段（对手方/备注/交易类型/商户名称）、信用卡还款四字段、
     * 现金存取标志都由调用方判定后传入，保证与全案口径一致。
     *
     * @param creditCardRepayRecord 本笔备注/摘要/交易类型/商户命中信用卡还款词且为转出
     * @param cashRecord            本笔为现金存取（复用异常交易检测的判定，不限金额）
     */
    static String subTypeOf(String name, String relationshipType, boolean outflow,
                            BigDecimal counterpartyNet, BigDecimal counterpartyOutflow,
                            boolean insuranceRecord, boolean creditCardRepayRecord,
                            boolean cashRecord) {
        return subTypeOf(name, relationshipType, outflow, counterpartyNet, counterpartyOutflow,
                insuranceRecord, creditCardRepayRecord, cashRecord, null);
    }

    /**
     * 逐笔判定入口（带贷款用途文本）：贷款类内部再按用途拆成
     * 信用卡还款 → 房贷按揭 → 车贷 → 经营贷 → 消费贷 → 贷款还款（用途不明）。
     *
     * @param loanText 本笔备注/摘要/交易类型/商户拼接文本：用于识别贷款用途，也用于名字认不出消费子类时还原交通出行
     */
    static String subTypeOf(String name, String relationshipType, boolean outflow,
                            BigDecimal counterpartyNet, BigDecimal counterpartyOutflow,
                            boolean insuranceRecord, boolean creditCardRepayRecord,
                            boolean cashRecord, String loanText) {
        String n = TextNormalizer.normalize(name);
        if (isMissingName(n)) return SUB_MISSING_PARTY;
        // 工资最高优先：直接复用 SalaryDetector 的结论
        if (SUB_SALARY.equals(relationshipType)) return SUB_SALARY;
        // 保险四字段优先于通道/专户/消费：经支付宝、银联代扣的保费也必须落「家庭保险」；
        // 姓名侧复用 InternalTransferAnalyzer 的唯一保险判定（含保险后缀与银行/证券排除词）
        if (insuranceRecord || InternalTransferAnalyzer.isInsuranceCounterparty(n)) return SUB_INSURANCE;
        // 现金存取：存现/取现不区分对手方是否有名字，统一落「现金存取」
        if (cashRecord) return SUB_CASH;
        // 信用卡还款逐笔优先于通道/内部户：备注写明预约还款/约定扣款的转出落「信用卡还款」
        if (creditCardRepayRecord) return SUB_CREDIT_CARD_REPAY;
        // 存管/证券清算户：待清算存管业务资金户、待清算证券系统美元户等落证券基金
        if (isSecuritiesClearingAccount(n)) return SUB_SECURITIES;
        // 信用卡清算/款项户：备注缺失时按名字兜底落「信用卡还款」（如信用卡存放清算款项户）
        if (isCreditCardClearingAccount(n)) return SUB_CREDIT_CARD_REPAY;
        // 利息/租金/经营收入/贷款利息：先按业务文本认，避免被机构净额、账户类或贷款用途吞掉
        String incomeText = loanText == null ? "" : loanText;
        if (!outflow && isInterestIncomeText(incomeText)) return SUB_INTEREST_INCOME;
        if (!outflow && isRentIncomeText(incomeText)) return SUB_RENT_INCOME;
        if (!outflow && isOperatingIncomeText(incomeText)) return SUB_OPERATING_INCOME;
        if (outflow && isLoanInterestText(incomeText)) return SUB_LOAN_INTEREST;
        // 贷款用途还原：对手方常是银行或支付平台，名字不含「按揭/车贷/贷款」等字样，
        // 只靠名字会漏到账户类，故按备注/摘要/交易类型/商户还原贷种；认不出落「贷款还款（用途不明）」
        String loanTextSub = loanTextSub(n, loanText);
        if (loanTextSub != null) return loanTextSub;
        // 通道优先于专户；先做用途还原（用途优先、通道兜底），认不出再按对手方整体方向分流：
        // 该对手方只有转出、没有任何转入 → 整组落「第三方支付」（消费类）；
        // 只要有一笔转入（备付金回流、通道提现）→ 整组留「支付通道（用途不明）」（资金往来）
        if (isPaymentChannel(n)) {
            String purpose = channelPurposeSub(n, loanText);
            if (purpose != null) return purpose;
            return onlyOutflowCounterparty(counterpartyNet, counterpartyOutflow)
                    ? SUB_CHANNEL : SUB_CHANNEL_INBOUND;
        }
        // 个贷系统平账专户一类：银行个贷条线的平账科目，整组归贷款类（用途不明），不落内部户
        if (isLoanBalancingAccount(n)) return SUB_LOAN;
        if (isBankInternalAccount(n)) return pendingSubType(n);

        // 车贷金融/租赁机构：先于消费子类与机构净额分流，避免被兜底成日常消费
        if (isCarFinance(name)) return SUB_CAR_LOAN;

        String consume = consumeSubType(n, outflow, counterpartyOutflow);
        if (consume != null) return consume;

        // 出行线索常只写在商户/备注里：对手方是平台公司（如「高德信息技术有限公司」+ 商户「支付宝-高德打车」），
        // 名字侧认不出任何消费子类时，按同一份四字段文本还原「交通出行」，避免被机构净额分流兜成日常消费
        if (loanText != null && containsAny(loanText, TRANSPORT_WORDS)) return SUB_TRANSPORT;

        // 银行货基与内部记账科目、协会会费：不归证券，强制落账户类
        if (containsAny(n, SECURITIES_BANK_WORDS) || n.contains("协会")) return SUB_ACCOUNT;
        if (containsAny(n, SECURITIES_WORDS)
                && !containsAny(n, SECURITIES_EXCLUDE_WORDS)) return SUB_SECURITIES;
        if (containsAny(n, LOAN_WORDS)) return loanPurposeSub(n, loanText);
        // 理财产品本体名必须先于店铺/机构分流，避免带年份/地区的产品名被判成机构往来
        if (containsAny(n, WEALTH_PRODUCT_WORDS) || containsAny(n, FINANCE_WORDS)) return SUB_FINANCE;
        if (isTitledPerson(n)) return SUB_NATURAL;
        if (isShop(n)) return orgSubType(counterpartyNet, outflow);
        if (isPinyinPerson(n)) return SUB_NATURAL;
        // 纯银行机构名不落日常消费（防机构净额分流把银行兜进消费），归账户类
        if (isPureBankInstitution(n)) return SUB_ACCOUNT;
        if (looksLikeOrganization(n)) return orgSubType(counterpartyNet, outflow);
        if (isNaturalName(n)) return SUB_NATURAL;
        return SUB_UNKNOWN;
    }

    /**
     * 贷款用途判定：信用卡 → 房贷按揭 → 车贷 → 经营贷 → 消费贷 → 用途不明。
     * 只按文本判定，不用「每月固定日、金额稳定」等规律猜测；判不出的一律进兜底。
     */
    /**
     * 按文本还原贷种（有对手方分支用）：备注/摘要/交易类型/商户命中贷款语境词即认，
     * 贷种交给与空对手方分支同一个 {@link #loanPurposeSub}，认不出落「贷款还款（用途不明）」。
     * 文本命中消费词时让位给消费（避免「分期购物」「信用卡消费」被贷款词抢走）。
     */
    private static String loanTextSub(String name, String text) {
        if (text == null || text.isEmpty()) return null;
        if (consumptionPurposeOf(text) != null) return null;
        boolean loanText = containsAny(text, MORTGAGE_WORDS)
                || containsAny(text, CAR_LOAN_WORDS)
                || containsAny(text, BUSINESS_LOAN_WORDS)
                || containsAny(text, CONSUMER_LOAN_WORDS)
                || containsAny(text, CREDIT_CARD_REPAY_WORDS)
                || text.contains("贷款") || text.contains("放款")
                || text.contains("还款") || text.contains("还本");
        return loanText ? loanPurposeSub(name, text) : null;
    }

    /** 空对手方的收入类文本判定：只认转入，避免把支出文本吸进收入类 */
    private static String incomeSubTypeOfEmptyCounterparty(TransactionRecord r, boolean income) {
        if (!income || r == null) return null;
        if (isSalaryTextRecord(r)) return SUB_SALARY;
        String text = loanTextOf(r);
        if (isInterestIncomeText(text)) return SUB_INTEREST_INCOME;
        if (isRentIncomeText(text)) return SUB_RENT_INCOME;
        if (isOperatingIncomeText(text)) return SUB_OPERATING_INCOME;
        return null;
    }

    static boolean isInterestIncomeText(String text) {
        if (text == null || text.isEmpty()) return false;
        if (containsAny(text, INTEREST_INCOME_EXCLUDE_WORDS)) return false;
        return containsAny(text, INTEREST_INCOME_WORDS);
    }

    static boolean isRentIncomeText(String text) {
        if (text == null || text.isEmpty()) return false;
        if (containsAny(text, RENT_INCOME_EXCLUDE_WORDS)) return false;
        return containsAny(text, RENT_INCOME_WORDS);
    }

    static boolean isOperatingIncomeText(String text) {
        if (text == null || text.isEmpty()) return false;
        if (containsAny(text, OPERATING_INCOME_EXCLUDE_WORDS)) return false;
        return containsAny(text, OPERATING_INCOME_WORDS);
    }

    static boolean isLoanInterestText(String text) {
        if (text == null || text.isEmpty()) return false;
        if (containsAny(text, LOAN_INTEREST_WORDS)) return true;
        // 裸「利息」只有在贷款/还款语境下才算贷款利息；普通往来里的「利息」不抢
        return text.contains("利息") && containsAny(text,
                new String[]{"贷款", "还款", "按揭", "房贷", "车贷", "信用卡"});
    }

    private static String loanPurposeSub(String name, String loanText) {        String text = (loanText == null ? "" : loanText);
        if (containsAny(name, CREDIT_CARD_NAME_WORDS) || containsAny(text, CREDIT_CARD_NAME_WORDS)
                || containsAny(text, CREDIT_CARD_REPAY_WORDS)) return SUB_CREDIT_CARD_REPAY;
        if (containsAny(name, MORTGAGE_WORDS) || containsAny(text, MORTGAGE_WORDS)) return SUB_MORTGAGE;
        if (containsAny(name, CAR_LOAN_WORDS) || containsAny(text, CAR_LOAN_WORDS)) return SUB_CAR_LOAN;
        if (containsAny(name, BUSINESS_LOAN_WORDS) || containsAny(text, BUSINESS_LOAN_WORDS)) return SUB_BUSINESS_LOAN;
        if (containsAny(name, CONSUMER_LOAN_WORDS) || containsAny(text, CONSUMER_LOAN_WORDS)) return SUB_CONSUMER_LOAN;
        return SUB_LOAN;
    }

    /**
     * 对手方级方向判定：该对手方是否「只有转出、没有任何转入」。
     * <p>
     * net = 转入 − 转出，故 net + 累计转出 = 累计转入；≤0 说明一笔转入都没有。
     * 累计转出未知（部分旧入口只给净额）时不下结论，按「有转入」保守处理，整组留在原处。
     */
    private static boolean onlyOutflowCounterparty(BigDecimal counterpartyNet, BigDecimal counterpartyOutflow) {
        if (counterpartyNet == null || counterpartyOutflow == null) return false;
        return counterpartyNet.add(counterpartyOutflow).signum() <= 0;
    }

    /**
     * 支付通道内的用途还原（用途优先、通道兜底）：用通道名（常带商户后缀）+ 备注/摘要/交易类型/商户
     * 识别用途，命中即归对应子类；认不出的返回 null，由调用方按对手方整体方向落「第三方支付」或
     * 「支付通道（用途不明）」。
     * <p>
     * 刻意不对通道名做 2–4 字中文正则剥离猜人名：宁可留用途不明，也不把「中国银联」「万柳店」
     * 之类误判成自然人。
     */
    private static String channelPurposeSub(String name, String recordText) {
        String t = name + "|" + (recordText == null ? "" : recordText);
        // 必须写明预约还款/约定扣款等完整词才归信用卡还款；只有裸「还款」的留贷款用途不明
        if (containsAny(t, CREDIT_CARD_REPAY_WORDS)) return SUB_CREDIT_CARD_REPAY;
        if (isCarFinance(name)) return SUB_CAR_LOAN;
        String consume = consumptionPurposeOf(t);
        if (consume != null) return consume;
        if (containsAny(t, LOAN_WORDS)) return loanPurposeSub(name, t);
        if (isSecuritiesPurpose(t)) return SUB_SECURITIES;
        if (isFinancePurpose(t)) return SUB_FINANCE;
        return null;
    }

    /**
     * 通道用途的消费子类判定：按商户文本直接定档，房产/机动车不套累计转出阈值
     * （通道名本身就是明确商户，不是同名机构聚合桶）。顺序：房产车位 → 机动车 → 交通出行 → 医疗 → 缴费 → 日常。
     */
    private static String consumptionPurposeOf(String text) {
        if (containsAny(text, HOUSING_WORDS)) return SUB_HOUSING;
        if (containsAny(text, VEHICLE_WORDS) && !containsAny(text, VEHICLE_EXCLUDE_WORDS)) return SUB_VEHICLE;
        if (containsAny(text, TRANSPORT_WORDS)) return SUB_TRANSPORT;
        if (containsAny(text, MEDICAL_WORDS)) return SUB_MEDICAL;
        if (containsAny(text, UTILITY_WORDS)) return SUB_UTILITY;
        if (containsAny(text, DAILY_WORDS)) return SUB_DAILY;
        return null;
    }

    /** 「基金」类误判排除：基金会/慈善/救助/公益不是理财主体 */
    private static boolean isFundFalsePositive(String text) {
        return containsAny(text, FUND_EXCLUDE_WORDS);
    }

    private static boolean isSecuritiesPurpose(String text) {
        return containsAny(text, SECURITIES_WORDS)
                && !containsAny(text, SECURITIES_EXCLUDE_WORDS)
                && !isFundFalsePositive(text);
    }

    private static boolean isFinancePurpose(String text) {
        return (containsAny(text, WEALTH_PRODUCT_WORDS) || containsAny(text, FINANCE_WORDS))
                && !isFundFalsePositive(text);
    }

    /**
     * 机构类分流：单笔转入一律留「机构往来」——同桶的冲正/负金额记录可能把净额拉负，
     * 不能用净额反推本笔是消费；只有本笔是出账时才按对手方净额分流：
     * 净流出（≤0）并入「日常消费」，净流入仍留「机构往来」。
     */
    private static String orgSubType(BigDecimal counterpartyNet, boolean outflow) {
        if (!outflow) return SUB_ORG;
        if (counterpartyNet != null) return counterpartyNet.signum() <= 0 ? SUB_DAILY : SUB_ORG;
        return SUB_DAILY;
    }

    /** 待核实按名字三拆：账户类 → 银行内部户 → 其他未识别；缺失与现金存取已在外层处理 */
    private static String pendingSubType(String n) {
        if (containsAny(n, ACCOUNT_WORDS)) return SUB_ACCOUNT;
        if (containsAny(n, BANK_INTERNAL_WORDS)) return SUB_BANK_INTERNAL;
        return SUB_UNKNOWN;
    }

    /**
     * 消费子类：房产和车位 / 机动车按「同一对手方累计转出」定档，整组转出记录一并归入；
     * 再判交通出行、医疗教育、生活缴费、日常消费。
     *
     * @param outflow             本笔是否转出
     * @param counterpartyOutflow 对手方累计转出；null 表示未知，房产/机动车不成立
     */
    public static String consumeSubType(String name, boolean outflow, BigDecimal counterpartyOutflow) {
        if (name == null) return null;
        if (containsAny(name, HOUSING_WORDS)) {
            // 房产和车位只认转出方向；转入（退房/监管退回）落回普通规则
            if (outflow) {
                return counterpartyOutflow != null
                        && counterpartyOutflow.compareTo(HOUSING_MIN_AMOUNT) >= 0
                        ? SUB_HOUSING : SUB_DAILY;
            }
        } else if (containsAny(name, VEHICLE_WORDS)) {
            if (containsAny(name, VEHICLE_EXCLUDE_WORDS)) {
                // 维修/保养/充电一类不算购车，落回普通规则
            } else if (outflow) {
                return counterpartyOutflow != null
                        && counterpartyOutflow.compareTo(VEHICLE_MIN_AMOUNT) >= 0
                        ? SUB_VEHICLE : SUB_DAILY;
            }
        }
        // 交通出行：只装使用成本，在机动车之后、医疗/缴费/日常之前（加油已与日常词表重叠，必须抢在前面）
        if (containsAny(name, TRANSPORT_WORDS)) return SUB_TRANSPORT;
        if (containsAny(name, MEDICAL_WORDS)) return SUB_MEDICAL;
        if (containsAny(name, UTILITY_WORDS)) return SUB_UTILITY;
        if (containsAny(name, DAILY_WORDS)) return SUB_DAILY;
        return null;
    }

    /**
     * 空对手方的消费判定：对手方为空，改用摘要/备注/交易类型/商户四个字段去命中现有消费词表，
     * 命中即返回对应消费子类，全部不命中返回 null（仍落「对手方缺失」）。
     * <p>
     * 房产和车位、机动车沿用 {@link #HOUSING_MIN_AMOUNT}/{@link #VEHICLE_MIN_AMOUNT} 阈值，
     * 但改按「本笔金额绝对值」定档：空对手方整组只有一个桶，按累计转出定档必然超阈值。
     */
    private static String consumeSubTypeOfEmptyCounterparty(TransactionRecord r, boolean outflow) {
        BigDecimal singleAmount = r.amount != null ? r.amount.abs() : BigDecimal.ZERO;
        String[] texts = {r.summary, r.remark, r.tradeType, r.merchant};
        for (String text : texts) {
            if (text == null || text.trim().isEmpty()) continue;
            String consume = consumeSubType(text, outflow, singleAmount);
            if (consume != null) return consume;
        }
        return null;
    }

    /**
     * 空对手方的薪资文本判定：摘要/备注/交易类型/商户任一命中 SalaryDetector.matchSalaryText 即算工资。
     * 词表与名称预筛、公积金旁路共用同一份，本类不再维护任何薪资关键词。
     */
    private static boolean isSalaryTextRecord(TransactionRecord r) {
        return SalaryDetector.matchSalaryText(r.summary)
                || SalaryDetector.matchSalaryText(r.remark)
                || SalaryDetector.matchSalaryText(r.tradeType)
                || SalaryDetector.matchSalaryText(r.merchant);
    }

    public static boolean isMissingName(String name) {
        if (name == null) return true;
        String n = TextNormalizer.normalize(name);
        if (MISSING_NAMES.contains(n)) return true;
        // 只剩 * 或空白，视为缺失
        String stripped = MISSING_NAME_STRIP_PATTERN.matcher(n).replaceAll("");
        return stripped.isEmpty();
    }

    /** 银行内部户/记账科目形态词（含账户类：申购赎回户、募集户、兑付户等） */
    public static boolean isBankInternalAccount(String name) {
        if (name == null) return false;
        String n = name.trim();
        return containsAny(n, ACCOUNT_WORDS) || containsAny(n, BANK_INTERNAL_WORDS);
    }

    /** 个贷平账科目：先于内部户判定，整组落贷款类（用途不明） */
    private static boolean isLoanBalancingAccount(String name) {
        return name != null && containsAny(name.trim(), LOAN_BALANCING_WORDS);
    }

    /**
     * 纯银行机构名：以银行/农商行/信用社结尾，且不含工会、机关、委员会等组织限定词。
     * 这类名字只可能是银行本身，不能按「机构净流出」落日常消费。
     */
    static boolean isPureBankInstitution(String name) {
        if (name == null) return false;
        String n = name.trim();
        if (!n.endsWith("银行") && !n.endsWith("农商行") && !n.endsWith("信用社")) return false;
        return !containsAny(n, new String[]{"工会", "机关", "委员会", "协会", "政府", "党"});
    }

    /** 支付通道：形态词或八个裸品牌名；裸「清算」需同时命中支付语境词 */
    public static boolean isPaymentChannel(String name) {
        if (name == null) return false;
        String n = name.trim();
        return containsAny(n, CHANNEL_WORDS) || containsAny(n, CHANNEL_BRANDS)
                || (n.contains("清算") && containsAny(n, PAY_CLEARING_CONTEXT_WORDS));
    }

    /**
     * 车贷金融/租赁机构判定：名称命中车贷金融词表，且带汽车/车辆/购车语境。
     * 「融资租赁」单独出现不算（可能是设备租赁），必须同时出现汽车/车辆/购车才归车贷。
     */
    static boolean isCarFinance(String name) {
        if (name == null) return false;
        String n = name.trim();
        if (!containsAny(n, CAR_FINANCE_WORDS)) return false;
        return n.contains("汽车") || n.contains("车辆") || n.contains("购车");
    }

    /** 存管/证券清算户：含「存管」或（「证券」且「清算」），且带清算/资金户/美元户形态 → 证券基金 */
    static boolean isSecuritiesClearingAccount(String name) {
        if (name == null) return false;
        String n = name.trim();
        boolean custody = containsAny(n, new String[]{"存管"})
                || (n.contains("证券") && n.contains("清算"));
        return custody && containsAny(n, CLEARING_ACCOUNT_SHAPE_WORDS);
    }

    /** 信用卡清算/款项户：含「信用卡」且带清算/款项户/还款 → 信用卡还款（备注为空时按名字兜底） */
    static boolean isCreditCardClearingAccount(String name) {
        if (name == null) return false;
        String n = name.trim();
        return n.contains("信用卡") && containsAny(n, CREDIT_CARD_CLEARING_WORDS);
    }

    /** 逐笔信用卡还款：备注/摘要/交易类型/商户任一命中还款词（方向由借贷标志单独表达，子类不按方向区分） */
    static boolean isCreditCardRepayRecord(TransactionRecord r) {
        if (r == null) return false;
        return containsAny(nz(r.remark), CREDIT_CARD_REPAY_WORDS)
                || containsAny(nz(r.summary), CREDIT_CARD_REPAY_WORDS)
                || containsAny(nz(r.tradeType), CREDIT_CARD_REPAY_WORDS)
                || containsAny(nz(r.merchant), CREDIT_CARD_REPAY_WORDS);
    }

    /** 贷款用途文本：备注/摘要/交易类型/商户拼接，仅用于贷款子类细分 */
    private static String loanTextOf(TransactionRecord r) {
        if (r == null) return "";
        return TextNormalizer.normalize(nz(r.remark)) + "|"
                + TextNormalizer.normalize(nz(r.summary)) + "|"
                + TextNormalizer.normalize(nz(r.tradeType)) + "|"
                + TextNormalizer.normalize(nz(r.merchant));
    }

    /**
     * 外汇兑换文本：备注/摘要/交易类型/商户写明结汇/售汇/购汇/外汇兑换/外汇买卖/币种折算。
     * 「零售汇款」这类恰好含「售汇」二字的普通汇款由排除词挡掉。
     */
    private static boolean hasForeignExchangeText(TransactionRecord r) {
        return hasForeignExchangeText(loanTextOf(r));
    }

    /** loanTextOf 已归一，这里不再重复 normalize */
    private static boolean hasForeignExchangeText(String normalizedLoanText) {
        if (containsAnyNormalized(normalizedLoanText, FX_EXCLUDE_WORDS)) return false;
        return containsAnyNormalized(normalizedLoanText, FX_WORDS);
    }

    /** 开户行/反馈单位是否银行机构（兼容「XX银行股份有限公司」「XX农商行」「XX信用社」等写法） */
    private static boolean isBankInstitution(String bank) {
        if (bank == null) return false;
        String b = bank.trim();
        if (b.isEmpty()) return false;
        return b.contains("银行") || b.contains("农商行") || b.contains("信用社");
    }

    /**
     * 外汇兑换：备注/摘要/交易类型/商户写明结汇/售汇/购汇/外汇兑换/外汇买卖/币种折算，
     * 且对手方是银行或本人账户才成立。
     * <p>
     * 币种不是人民币只作辅助线索，绝不单凭币种判定：外币账户的工资、消费、理财
     * 一律走各自原有的子类，不会被收进「外汇兑换」。
     */
    private static boolean isForeignExchangeRecord(TransactionRecord r, String name, String targetPerson,
                                                   String loanText) {
        if (r == null || name == null || name.trim().isEmpty()) return false;
        if (!hasForeignExchangeText(loanText)) return false;
        String n = name.trim();
        if (isBankInstitution(n)) return true;
        return targetPerson != null && !targetPerson.trim().isEmpty()
                && nameKey(n).equals(nameKey(targetPerson));
    }

    /**
     * 空对手方的外汇兑换：对手方列没写银行，但本方开户行（反馈单位）就是银行，兑换关系仍然成立。
     * 只认明确兑换文本，普通汇款（含「零售汇款」）不在此列。
     */
    private static boolean isEmptyCounterpartyForeignExchange(TransactionRecord r) {
        if (r == null || !hasForeignExchangeText(r)) return false;
        return isBankInstitution(r.accountBank) || isBankInstitution(r.bank);
    }

    /**
     * 空对手方的贷款判定：摘要/备注/交易类型/商户命中贷款词即归贷款类，
     * 贷种交给与有名分支同一个 {@link #loanPurposeSub}，认不出落「贷款还款（用途不明）」。
     * 放在消费判定之后，避免「分期购物」这类消费摘要被贷款词（分期）抢走。
     */
    private static String loanSubTypeOfEmptyCounterparty(TransactionRecord r) {
        String text = loanTextOf(r);
        if (isLoanInterestText(text)) return SUB_LOAN_INTEREST;
        if (!containsAny(text, LOAN_WORDS)) return null;
        return loanPurposeSub("", text);
    }

    /**
     * 现金存取：直接复用「异常交易检测」的现金判定（同一个 {@link AnomalyDetector#isCashTransaction}
     * 与同一份存现/取现词表），只去掉 1 万元金额门槛，不另建词表。
     */
    static boolean isCashRecord(TransactionRecord r) {
        if (r == null) return false;
        return AnomalyDetector.isCashTransaction(r.tradeType, r.summary, r.cashFlag, r.bank,
                CashKeywords.DEPOSIT, CashKeywords.WITHDRAW, CashKeywords.MODE);
    }

    /** 词表懒加载：与「异常交易检测」共用 AppConfig 里的同一份配置 */
    private static final class CashKeywords {
        static final Set<String> DEPOSIT = ConfigUtils.getDepositCashKeywords();
        static final Set<String> WITHDRAW = ConfigUtils.getWithdrawCashKeywords();
        static final String MODE = ConfigUtils.getKeywordMatchMode();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 带 MR/MRS/MS/MISS 称谓 + 中文姓名 → 自然人（如「MRS 朱 玉红」） */
    static boolean isTitledPerson(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        for (String title : new String[]{"MRS", "MISS", "MR", "MS"}) {
            if (!upper.startsWith(title)) continue;
            String rest = name.substring(title.length()).trim();
            if (rest.startsWith(".")) rest = rest.substring(1).trim();
            boolean hasCjk = false;
            for (int i = 0; i < rest.length(); i++) {
                char ch = rest.charAt(i);
                if (Character.isDigit(ch)) return false;
                if (ch >= 0x4E00 && ch <= 0x9FFF) hasCjk = true;
            }
            return hasCjk;
        }
        return false;
    }

    /** 平台/店铺名 → 机构（商铺）：淘宝-XXX、善融商务、工作室店、各类 XX店/XX商店 */
    static boolean isShop(String name) {
        if (containsAny(name, SHOP_WORDS)) return true;
        return name.contains("店");
    }

    /** 纯拼音人名（TIANYUAN ZHU）：至少两段、每段 ≥2 个 ASCII 字母 */
    static boolean isPinyinPerson(String name) {
        if (name.indexOf(' ') < 0) return false;
        String[] parts = name.trim().split("\\s+");
        if (parts.length < 2) return false;
        for (String p : parts) {
            if (p.length() < 2) return false;
            for (int i = 0; i < p.length(); i++) {
                char ch = p.charAt(i);
                if (!((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z'))) return false;
            }
        }
        return true;
    }

    /** 机构形态词/数字/字母/平台词 → 机构 */
    public static boolean looksLikeOrganization(String name) {
        if (name == null) return false;
        String n = name.trim();
        if (containsAny(n, ORG_WORDS)) return true;
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if ((ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) return true;
        }
        return false;
    }

    /** 全中文/字母、无数字与符号 → 自然人 */
    static boolean isNaturalName(String name) {
        if (name == null || name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (!Character.isLetter(ch)) return false;
            if (ch > 127 && (ch < 0x4E00 || ch > 0x9FFF)) return false;
        }
        return true;
    }

    /** 对手方性质：缺失 / 支付通道 / 自然人 / 机构（由子类反推，保证与卡片同口径） */
    public static String natureOf(String name, String relationshipType) {
        return natureOfSub(name, subTypeOf(name, relationshipType));
    }

    private static String natureOfSub(String name, String sub) {
        if (SUB_MISSING_PARTY.equals(sub)) return NATURE_MISSING;
        if (SUB_CHANNEL.equals(sub) || SUB_CHANNEL_INBOUND.equals(sub)) return NATURE_CHANNEL;
        if (SUB_NATURAL.equals(sub) || SUB_FAMILY.equals(sub)) return NATURE_NATURAL;
        return NATURE_ORG;
    }

    /** 子类 → 对手方性质。界面据此判断是否可以标记亲密关系（仅自然人/家庭往来）。 */
    public static String natureOfSub(String subType) {
        return natureOfSub(null, subType);
    }

    private static boolean containsAny(String s, String[] words) {
        return containsAnyNormalized(TextNormalizer.normalize(s), words);
    }

    /** 入参已归一（如 loanTextOf 的返回值），不再重复 normalize/compact */
    private static boolean containsAnyNormalized(String value, String[] words) {
        if (value == null || value.isEmpty()) return false;
        String compact = value.replace(" ", "");
        for (String w : words) {
            if (w != null && (value.contains(w) || compact.contains(w))) return true;
        }
        return false;
    }
}
