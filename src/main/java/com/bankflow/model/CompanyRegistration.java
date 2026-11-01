package com.bankflow.model;

/**
 * 企业登记信息（市场监管总局统一社会信用代码定向查询）
 * 对应目录：市场监管总局统一社会信用代码（定向查询）
 * 文件名格式：企业名称_信用代码_案件号_统一社会信用代码.xlsx
 * Sheet 为单表结构：表头行 + 数据行（同一企业可能出现重复行，需合并去重）
 */
public class CompanyRegistration {

    private String name;             // 机构名称
    private String creditCode;       // 统一社会信用代码
    private String regNumber;        // 注册号
    private String legalRep;         // 法定代表人
    private String regCapital;       // 注册资本（原始文本，如 1000.000000）
    private String capitalCurrency;  // 注册资本币种
    private String paidInCapital;    // 实收资本
    private String establishDate;    // 成立日期
    private String businessScope;    // 经营范围
    private String periodFrom;       // 经营期限起
    private String periodTo;         // 经营期限止
    private String status;           // 经营状态
    private String regAuthority;     // 登记机关
    private String address;          // 机构地址

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCreditCode() { return creditCode; }
    public void setCreditCode(String creditCode) { this.creditCode = creditCode; }
    public String getRegNumber() { return regNumber; }
    public void setRegNumber(String regNumber) { this.regNumber = regNumber; }
    public String getLegalRep() { return legalRep; }
    public void setLegalRep(String legalRep) { this.legalRep = legalRep; }
    public String getRegCapital() { return regCapital; }
    public void setRegCapital(String regCapital) { this.regCapital = regCapital; }
    public String getCapitalCurrency() { return capitalCurrency; }
    public void setCapitalCurrency(String capitalCurrency) { this.capitalCurrency = capitalCurrency; }
    public String getPaidInCapital() { return paidInCapital; }
    public void setPaidInCapital(String paidInCapital) { this.paidInCapital = paidInCapital; }
    public String getEstablishDate() { return establishDate; }
    public void setEstablishDate(String establishDate) { this.establishDate = establishDate; }
    public String getBusinessScope() { return businessScope; }
    public void setBusinessScope(String businessScope) { this.businessScope = businessScope; }
    public String getPeriodFrom() { return periodFrom; }
    public void setPeriodFrom(String periodFrom) { this.periodFrom = periodFrom; }
    public String getPeriodTo() { return periodTo; }
    public void setPeriodTo(String periodTo) { this.periodTo = periodTo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRegAuthority() { return regAuthority; }
    public void setRegAuthority(String regAuthority) { this.regAuthority = regAuthority; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    /**
     * 合并另一条的非空字段（同一企业重复行/多文件时互补）
     */
    public void mergeFrom(CompanyRegistration other) {
        if (other == null) return;
        if (isEmpty(creditCode)) creditCode = other.creditCode;
        if (isEmpty(regNumber)) regNumber = other.regNumber;
        if (isEmpty(legalRep)) legalRep = other.legalRep;
        if (isEmpty(regCapital)) regCapital = other.regCapital;
        if (isEmpty(capitalCurrency)) capitalCurrency = other.capitalCurrency;
        if (isEmpty(paidInCapital)) paidInCapital = other.paidInCapital;
        if (isEmpty(establishDate)) establishDate = other.establishDate;
        if (isEmpty(businessScope)) businessScope = other.businessScope;
        if (isEmpty(periodFrom)) periodFrom = other.periodFrom;
        if (isEmpty(periodTo)) periodTo = other.periodTo;
        if (isEmpty(status)) status = other.status;
        if (isEmpty(regAuthority)) regAuthority = other.regAuthority;
        if (isEmpty(address)) address = other.address;
    }

    private static boolean isEmpty(String s) { return s == null || s.trim().isEmpty(); }

    /** 与 TransactionRecord.cleanName 口径一致的名称清洗，用于按名称索引 */
    public static String cleanName(String s) {
        return s == null ? "" : s.trim().replaceAll("[\\s\\u3000\\u200B]+", "");
    }
}
