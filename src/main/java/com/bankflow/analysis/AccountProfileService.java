package com.bankflow.analysis;

import com.bankflow.config.ConfigUtils;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.FamilyFlowClassifier;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 账户画像分析服务 - 按账户维度统计交易行为
 */
public class AccountProfileService {

    private static final BankFlowLogger logger = BankFlowLogger.getLogger(AccountProfileService.class);

    // ======== 风险评分阈值（从配置读取，运行时可调） ========
    private BigDecimal getLargeAmountThreshold() { return ConfigUtils.getProfileLargeAmountThreshold(); }
    private BigDecimal getNetFlowCritical() { return ConfigUtils.getProfileNetFlowCritical(); }
    private BigDecimal getNetFlowHigh() { return ConfigUtils.getProfileNetFlowHigh(); }
    private BigDecimal getNetFlowMedium() { return ConfigUtils.getProfileNetFlowMedium(); }
    private double getConcentrationHigh() { return ConfigUtils.getProfileConcentrationHigh(); }
    private double getConcentrationMedium() { return ConfigUtils.getProfileConcentrationMedium(); }
    private double getConcentrationLow() { return ConfigUtils.getProfileConcentrationLow(); }
    private int getRelatedAccountsHigh() { return ConfigUtils.getProfileRelatedAccountsHigh(); }
    private int getRelatedAccountsMedium() { return ConfigUtils.getProfileRelatedAccountsMedium(); }
    private int getRelatedAccountsLow() { return ConfigUtils.getProfileRelatedAccountsLow(); }
    private int getRiskScoreHigh() { return ConfigUtils.getProfileRiskScoreHigh(); }
    private int getRiskScoreMedium() { return ConfigUtils.getProfileRiskScoreMedium(); }

