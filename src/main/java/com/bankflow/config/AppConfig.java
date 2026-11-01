package com.bankflow.config;

import java.util.Arrays;
import java.util.List;

/**
 * 应用配置常量类
 * 集中管理所有配置项的键名和默认值，提供文档化说明
 */
public final class AppConfig {

    private AppConfig() {
        // 私有构造函数，防止实例化
    }

    // ==================== 现金交易配置 ====================

    /**
     * 存现关键字配置
     * 用于识别存现交易的关键词列表，逗号分隔
     */
    public static final String CASH_DEPOSIT_KEYWORDS = "cash.deposit.keywords";
    public static final String CASH_DEPOSIT_KEYWORDS_DEFAULT = 
        "现金存款,现存,ATM存款,自助存款,柜台存现,存款,存入现金,现金存入,柜面存款,存现,CASH IN,DEPOSIT";

    /**
     * 取现关键字配置
     * 用于识别取现交易的关键词列表，逗号分隔
     */
    public static final String CASH_WITHDRAW_KEYWORDS = "cash.withdraw.keywords";
    public static final String CASH_WITHDRAW_KEYWORDS_DEFAULT = 
        "现金取款,取现,ATM取款,自助取款,柜台取现,取款,取出现金,现金取出,柜面取款,取现金,CASH OUT,WITHDRAWAL";

    /**
     * 关键字匹配模式
     * CONTAINS - 包含匹配（默认）
     * EQUALS - 完全匹配
     */
    public static final String CASH_KEYWORD_MATCH_MODE = "cash.keyword.match.mode";
    public static final String CASH_KEYWORD_MATCH_MODE_DEFAULT = "CONTAINS";

    // ==================== 壳指数评分（企业画像·经营特征） ====================
    // 100 分制，权重写死不开放配置：各项得分相加即总分，分档见末尾两个阈值

    /** 刚性支出（工资/社保/公积金/房租/水电/税费）一类未覆盖 +30；命中 1-2 类 +20；命中 3-4 类 +10 */
    public static final int SHELL_RIGID_HIT_0 = 30;
    public static final int SHELL_RIGID_HIT_1_2 = 20;
    public static final int SHELL_RIGID_HIT_3_4 = 10;

    /** 快进快出：爆发期 3 日配对转出率均值 ≥80% +25；50%-80% +15 */
    public static final double SHELL_FASTOUT_RATIO_HIGH = 0.8;
    public static final double SHELL_FASTOUT_RATIO_MID = 0.5;
    public static final int SHELL_FASTOUT_HIGH = 25;
    public static final int SHELL_FASTOUT_MID = 15;

    /** 注册资本÷年流水 <1% +20；1%-10% +10 */
    public static final double SHELL_CAPITAL_RATIO_LOW = 0.01;
    public static final double SHELL_CAPITAL_RATIO_MID = 0.10;
    public static final int SHELL_CAPITAL_LOW = 20;
    public static final int SHELL_CAPITAL_MID = 10;

    /** 实收资本为空或为 0 +10 */
    public static final int SHELL_PAIDIN_EMPTY = 10;

    /** 首笔流水距成立日期 ≤90 天 +15；≤1 年 +8 */
    public static final long SHELL_EARLY_DAYS_90 = 90;
    public static final long SHELL_EARLY_DAYS_365 = 365;
    public static final int SHELL_EARLY_90 = 15;
    public static final int SHELL_EARLY_365 = 8;

    /** 分档：≥60 高度疑似壳；30-59 关注；<30 正常 */
    public static final int SHELL_LEVEL_HIGH = 60;
    public static final int SHELL_LEVEL_WATCH = 30;

    // ==================== 数据列配置 ====================

    /**
     * 目标表头配置
     * CSV 格式的列名列表，用于指定 Excel 文件中的目标列
     */
    public static final String TARGET_HEADERS = "target.headers";
    public static final String TARGET_HEADERS_DEFAULT = null;

    /**
     * 去重字段配置
     * CSV 格式的列名列表，用于数据去重时的比对字段
     */
    public static final String DEDUPLICATION_FIELDS = "deduplication.fields";
    public static final String DEDUPLICATION_FIELDS_DEFAULT = "名称,交易时间,交易金额,交易摘要,借贷标志";

