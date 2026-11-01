package com.bankflow.model;

import java.math.BigDecimal;

/**
 * 个税申报收入单月记录（来自"个人所得税-收入纳税明细"）。
 * 用作「收支缺口审计」的官方合法收入基线。
 */
public class TaxIncomeRecord {

    private String subjectName;   // 申报主体姓名
    private int year;             // 所得年度
    private int month;            // 所得月份（1-12，未知为 0）
    private BigDecimal amount;    // 收入额（元）
    private String employer;      // 扣缴义务人
    private String sourceFile;    // 来源文件名

    public TaxIncomeRecord() {
    }

    public TaxIncomeRecord(String subjectName, int year, int month, BigDecimal amount, String employer, String sourceFile) {
        this.subjectName = subjectName;
        this.year = year;
        this.month = month;
        this.amount = amount != null ? amount : BigDecimal.ZERO;
        this.employer = employer;
        this.sourceFile = sourceFile;
    }

    public String getSubjectName() { return subjectName; }
    public void setSubjectName(String subjectName) { this.subjectName = subjectName; }

    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }

    public int getMonth() { return month; }
    public void setMonth(int month) { this.month = month; }

    public BigDecimal getAmount() { return amount != null ? amount : BigDecimal.ZERO; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getEmployer() { return employer; }
    public void setEmployer(String employer) { this.employer = employer; }

    public String getSourceFile() { return sourceFile; }
    public void setSourceFile(String sourceFile) { this.sourceFile = sourceFile; }
}
