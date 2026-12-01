package com.bankflow.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 薪资判定统一工具类 —— 消除 RelationshipAnalyzer 与 FamilyAssetTab 的重复逻辑。
 * <p>
 * 判定规则（按顺序）：
 * <ol>
 *   <li>排除第三方支付通道</li>
 *   <li>名称预筛：公司/银行/社保/政府/教育/医疗</li>
 *   <li>交易笔数 ≥ 6</li>
 *   <li>净流入 > 0（收入 &gt; 支出）</li>
 *   <li>净流入比例 ≥ 50%</li>
 *   <li>无大额回流：出账 ≤ 进账 × 10%（真实发薪账户不存在员工大额往回转，
 *       防止银行代发行/理财/还贷账户因"有来有回的月度规律"混入工资）</li>
 *   <li>月度规律性：≥ 6个月有交易，且覆盖 ≥ 30% 的时间跨度</li>
 * </ol>
 */
public final class SalaryDetector {

    private SalaryDetector() {}

    /** 大额回流判定阈值：出账超过进账的 10% 即视为非发薪账户 */
    public static final BigDecimal OUTFLOW_RATIO_LIMIT = new BigDecimal("0.1");

    // ==================== 支付通道判定 ====================

    /**
     * 判断是否为第三方支付平台通道名（微信/支付宝/云闪付等）。
     */
    public static boolean isPaymentPlatform(String name) {
        if (name == null || name.isEmpty()) return false;
        // 微信系
        if (name.contains("微信") || name.contains("财付通")) return true;
        // 支付宝系
        if (name.contains("支付宝") || name.contains("花呗") || name.contains("余额宝")) return true;
        // 其他主流支付平台
        return name.contains("云闪付") || name.contains("京东支付") ||
               name.contains("美团支付") || name.contains("抖音支付") ||
               name.contains("翼支付") || name.contains("和包") ||
               name.contains("龙支付") || name.contains("网银在线") ||
               name.contains("快钱") || name.contains("拉卡拉");
    }

    // ==================== 薪资文本词表（唯一出口） ====================

    /**
     * 薪资语义文本词。名称预筛、公积金旁路、空对手方的备注/摘要/交易类型/商户判定
     * 全部走 {@link #matchSalaryText(String)}，不再各自维护一份常量。
     */
    private static final String[] SALARY_TEXT_WORDS = {
            "工资", "薪酬", "年终奖", "奖金", "绩效奖", "绩效奖金",
            "退休", "离休", "养老金", "社保",
            "公积金", "住房资金", "国管中心", "归集资金"};

    /** 本人缴费/报销类文本：命中即不算工资（缴存/充值是本人缴费，报销是费用回补，均不是工资收入）。 */
    private static final String[] SALARY_TEXT_EXCLUDES = {"缴存", "充值", "报销"};

    /**
     * 薪资文本命中：全仓唯一判定出口。
     * <p>命中排除词（缴存/充值）时直接返回 false；否则任一薪资词命中即为 true。</p>
     */
    public static boolean matchSalaryText(String text) {
        if (text == null) return false;
        String value = TextNormalizer.normalize(text);
        if (value.isEmpty()) return false;
        String compact = TextNormalizer.compact(value);
        for (String exclude : SALARY_TEXT_EXCLUDES) {
            if (value.contains(exclude) || compact.contains(exclude)) return false;
        }
        for (String word : SALARY_TEXT_WORDS) {
            if (value.contains(word) || compact.contains(word)) return true;
        }
        return false;
    }

    // ==================== 名称预筛 ====================

    /**
     * 名称预筛：是否可能是发薪方（公司/银行/社保/政府/教育/医疗/代发过渡户）。
     */
    public static boolean isSalaryCandidateName(String name) {
        if (name == null || name.isEmpty()) return false;
        boolean isCompany = name.contains("公司") || name.contains("企业") || name.contains("集团");
        boolean isBank = name.contains("建行") || name.contains("工行") ||
                         name.contains("农行") || name.contains("中行") ||
                         name.contains("交行") || name.contains("邮储") ||
                         name.contains("银行");
        // 薪资语义词统一走 matchSalaryText（原养老金/社保/公积金/退休/薪酬/工资等）
        boolean isPension = matchSalaryText(name);
        boolean isGov = name.contains("局") || name.contains("委") ||
                        name.contains("办") || name.contains("厅") ||
                        name.contains("部") || name.contains("中心") ||
                        name.contains("政府") || name.contains("机关");
        boolean isEdu = name.contains("大学") || name.contains("学院") || name.contains("学校");
        boolean isHosp = name.contains("医院");
        // 批量代发工资过渡账户（如"批量代付业务资金集中过渡户"）
        boolean isPayrollAgent = name.contains("代付") || name.contains("代发") ||
                                 name.contains("过渡户") || name.contains("代发工资");
        return isCompany || isBank || isPension || isGov || isEdu || isHosp || isPayrollAgent;
    }

    // ==================== 完整薪资判定 ====================

    /**
     * 综合判定某对手方是否为疑似薪资来源。
     *
     * @param name        对手方名称
     * @param txCount     交易笔数
     * @param income      总收入（进账）
     * @param expense     总支出（出账）
     * @param months      交易涉及的月份集合（格式 "2024-1"）
     * @return true  if 满足全部薪资判定条件
     */
    public static boolean isSuspectedSalary(String name, int txCount,
                                            BigDecimal income, BigDecimal expense,
                                            Set<String> months) {
        // 1. 排除支付通道
        if (isPaymentPlatform(name)) return false;
        // 2. 名称预筛
        if (!isSalaryCandidateName(name)) return false;
        // 3. 至少6笔
        if (txCount < 6) return false;
        // 4. 净流入
        if (income.compareTo(expense) <= 0) return false;
        // 5. 净流入比例 ≥ 50%
        BigDecimal totalFlow = income.add(expense);
        if (totalFlow.compareTo(BigDecimal.ZERO) > 0) {
            double netRatio = income.subtract(expense).doubleValue() / totalFlow.doubleValue();
            if (netRatio < 0.5) return false;
        }
        // 6. 无大额回流：出账 ≤ 进账 × 10%
        if (income.signum() > 0
                && expense.compareTo(income.multiply(OUTFLOW_RATIO_LIMIT)) > 0) {
            return false;
        }
        // 7. 月度规律性
        return hasMonthlyPattern(months);
    }

    /**
     * 月度规律性检测：至少6个月有交易，且覆盖 ≥ 30% 的时间跨度。
     *
     * @param months 交易涉及的月份集合（格式 "yyyy-M"）
     */
    public static boolean hasMonthlyPattern(Set<String> months) {
        if (months == null || months.size() < 6) return false;
        List<String> sorted = new ArrayList<>(months);
        Collections.sort(sorted);
        String first = sorted.get(0), last = sorted.get(sorted.size() - 1);
        String[] fp = first.split("-"), lp = last.split("-");
        long totalMonths = (long) (Integer.parseInt(lp[0]) - Integer.parseInt(fp[0])) * 12
                         + (Integer.parseInt(lp[1]) - Integer.parseInt(fp[1])) + 1;
        return months.size() >= totalMonths * 0.3;
    }
}