    /**
     * 账户画像分析（强类型记录入口，优先使用）。
     * @param targetName 目标人员
     * @param personRecords 该人员的全部交易记录（保留自转账双腿）
     */
    public List<List<String>> analyzeFromRecords(String targetName, List<TransactionRecord> personRecords) {
        List<List<String>> profileSheet = new ArrayList<>();

        if (personRecords == null || personRecords.isEmpty()) {
            profileSheet.add(Arrays.asList("账户画像分析"));
            profileSheet.add(Arrays.asList("无有效数据"));
            return profileSheet;
        }

        // 按账户分组（仅统计户名为目标人员的记录）
        Map<String, List<TransactionRecord>> accountDataMap = new LinkedHashMap<>();
        for (TransactionRecord record : personRecords) {
            if (record == null) continue;
            String name = record.name != null ? record.name.trim() : "";
            if (!name.equals(targetName)) continue;

            String account = record.account != null && !record.account.trim().isEmpty()
                    ? record.account.trim() : "未知账号";
            accountDataMap.computeIfAbsent(account, k -> new ArrayList<>()).add(record);
        }

        profileSheet.add(Arrays.asList("账户画像分析"));
        profileSheet.add(Arrays.asList("目标人员：" + targetName));
        profileSheet.add(Arrays.asList("分析时间：" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))));
        profileSheet.add(Arrays.asList(""));

        profileSheet.add(Arrays.asList("序号", "账户账号", "交易笔数", "关联账户数",
                "首次使用时间", "最后使用时间", "活跃时长(天)",
                "总收入(元)", "总支出(元)", "轧差(元)", "资金流向",
                "最大单笔(元)", "平均单笔(元)", "大额交易笔数(>500万)",
                "交易集中度", "TOP1交易对方", "TOP1金额(元)",
                "快进快出", "风险等级", "风险评分"));

        int index = 1;
        BigDecimal totalIncomeAll = BigDecimal.ZERO;
        BigDecimal totalExpenseAll = BigDecimal.ZERO;

        for (Map.Entry<String, List<TransactionRecord>> entry : accountDataMap.entrySet()) {
            List<String> profileRow = generateRowFromRecords(targetName, entry.getKey(), entry.getValue(), index);
            profileSheet.add(profileRow);
            index++;

            try {
                BigDecimal income = new BigDecimal(profileRow.get(7).replace(",", ""));
                BigDecimal expense = new BigDecimal(profileRow.get(8).replace(",", ""));
                totalIncomeAll = totalIncomeAll.add(income);
                totalExpenseAll = totalExpenseAll.add(expense);
            } catch (Exception ignored) {
            }
        }

        profileSheet.add(Arrays.asList(""));
        profileSheet.add(Arrays.asList("合计", "-", "-", "-", "-", "-", "-",
                formatWithComma(totalIncomeAll), formatWithComma(totalExpenseAll),
                formatWithComma(totalIncomeAll.subtract(totalExpenseAll)), "-", "-", "-", "-", "-", "-", "-", "-", "-", "-"));

        return profileSheet;
    }

    /**
     * 主体口径的资金集中度：本人全部对外流出中，前三大对手方合计占比与单一对手方最高占比（0-100）。
     * <p>口径：只统计流出。分母为全部账户总支出（无交易对方、本人同名不计），
     * 本人账户间对划与自有理财申赎只从「钱给了谁」的分子里剔除，不从分母剔除，
     * 保证理财形态转换不会把集中度撑高。理财判定统一走 {@link FamilyFlowClassifier}。
     * 供风险评分使用，一次算好写入 AnalysisResultStore，评分环节不再遍历流水。
     */
    public SubjectConcentration calculateSubjectConcentration(String subject, List<TransactionRecord> records) {
        return calculateSubjectConcentration(subject, records, null);
    }

    /** @param transfer 分析层已算好的对划结果；传 null 时才自行配对（仅供独立调用） */
    public SubjectConcentration calculateSubjectConcentration(String subject, List<TransactionRecord> records,
                                                              InternalTransferAnalyzer.Result transfer) {
        String subjectName = subject == null ? "" : subject.trim();
        if (records == null || records.isEmpty() || subjectName.isEmpty()) {
            return new SubjectConcentration(0, 0);
        }

        // 集中度只需要「本人对划」集合；理财剔除统一交给下面的 FamilyFlowClassifier
        if (transfer == null) {
            transfer = InternalTransferAnalyzer.analyzePairs(subjectName, records);
        }
        Map<String, BigDecimal> outflowByCounterparty = new LinkedHashMap<>();
        BigDecimal totalOutflow = BigDecimal.ZERO;

        for (TransactionRecord record : records) {
            if (record == null || !TransactionClassifier.isOutflow(record)) continue;
            if (transfer.internalOutflowSet().contains(record)) continue;
            String counterparty = record.counterpartyClean != null && !record.counterpartyClean.isEmpty()
                    ? record.counterpartyClean.trim()
                    : (record.counterparty != null ? record.counterparty.trim() : "");
            if (counterparty.isEmpty() || "-".equals(counterparty) || counterparty.contains(subjectName)) continue;
            BigDecimal amount = record.amount != null ? record.amount.abs() : BigDecimal.ZERO;
            if (amount.signum() <= 0) continue;
            // 分母仍是全部账户总支出；自有理财只从「钱给了谁」里剔除，不从分母剔除
            totalOutflow = totalOutflow.add(amount);
            if (FamilyFlowClassifier.isInvestmentCounterparty(counterparty)) continue;
            outflowByCounterparty.merge(counterparty, amount, BigDecimal::add);
        }
        if (totalOutflow.signum() <= 0) {
            return new SubjectConcentration(0, 0);
        }

        List<BigDecimal> amounts = new ArrayList<>(outflowByCounterparty.values());
        amounts.sort(Comparator.reverseOrder());
        BigDecimal top1 = amounts.get(0);
        BigDecimal top3 = BigDecimal.ZERO;
        for (int i = 0; i < Math.min(3, amounts.size()); i++) {
            top3 = top3.add(amounts.get(i));
        }
        BigDecimal hundred = BigDecimal.valueOf(100);
        return new SubjectConcentration(
                top3.multiply(hundred).divide(totalOutflow, 2, RoundingMode.HALF_UP).doubleValue(),
                top1.multiply(hundred).divide(totalOutflow, 2, RoundingMode.HALF_UP).doubleValue());
    }

    /** 主体口径资金集中度结果（百分数 0-100） */
    public static final class SubjectConcentration {
        public final double top3Rate;
        public final double top1Rate;

        SubjectConcentration(double top3Rate, double top1Rate) {
            this.top3Rate = top3Rate;
            this.top1Rate = top1Rate;
        }
    }

    /** 由强类型记录生成单个账户画像行（指标口径与 generateRow 完全一致） */
    private List<String> generateRowFromRecords(String targetName, String account,
                                                List<TransactionRecord> accountRecords, int index) {
        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        int transactionCount = 0;
        Set<String> relatedAccounts = new HashSet<>();
        Map<String, BigDecimal> counterpartyAmountMap = new LinkedHashMap<>();

        LocalDateTime firstTime = null;
        LocalDateTime lastTime = null;

        BigDecimal maxAmount = BigDecimal.ZERO;
        BigDecimal totalAmountSum = BigDecimal.ZERO;
        int largeAmountCount = 0;
        BigDecimal largeAmountThreshold = getLargeAmountThreshold();

        Set<LocalDate> activeDateSet = new HashSet<>();

        List<LocalDateTime> incomeTimes = new ArrayList<>();
        List<BigDecimal> incomeAmounts = new ArrayList<>();
        List<LocalDateTime> expenseTimes = new ArrayList<>();
        List<BigDecimal> expenseAmounts = new ArrayList<>();

        for (TransactionRecord record : accountRecords) {
            try {
                transactionCount++;

                BigDecimal amount = record.amount != null ? record.amount : BigDecimal.ZERO;
                totalAmountSum = totalAmountSum.add(amount.abs());

                if (amount.abs().compareTo(maxAmount) > 0) maxAmount = amount.abs();
                if (amount.abs().compareTo(largeAmountThreshold) > 0) largeAmountCount++;

                LocalDateTime time = record.time;

                if (time != null) {
                    if (firstTime == null || time.isBefore(firstTime)) firstTime = time;
                    if (lastTime == null || time.isAfter(lastTime)) lastTime = time;
                    activeDateSet.add(time.toLocalDate());
                }

                // 方向判定唯一出口：TransactionClassifier
                if (TransactionClassifier.isInflow(record)) {
                    totalIncome = totalIncome.add(amount.abs());
                    if (time != null) { incomeTimes.add(time); incomeAmounts.add(amount.abs()); }
                } else if (TransactionClassifier.isOutflow(record)) {
                    totalExpense = totalExpense.add(amount.abs());
                    if (time != null) { expenseTimes.add(time); expenseAmounts.add(amount.abs()); }
                }

                String counterparty = record.counterparty != null ? record.counterparty.trim() : "";
                // 自转账（对方为本人）不计入交易对手/关联账户
                if (!counterparty.isEmpty() && !counterparty.equals("-") && !counterparty.contains(targetName)) {
                    relatedAccounts.add(counterparty);
                    counterpartyAmountMap.merge(counterparty, amount.abs(), BigDecimal::add);
                }
            } catch (Exception ignored) {
            }
        }

        BigDecimal avgAmount = BigDecimal.ZERO;
        if (transactionCount > 0) {
            avgAmount = totalAmountSum.divide(new BigDecimal(transactionCount), 2, RoundingMode.HALF_UP);
        }

        double concentrationRate = 0.0;
        String top1Counterparty = "-";
        BigDecimal top1Amount = BigDecimal.ZERO;

        if (!counterpartyAmountMap.isEmpty() && totalAmountSum.compareTo(BigDecimal.ZERO) > 0) {
            List<Map.Entry<String, BigDecimal>> sortedEntries = counterpartyAmountMap.entrySet().stream()
                    .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                    .collect(Collectors.toList());

            top1Counterparty = sortedEntries.get(0).getKey();
            top1Amount = sortedEntries.get(0).getValue();

            BigDecimal topAmount = BigDecimal.ZERO;
            int topN = Math.min(3, sortedEntries.size());
            for (int i = 0; i < topN; i++) {
                topAmount = topAmount.add(sortedEntries.get(i).getValue());
            }
            concentrationRate = topAmount.divide(totalAmountSum, 4, RoundingMode.HALF_UP).doubleValue() * 100;
        }

        String riskLevel = "低";
        int riskScore = 0;
        BigDecimal netFlow = totalIncome.subtract(totalExpense);

        if (largeAmountCount > 5) riskScore += 4;
        else if (largeAmountCount > 2) riskScore += 3;
        else if (largeAmountCount > 0) riskScore += 2;

        if (netFlow.abs().compareTo(getNetFlowCritical()) > 0) riskScore += 4;
        else if (netFlow.abs().compareTo(getNetFlowHigh()) > 0) riskScore += 3;
        else if (netFlow.abs().compareTo(getNetFlowMedium()) > 0) riskScore += 2;

        if (concentrationRate > getConcentrationHigh()) riskScore += 3;
        else if (concentrationRate > getConcentrationMedium()) riskScore += 2;
        else if (concentrationRate > getConcentrationLow()) riskScore += 1;

        if (relatedAccounts.size() > getRelatedAccountsHigh()) riskScore += 3;
        else if (relatedAccounts.size() > getRelatedAccountsMedium()) riskScore += 2;
        else if (relatedAccounts.size() > getRelatedAccountsLow()) riskScore += 1;

        if (riskScore >= getRiskScoreHigh()) riskLevel = "高";
        else if (riskScore >= getRiskScoreMedium()) riskLevel = "中";

        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        String firstTimeStr = firstTime != null ? firstTime.format(dtf) : "-";
        String lastTimeStr = lastTime != null ? lastTime.format(dtf) : "-";
        String activeDaysStr = !activeDateSet.isEmpty() ? String.valueOf(activeDateSet.size()) : "-";

        String flowDirection = netFlow.compareTo(BigDecimal.ZERO) > 0 ? "净流入" :
                (netFlow.compareTo(BigDecimal.ZERO) < 0 ? "净流出" : "平衡");

        BigDecimal fastInOutAmount = BigDecimal.ZERO;
        // 支出按时间排序并做前缀和，收入侧二分查找窗口边界，避免收入×支出的 O(n²) 双重循环
        int expenseCount = expenseTimes.size();
        Integer[] expenseOrder = new Integer[expenseCount];
        for (int i = 0; i < expenseCount; i++) {
            expenseOrder[i] = i;
        }
        Arrays.sort(expenseOrder, (a, b) -> expenseTimes.get(a).compareTo(expenseTimes.get(b)));
        LocalDateTime[] sortedExpenseTimes = new LocalDateTime[expenseCount];
        BigDecimal[] expensePrefix = new BigDecimal[expenseCount + 1];
        expensePrefix[0] = BigDecimal.ZERO;
        for (int i = 0; i < expenseCount; i++) {
            int src = expenseOrder[i];
            sortedExpenseTimes[i] = expenseTimes.get(src);
            expensePrefix[i + 1] = expensePrefix[i].add(expenseAmounts.get(src));
        }
        for (int i = 0; i < incomeTimes.size(); i++) {
            LocalDateTime inTime = incomeTimes.get(i);
            BigDecimal inAmount = incomeAmounts.get(i);
            if (inAmount.compareTo(BigDecimal.ZERO) <= 0) continue;
            LocalDateTime windowEnd = inTime.plusHours(24);
            int from = lowerBound(sortedExpenseTimes, inTime);
            int to = upperBound(sortedExpenseTimes, windowEnd);
            BigDecimal outWithinWindow = expensePrefix[to].subtract(expensePrefix[from]);
            if (outWithinWindow.compareTo(inAmount.multiply(new BigDecimal("0.9"))) >= 0) {
                fastInOutAmount = fastInOutAmount.add(inAmount);
            }
        }
        String fastInOutStr = "-";
        if (totalIncome.compareTo(BigDecimal.ZERO) > 0) {
            double fastInOutRate = fastInOutAmount.divide(totalIncome, 4, RoundingMode.HALF_UP).doubleValue() * 100;
            fastInOutStr = String.format("%.1f%%", fastInOutRate);
        }

        return Arrays.asList(
                String.valueOf(index), account, String.valueOf(transactionCount),
                String.valueOf(relatedAccounts.size()), firstTimeStr, lastTimeStr, activeDaysStr,
                formatWithComma(totalIncome), formatWithComma(totalExpense),
                formatWithComma(netFlow), flowDirection,
                formatWithComma(maxAmount), formatWithComma(avgAmount),
                String.valueOf(largeAmountCount), String.format("%.2f%%", concentrationRate),
                top1Counterparty, formatWithComma(top1Amount), fastInOutStr, riskLevel, String.valueOf(riskScore));
    }

    /** 二分查找：首个时间 >= key 的下标 */
    private static int lowerBound(LocalDateTime[] times, LocalDateTime key) {
        int lo = 0, hi = times.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid].compareTo(key) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** 二分查找：首个时间 > key 的下标 */
    private static int upperBound(LocalDateTime[] times, LocalDateTime key) {
        int lo = 0, hi = times.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid].compareTo(key) <= 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private String formatWithComma(BigDecimal amount) {
        if (amount == null) return "0";
        java.text.DecimalFormat df = new java.text.DecimalFormat("#,##0.00");
        return df.format(amount);
    }
}