    /**
     * 禁止科学计数法的字段列表
     * 逗号分隔，这些字段的值不会被转换为科学计数法
     */
    public static final String NO_SCIENTIFIC_FIELDS = "no.scientific.fields";
    public static final String NO_SCIENTIFIC_FIELDS_DEFAULT = "本方账号,交易柜员号,交易对方账号";

    // ==================== 阈值配置 ====================

    /**
     * 异常检测大额阈值（元）
     * 异常交易检测中使用的大额阈值
     */
    public static final String ANOMALY_LARGE_AMOUNT_THRESHOLD = "anomaly.large.amount.threshold";
    public static final double ANOMALY_LARGE_AMOUNT_THRESHOLD_DEFAULT = 100000.0;

    /**
     * 资金流向追踪锚点金额阈值（元）
     * 以目标人员大额进账为锚点缝合上下游资金链路，仅此金额以上的进账参与锚点分析
     */
    public static final String FUND_FLOW_ANCHOR_THRESHOLD = "fundflow.anchor.threshold";
    public static final double FUND_FLOW_ANCHOR_THRESHOLD_DEFAULT = 100000.0;

    /**
     * 拆分交易时间窗口（分钟）
     * 在此时间内的多笔交易视为可能的拆分交易
     */
    public static final String SPLITTING_WINDOW_MINUTES = "splitting.window.minutes";
    public static final int SPLITTING_WINDOW_MINUTES_DEFAULT = 30;

    /**
     * 拆分交易金额阈值（元）
     * 拆分交易的总金额阈值
     */
    public static final String SPLITTING_AMOUNT_THRESHOLD = "splitting.amount.threshold";
    public static final double SPLITTING_AMOUNT_THRESHOLD_DEFAULT = 50000.0;

    /**
     * 现金交易异常阈值（元）
     * 超过此金额的现金交易视为异常
     */
    public static final String CASH_ANOMALY_THRESHOLD = "cash.anomaly.threshold";
    public static final double CASH_ANOMALY_THRESHOLD_DEFAULT = 10000.0;

    /**
     * 现金交易高风险阈值（元）
     * 超过此金额的现金交易视为高风险
     */
    public static final String CASH_HIGH_RISK_THRESHOLD = "cash.high.risk.threshold";
    public static final double CASH_HIGH_RISK_THRESHOLD_DEFAULT = 50000.0;

    /**
     * 高频交易阈值（笔数）
     */
    public static final String FREQUENT_TRANSACTION_THRESHOLD = "frequent.transaction.threshold";
    public static final int FREQUENT_TRANSACTION_THRESHOLD_DEFAULT = 10;

    /**
     * 非常规时间最小金额阈值（元）
     * 小于此金额的非常规时间交易不视为异常（如结息等）
     */
    public static final String UNUSUAL_TIME_MIN_AMOUNT = "unusual.time.min.amount";
    public static final double UNUSUAL_TIME_MIN_AMOUNT_DEFAULT = 100.0;

    // ==================== 解析配置 ====================

    /**
     * 日期格式列表（解析交易时间用，逗号分隔）
     * ConfigUtils 未包装 getter，DateTimeParser 自行硬编码了类似列表，
     * application.properties 里的 date.formats 不会被读取——此处保留是为了文档化，
     * 未来如需开放可在 ConfigUtils 增加包装方法。
     */
    public static final String DATE_FORMATS = "date.formats";
    public static final String DATE_FORMATS_DEFAULT = 
        "yyyy-MM-dd HH:mm:ss,yyyy/MM/dd HH:mm:ss,yyyyMMddHHmmss,yyyy-MM-dd,yyyy/MM/dd";

    // ==================== 异常检测高级阈值 ====================

    /**
     * 转账高风险阈值（元）
     * 超过此金额的转账交易视为高风险
     */
    public static final String HIGH_RISK_TRANSFER_THRESHOLD = "risk.high.risk.transfer.threshold";
    public static final double HIGH_RISK_TRANSFER_THRESHOLD_DEFAULT = 300000.0;

    /**
     * 极高风险倍数
     * 超过高风险阈值的此倍数视为极高风险
     */
    public static final String CRITICAL_RISK_MULTIPLIER = "risk.critical.risk.multiplier";
    public static final double CRITICAL_RISK_MULTIPLIER_DEFAULT = 3.0;

    // ==================== 关联人分析阈值 ====================

    /**
     * 大额净流入阈值（元）
     * 用于疑似受贿关系判断
     */
    public static final String RELATIONSHIP_LARGE_NET_INFLOW = "relationship.large.net.inflow.threshold";
    public static final double RELATIONSHIP_LARGE_NET_INFLOW_DEFAULT = 5000000.0;

