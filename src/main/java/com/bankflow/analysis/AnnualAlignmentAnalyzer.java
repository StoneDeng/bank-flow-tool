package com.bankflow.analysis;

import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.TransactionClassifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * 按自然年对齐「本人流水流入」与「个税申报收入」。
 * <p>
 * 输出既可被报告直接调用，也可被界面/结论模块调用。
 * 当前流入口径为本人账户贷方发生额合计，含内部划转与理财赎回，尚未剔除；
 * 内部划转归并（本方账号归并）完成后需重算。
 */
public final class AnnualAlignmentAnalyzer {

    private AnnualAlignmentAnalyzer() {}

    /** 说明当前口径，避免调用方误读 */
    public static final String BASIS_NOTE =
            "流入=本人账户贷方发生额合计（含内部划转、理财赎回，尚未剔除，待内部划转归并后重算）；"
            + "申报=个人所得税收入纳税明细的申报收入额；按自然年对齐，未做月份错配调整。";

    /** 单年行 */
    public static class YearRow {
        public int year;
        public BigDecimal inflow = BigDecimal.ZERO;
        public BigDecimal taxIncome = BigDecimal.ZERO;
        public BigDecimal diff = BigDecimal.ZERO;
        public BigDecimal multiple;          // 申报为 0 时为 null
        public int inflowCount;
        public int taxRecordCount;

        public BigDecimal getInflow() { return inflow; }
        public BigDecimal getTaxIncome() { return taxIncome; }
        public BigDecimal getDiff() { return diff; }
        public BigDecimal getMultiple() { return multiple; }
        public int getYear() { return year; }
        public int getInflowCount() { return inflowCount; }
        public int getTaxRecordCount() { return taxRecordCount; }
    }

    /** 自某年起累计行（到流水末年） */
    public static class CumulativeRow {
        public int startYear;
        public int endYear;
        public BigDecimal inflow = BigDecimal.ZERO;
        public BigDecimal taxIncome = BigDecimal.ZERO;
        public BigDecimal diff = BigDecimal.ZERO;
        public BigDecimal multiple;
        public int inflowCount;
        public int taxRecordCount;

        public int getStartYear() { return startYear; }
        public int getEndYear() { return endYear; }
        public BigDecimal getInflow() { return inflow; }
        public BigDecimal getTaxIncome() { return taxIncome; }
        public BigDecimal getDiff() { return diff; }
        public BigDecimal getMultiple() { return multiple; }
        public int getInflowCount() { return inflowCount; }
        public int getTaxRecordCount() { return taxRecordCount; }
    }

    /** 分析结果 */
    public static class Result {
        public String subject;
        public int firstFlowYear = -1;
        public int lastFlowYear = -1;
        public boolean hasTaxData;
        public final List<YearRow> years = new ArrayList<>();
        public final List<CumulativeRow> cumulative = new ArrayList<>();
        public String basisNote = BASIS_NOTE;

        /** 取指定起算年的累计行；没有该起算年时返回 null */
        public CumulativeRow from(int startYear) {
            for (CumulativeRow row : cumulative) {
                if (row.startYear == startYear) return row;
            }
            return null;
        }

        public YearRow year(int year) {
            for (YearRow row : years) {
                if (row.year == year) return row;
            }
            return null;
        }
    }

    /**
     * 从结果存储直接计算（主体取 targetPerson，流水取按主体过滤后的去重流水）。
     */
    public static Result analyze(AnalysisResultStore store) {
        if (store == null) return analyze("", Collections.emptyList(), Collections.emptyList());
        String subject = store.getTargetPerson();
        List<TransactionRecord> records = DataFilterUtil.filterRecordsByName(
                store.getDeduplicatedTransactions(), subject);
        return analyze(subject, records, store.getTaxIncomeRecords());
    }

