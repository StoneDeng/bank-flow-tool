package com.bankflow.model;

/**
 * 公安部机动车违章信息单条记录。
 * 一行 = 一次违法记录；违法行为保留原始代码（不做中文映射）。
 */
public class TrafficViolationRecord {

    private String personName;        // 当事人
    private String licenseNo;         // 驾驶证号
    private String plateType;         // 号牌种类
    private String plateNumber;       // 号牌号码
    private String violationTime;     // 违法时间
    private String violationAddress;  // 违法地址
    private String processTime;       // 处理时间
    private String processOrg;        // 处理机关
    private String violationCode;     // 违法行为（代码原样保留）
    private String sourceFile;        // 来源文件

    public String getPersonName() { return personName; }
    public void setPersonName(String personName) { this.personName = personName; }

    public String getLicenseNo() { return licenseNo; }
    public void setLicenseNo(String licenseNo) { this.licenseNo = licenseNo; }

    public String getPlateType() { return plateType; }
    public void setPlateType(String plateType) { this.plateType = plateType; }

    public String getPlateNumber() { return plateNumber; }
    public void setPlateNumber(String plateNumber) { this.plateNumber = plateNumber; }

    public String getViolationTime() { return violationTime; }
    public void setViolationTime(String violationTime) { this.violationTime = violationTime; }

    public String getViolationAddress() { return violationAddress; }
    public void setViolationAddress(String violationAddress) { this.violationAddress = violationAddress; }

    public String getProcessTime() { return processTime; }
    public void setProcessTime(String processTime) { this.processTime = processTime; }

    public String getProcessOrg() { return processOrg; }
    public void setProcessOrg(String processOrg) { this.processOrg = processOrg; }

    public String getViolationCode() { return violationCode; }
    public void setViolationCode(String violationCode) { this.violationCode = violationCode; }

    public String getSourceFile() { return sourceFile; }
    public void setSourceFile(String sourceFile) { this.sourceFile = sourceFile; }
}