    /**
     * 大额总金额阈值（元）
     * 用于核心类型判断和可疑度评估
     */
    public static final String RELATIONSHIP_LARGE_TOTAL_AMOUNT = "relationship.large.total.amount.threshold";
    public static final double RELATIONSHIP_LARGE_TOTAL_AMOUNT_DEFAULT = 10000000.0;

    /**
     * 超大总金额阈值（元）
     * 用于单边核心判断
     */
    public static final String RELATIONSHIP_VERY_LARGE_TOTAL_AMOUNT = "relationship.very.large.total.amount.threshold";
    public static final double RELATIONSHIP_VERY_LARGE_TOTAL_AMOUNT_DEFAULT = 50000000.0;

    /**
     * 金额评分除数（元）
     * 用于关系强度计算中的金额评分
     */
    public static final String RELATIONSHIP_AMOUNT_SCORE_DIVISOR = "relationship.amount.score.divisor";
    public static final double RELATIONSHIP_AMOUNT_SCORE_DIVISOR_DEFAULT = 1000000.0;

    /**
     * 净流入可疑阈值（元）
     * 用于可疑度评估（中风险档）
     */
    public static final String RELATIONSHIP_NET_FLOW_SUSPICION = "relationship.net.flow.suspicion.threshold";
    public static final double RELATIONSHIP_NET_FLOW_SUSPICION_DEFAULT = 5000000.0;

    /**
     * 大额净流入风险阈值（元）
     * 用于可疑度评估（高风险档）
     */
    public static final String RELATIONSHIP_LARGE_NET_FLOW_RISK = "relationship.large.net.flow.risk";
    public static final double RELATIONSHIP_LARGE_NET_FLOW_RISK_DEFAULT = 10000000.0;

    // ==================== 账户画像阈值 ====================

    /**
     * 账户画像大额交易阈值（元）
     */
    public static final String PROFILE_LARGE_AMOUNT_THRESHOLD = "profile.large.amount.threshold";
    public static final double PROFILE_LARGE_AMOUNT_THRESHOLD_DEFAULT = 500000.0;

    /**
     * 净流入极高风险阈值（元）
     */
    public static final String PROFILE_NET_FLOW_CRITICAL = "profile.net.flow.critical";
    public static final double PROFILE_NET_FLOW_CRITICAL_DEFAULT = 5000000.0;

    /**
     * 净流入高风险阈值（元）
     */
    public static final String PROFILE_NET_FLOW_HIGH = "profile.net.flow.high";
    public static final double PROFILE_NET_FLOW_HIGH_DEFAULT = 2000000.0;

    /**
     * 净流入中风险阈值（元）
     */
    public static final String PROFILE_NET_FLOW_MEDIUM = "profile.net.flow.medium";
    public static final double PROFILE_NET_FLOW_MEDIUM_DEFAULT = 500000.0;

    /**
     * 交易集中度高阈值（%）
     */
    public static final String PROFILE_CONCENTRATION_HIGH = "profile.concentration.high";
    public static final double PROFILE_CONCENTRATION_HIGH_DEFAULT = 70.0;

    /**
     * 交易集中度中阈值（%）
     */
    public static final String PROFILE_CONCENTRATION_MEDIUM = "profile.concentration.medium";
    public static final double PROFILE_CONCENTRATION_MEDIUM_DEFAULT = 50.0;

    /**
     * 交易集中度低阈值（%）
     */
    public static final String PROFILE_CONCENTRATION_LOW = "profile.concentration.low";
    public static final double PROFILE_CONCENTRATION_LOW_DEFAULT = 30.0;

    /**
     * 关联账户数高阈值
     */
    public static final String PROFILE_RELATED_ACCOUNTS_HIGH = "profile.related.accounts.high";
    public static final int PROFILE_RELATED_ACCOUNTS_HIGH_DEFAULT = 30;

    /**
     * 关联账户数中阈值
     */
    public static final String PROFILE_RELATED_ACCOUNTS_MEDIUM = "profile.related.accounts.medium";
    public static final int PROFILE_RELATED_ACCOUNTS_MEDIUM_DEFAULT = 10;

    /**
     * 关联账户数低阈值
     */
    public static final String PROFILE_RELATED_ACCOUNTS_LOW = "profile.related.accounts.low";
    public static final int PROFILE_RELATED_ACCOUNTS_LOW_DEFAULT = 5;