    /**
     * @param subject        分析主体姓名
     * @param records        该主体流水（若未按主体过滤，本方法会再按姓名过滤一次）
     * @param taxIncomes     个税申报月度收入（全量，内部按姓名过滤）
     */
    public static Result analyze(String subject, List<TransactionRecord> records,
                                 List<TaxIncomeRecord> taxIncomes) {
        Result result = new Result();
        String subjectName = subject == null ? "" : subject.trim();
        result.subject = subjectName;

        Map<Integer, YearRow> yearMap = new TreeMap<>();
        Map<Integer, BigDecimal> taxByYear = new TreeMap<>();
        Map<Integer, Integer> taxCountByYear = new HashMap<>();

        // 1) 流水流入按年归集
        if (records != null) {
            for (TransactionRecord r : records) {
                if (r == null || r.time == null) continue;
                if (!subjectName.isEmpty() && r.name != null && !r.name.trim().isEmpty()
                        && !subjectName.equals(r.name.trim())) {
                    continue;
                }
                if (!TransactionClassifier.isInflow(r)) continue;
                BigDecimal amount = TransactionClassifier.amountAbs(r);
                if (amount.compareTo(BigDecimal.ZERO) <= 0) continue;
                int year = r.time.getYear();
                YearRow row = yearMap.computeIfAbsent(year, k -> newRow(k));
                row.inflow = row.inflow.add(amount);
                row.inflowCount++;
            }
        }

        // 2) 个税申报按年归集
        if (taxIncomes != null) {
            for (TaxIncomeRecord t : taxIncomes) {
                if (t == null || t.getYear() <= 0) continue;
                if (!subjectName.isEmpty() && !subjectName.equals(clean(t.getSubjectName()))) continue;
                BigDecimal amount = t.getAmount() != null ? t.getAmount() : BigDecimal.ZERO;
                if (amount.compareTo(BigDecimal.ZERO) == 0) continue;
                result.hasTaxData = true;
                taxByYear.merge(t.getYear(), amount, BigDecimal::add);
                taxCountByYear.merge(t.getYear(), 1, Integer::sum);
            }
        }
        for (Map.Entry<Integer, BigDecimal> e : taxByYear.entrySet()) {
            YearRow row = yearMap.computeIfAbsent(e.getKey(), k -> newRow(k));
            row.taxIncome = e.getValue();
            row.taxRecordCount = taxCountByYear.getOrDefault(e.getKey(), 0);
        }

        // 3) 补齐首末之间的空年，保证累计区间连续
        if (!yearMap.isEmpty()) {
            result.firstFlowYear = Collections.min(yearMap.keySet());
            result.lastFlowYear = Collections.max(yearMap.keySet());
            for (int y = result.firstFlowYear; y <= result.lastFlowYear; y++) {
                yearMap.computeIfAbsent(y, k -> newRow(k));
            }
        }
        for (YearRow row : yearMap.values()) {
            row.diff = row.inflow.subtract(row.taxIncome);
            row.multiple = ratio(row.inflow, row.taxIncome);
            result.years.add(row);
        }

        // 4) 自每个有申报数据的年份起累计到末年的可比区间
        for (YearRow start : result.years) {
            if (start.taxIncome.compareTo(BigDecimal.ZERO) <= 0) continue;
            CumulativeRow cum = new CumulativeRow();
            cum.startYear = start.year;
            cum.endYear = result.lastFlowYear;
            for (YearRow row : result.years) {
                if (row.year < start.year) continue;
                cum.inflow = cum.inflow.add(row.inflow);
                cum.taxIncome = cum.taxIncome.add(row.taxIncome);
                cum.inflowCount += row.inflowCount;
                cum.taxRecordCount += row.taxRecordCount;
            }
            cum.diff = cum.inflow.subtract(cum.taxIncome);
            cum.multiple = ratio(cum.inflow, cum.taxIncome);
            result.cumulative.add(cum);
        }
        return result;
    }

    private static YearRow newRow(int year) {
        YearRow row = new YearRow();
        row.year = year;
        return row;
    }

    private static BigDecimal ratio(BigDecimal inflow, BigDecimal tax) {
        if (tax == null || tax.compareTo(BigDecimal.ZERO) == 0) return null;
        return inflow.divide(tax, 2, RoundingMode.HALF_UP);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").trim();
    }
}
