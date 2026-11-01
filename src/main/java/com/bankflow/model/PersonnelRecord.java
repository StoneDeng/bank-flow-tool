package com.bankflow.model;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * 人事档案解析结果模型。
 * 对应手动上传的"人员基本信息_Xxx.xls"这类干部人事档案表，
 * 承载【基本信息 + 教育经历 + 简历履历 + 家庭成员】四部分结构化数据。
 * 供"人物画像分析 - 履历时间轴"子页签展示与叠加分析使用。
 */
public class PersonnelRecord {

    // ==================== 基本信息 ====================
    private String name = "";
    private String idCard = "";
    private String gender = "";
    private String birthDate = "";
    private String ethnicity = "";
    private String nativePlace = "";
    private String birthPlace = "";
    private String politicalStatus = "";   // 政治面貌（含入党时间）
    private String workStartDate = "";     // 参加工作时间
    private String joinBankDate = "";      // 来建行时间
    private String currentUnit = "";       // 工作单位
    private String currentPosition = "";   // 现任职务（含任职时间）
    private String positionLevel = "";     // 职务等级
    private String professionalTitle = ""; // 专业技术资格
    private String homeAddress = "";       // 家庭住址
    private String employeeNo = "";        // 员工编号
    private String reportDate = "";        // 制表日期

    // ==================== 结构化子表 ====================
    private final List<Education> educations = new ArrayList<>();
    private final List<ResumeEntry> resumeEntries = new ArrayList<>();
    private final List<FamilyMember> familyMembers = new ArrayList<>();

    // ==================== 内部类 ====================

    /** 教育经历 */
    public static class Education {
        public String level = "";    // 全日制教育 / 在职教育
        public String degree = "";   // 学历学位（如"大学本科 经济学学士"）
        public String school = "";   // 毕业院校系及专业（含起止时间）
    }

    /** 简历履历条目（时间轴节点） */
    public static class ResumeEntry {
        public YearMonth start;        // 起始年月，解析失败时为 null
        public YearMonth end;          // 结束年月，"至今"或解析失败时为 null
        public boolean ongoing = false;// 是否"至今"
        public String periodText = ""; // 起止时间原文（如"2013.07-2013.11"）
        public String unit = "";       // 单位
        public String position = "";   // 职务
        public String rawText = "";    // 整段清洗后的原文（兜底展示）
    }

    /** 家庭主要成员和重要社会关系 */
    public static class FamilyMember {
        public String relation = "";        // 称谓
        public String name = "";            // 姓名
        public String gender = "";          // 性别
        public String birth = "";           // 出生年月
        public String politicalStatus = ""; // 政治面貌
        public String unitAndPosition = ""; // 工作单位及职务
    }

    // ==================== getters / setters ====================

    public String getName() { return name; }
    public void setName(String name) { this.name = name != null ? name.trim() : ""; }

    public String getIdCard() { return idCard; }
    public void setIdCard(String idCard) { this.idCard = idCard != null ? idCard.trim() : ""; }

    public String getGender() { return gender; }
    public void setGender(String gender) { this.gender = gender != null ? gender.trim() : ""; }

    public String getBirthDate() { return birthDate; }
    public void setBirthDate(String birthDate) { this.birthDate = birthDate != null ? birthDate.trim() : ""; }

    public String getEthnicity() { return ethnicity; }
    public void setEthnicity(String ethnicity) { this.ethnicity = ethnicity != null ? ethnicity.trim() : ""; }

    public String getNativePlace() { return nativePlace; }
    public void setNativePlace(String nativePlace) { this.nativePlace = nativePlace != null ? nativePlace.trim() : ""; }

    public String getBirthPlace() { return birthPlace; }
    public void setBirthPlace(String birthPlace) { this.birthPlace = birthPlace != null ? birthPlace.trim() : ""; }

    public String getPoliticalStatus() { return politicalStatus; }
    public void setPoliticalStatus(String politicalStatus) { this.politicalStatus = politicalStatus != null ? politicalStatus.trim() : ""; }

    public String getWorkStartDate() { return workStartDate; }
    public void setWorkStartDate(String workStartDate) { this.workStartDate = workStartDate != null ? workStartDate.trim() : ""; }

    public String getJoinBankDate() { return joinBankDate; }
    public void setJoinBankDate(String joinBankDate) { this.joinBankDate = joinBankDate != null ? joinBankDate.trim() : ""; }

    public String getCurrentUnit() { return currentUnit; }
    public void setCurrentUnit(String currentUnit) { this.currentUnit = currentUnit != null ? currentUnit.trim() : ""; }

    public String getCurrentPosition() { return currentPosition; }
    public void setCurrentPosition(String currentPosition) { this.currentPosition = currentPosition != null ? currentPosition.trim() : ""; }

    public String getPositionLevel() { return positionLevel; }
    public void setPositionLevel(String positionLevel) { this.positionLevel = positionLevel != null ? positionLevel.trim() : ""; }

    public String getProfessionalTitle() { return professionalTitle; }
    public void setProfessionalTitle(String professionalTitle) { this.professionalTitle = professionalTitle != null ? professionalTitle.trim() : ""; }

    public String getHomeAddress() { return homeAddress; }
    public void setHomeAddress(String homeAddress) { this.homeAddress = homeAddress != null ? homeAddress.trim() : ""; }

    public String getEmployeeNo() { return employeeNo; }
    public void setEmployeeNo(String employeeNo) { this.employeeNo = employeeNo != null ? employeeNo.trim() : ""; }

    public String getReportDate() { return reportDate; }
    public void setReportDate(String reportDate) { this.reportDate = reportDate != null ? reportDate.trim() : ""; }

    public List<Education> getEducations() { return educations; }
    public List<ResumeEntry> getResumeEntries() { return resumeEntries; }
    public List<FamilyMember> getFamilyMembers() { return familyMembers; }
}
