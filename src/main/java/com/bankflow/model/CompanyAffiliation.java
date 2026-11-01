package com.bankflow.model;

/**
 * 人企任职关系：一个人在某家企业担任法定代表人 / 股东 / 高管。
 * 用于「人员 → 关联企业」和「企业 → 关联自然人」的双向挂载。
 */
public class CompanyAffiliation {

    public static final String ROLE_LEGAL_REP = "法定代表人";
    public static final String ROLE_SHAREHOLDER = "股东";
    public static final String ROLE_EXECUTIVE = "高管";

    private final String companyName;
    private final String personName;
    private final String role;
    private final String detail;   // 职务原文 / 出资详情，可为空
    private final String idCard;   // 关联人身份证号，可为空

    public CompanyAffiliation(String companyName, String personName, String role, String detail, String idCard) {
        this.companyName = companyName;
        this.personName = personName;
        this.role = role;
        this.detail = detail == null ? "" : detail;
        this.idCard = idCard;
    }

    public String getCompanyName() { return companyName; }
    public String getPersonName() { return personName; }
    public String getRole() { return role; }
    public String getDetail() { return detail; }
    public String getIdCard() { return idCard; }

    /** 角色优先级：法定代表人 &gt; 股东 &gt; 高管，用于排序 */
    public int getRoleRank() {
        if (ROLE_LEGAL_REP.equals(role)) return 0;
        if (ROLE_SHAREHOLDER.equals(role)) return 1;
        return 2;
    }
}