    /**
     * 风险评分高阈值
     */
    public static final String PROFILE_RISK_SCORE_HIGH = "profile.risk.score.high";
    public static final int PROFILE_RISK_SCORE_HIGH_DEFAULT = 8;

    /**
     * 风险评分中阈值
     */
    public static final String PROFILE_RISK_SCORE_MEDIUM = "profile.risk.score.medium";
    public static final int PROFILE_RISK_SCORE_MEDIUM_DEFAULT = 5;

    // ==================== 资金爆发（企业画像·爆发期） ====================
    // 口径写死、不开放配置：改动会同时影响「资金爆发」「壳指数」「时间碰撞」三处结论，
    // 修改后请同步更新使用手册 13.5 与 7.4.1

    /** 默认大额口径（元）：单笔进账 ≥ 此值才视为大额进账 */
    public static final double BURST_LARGE_THRESHOLD = 500000.0;
    /** 自适应该口径 = 主体进账 P95 × 此比例；下限 BURST_LARGE_THRESHOLD，上限 BURST_LARGE_THRESHOLD_CAP */
    public static final double BURST_ADAPTIVE_P95_RATIO = 0.2;
    public static final double BURST_LARGE_THRESHOLD_CAP = 10000000.0;
    /** 自适应口径最少有效进账笔数，不足时回退默认口径 */
    public static final int BURST_ADAPTIVE_MIN_SAMPLE = 20;

    /** 相邻大额进账最大间隔（天），超过即切分为新的爆发期 */
    public static final int BURST_GAP_DAYS = 30;
    /** 单段爆发期最大跨度（天），避免长链条合并成一段 */
    public static final int BURST_MAX_SPAN_DAYS = 92;
    /** 成段门槛：大额进账笔数（或金额，单位元） */
    public static final int BURST_MIN_LARGE_COUNT = 3;
    public static final double BURST_MIN_LARGE_TOTAL = 1500000.0;
    /** 主要对手方展示前 N 个 */
    public static final int BURST_TOP_COUNTERPARTIES = 3;

    /** 段尾并入观察窗（天）：最后一笔大额进账后该窗口内的转出并入本段 */
    public static final int BURST_TRACE_WINDOW_DAYS = 7;
    /** 首笔去向过滤：转出金额需 ≥ 进账额 × 此比例，过滤手续费等噪音 */
    public static final double BURST_TRACE_MIN_RATIO = 0.1;

    /** 配对窗口（天）与单笔配对门槛（窗口转出累计 ÷ 进账额） */
    public static final int BURST_MATCH_WINDOW_DAYS = 3;
    public static final double BURST_MATCH_MIN_RATIO = 0.9;

    /** 理财申购→赎回配对的最长持有期（天） */
    public static final int BURST_WEALTH_HOLD_DAYS = 365;

    /** 风险分权重（合计 1.0）：金额规模 / 净流出率 / 3日配对 / 整数占比 / 集中度 / 回流率 */
    public static final double BURST_RISK_W_SCALE = 0.25;
    public static final double BURST_RISK_W_NET_OUT = 0.25;
    public static final double BURST_RISK_W_MATCHED = 0.20;
    public static final double BURST_RISK_W_ROUND = 0.10;
    public static final double BURST_RISK_W_HHI = 0.10;
    public static final double BURST_RISK_W_BACKFLOW = 0.10;

    /** 展示分档：风险分 ≥HIGH 红、≥MID 橙；净流出率 ≥DRAIN_ALERT 整行标红，≥DRAIN_WARN 橙色 */
    public static final double BURST_RISK_SCORE_HIGH = 70;
    public static final double BURST_RISK_SCORE_MID = 45;
    public static final double BURST_DRAIN_ALERT_RATIO = 0.95;
    public static final double BURST_DRAIN_WARN_RATIO = 0.8;
    /** 比例着色：≥DANGER 红、≥WARN 橙（当日/3日转出、3日配对、整数占比、回流率共用） */
    public static final double BURST_RATIO_DANGER = 0.6;
    public static final double BURST_RATIO_WARN = 0.3;

    // ==================== 风险评估器权重（9 维，合计 100） ====================
    // 权重由 application.properties 读取，默认值与此处保持一致；
    // 评估器得分先按 得分 × 权重 ÷ 满分 折算，再按总权重归一化到 100 分。

    public static final String RISK_EVAL_LARGE_AMOUNT = "risk.evaluator.large.amount.weight";
    public static final int RISK_EVAL_LARGE_AMOUNT_DEFAULT = 19;

    public static final String RISK_EVAL_SPLITTING = "risk.evaluator.splitting.weight";
    public static final int RISK_EVAL_SPLITTING_DEFAULT = 16;

    public static final String RISK_EVAL_UNUSUAL_TIME = "risk.evaluator.unusual.time.weight";
    public static final int RISK_EVAL_UNUSUAL_TIME_DEFAULT = 9;

    public static final String RISK_EVAL_CASH = "risk.evaluator.cash.weight";
    public static final int RISK_EVAL_CASH_DEFAULT = 16;

    public static final String RISK_EVAL_FREQUENT = "risk.evaluator.frequent.weight";
    public static final int RISK_EVAL_FREQUENT_DEFAULT = 6;

    public static final String RISK_EVAL_RELATIONSHIP = "risk.evaluator.relationship.weight";
    public static final int RISK_EVAL_RELATIONSHIP_DEFAULT = 9;

    public static final String RISK_EVAL_FUND_FLOW = "risk.evaluator.fund.flow.weight";
    public static final int RISK_EVAL_FUND_FLOW_DEFAULT = 12;

    public static final String RISK_EVAL_FAMILY_ASSET = "risk.evaluator.family.asset.weight";
    public static final int RISK_EVAL_FAMILY_ASSET_DEFAULT = 6;

    public static final String RISK_EVAL_MULTI_SOURCE = "risk.evaluator.multi.source.weight";
    public static final int RISK_EVAL_MULTI_SOURCE_DEFAULT = 7;

    // ==================== 辅助方法 ====================

    /**
     * 获取配置键的所有列表
     */
    public static List<String> getAllKeys() {
        return Arrays.asList(
            CASH_DEPOSIT_KEYWORDS,
            CASH_WITHDRAW_KEYWORDS,
            CASH_KEYWORD_MATCH_MODE,
            TARGET_HEADERS,
            DEDUPLICATION_FIELDS,
            NO_SCIENTIFIC_FIELDS,
            ANOMALY_LARGE_AMOUNT_THRESHOLD,
            FUND_FLOW_ANCHOR_THRESHOLD,
            SPLITTING_WINDOW_MINUTES,
            SPLITTING_AMOUNT_THRESHOLD,
            CASH_ANOMALY_THRESHOLD,
            CASH_HIGH_RISK_THRESHOLD,
            FREQUENT_TRANSACTION_THRESHOLD,
            UNUSUAL_TIME_MIN_AMOUNT,
            DATE_FORMATS,
            HIGH_RISK_TRANSFER_THRESHOLD,
            CRITICAL_RISK_MULTIPLIER,
            RELATIONSHIP_LARGE_NET_INFLOW,
            RELATIONSHIP_LARGE_TOTAL_AMOUNT,
            RELATIONSHIP_VERY_LARGE_TOTAL_AMOUNT,
            RELATIONSHIP_AMOUNT_SCORE_DIVISOR,
            RELATIONSHIP_NET_FLOW_SUSPICION,
            RELATIONSHIP_LARGE_NET_FLOW_RISK,
            PROFILE_LARGE_AMOUNT_THRESHOLD,
            PROFILE_NET_FLOW_CRITICAL,
            PROFILE_NET_FLOW_HIGH,
            PROFILE_NET_FLOW_MEDIUM,
            PROFILE_CONCENTRATION_HIGH,
            PROFILE_CONCENTRATION_MEDIUM,
            PROFILE_CONCENTRATION_LOW,
            PROFILE_RELATED_ACCOUNTS_HIGH,
            PROFILE_RELATED_ACCOUNTS_MEDIUM,
            PROFILE_RELATED_ACCOUNTS_LOW,
            PROFILE_RISK_SCORE_HIGH,
            PROFILE_RISK_SCORE_MEDIUM,
            RISK_EVAL_LARGE_AMOUNT,
            RISK_EVAL_SPLITTING,
            RISK_EVAL_UNUSUAL_TIME,
            RISK_EVAL_CASH,
            RISK_EVAL_FREQUENT,
            RISK_EVAL_RELATIONSHIP,
            RISK_EVAL_FUND_FLOW,
            RISK_EVAL_FAMILY_ASSET,
            RISK_EVAL_MULTI_SOURCE
        );
    }
}
