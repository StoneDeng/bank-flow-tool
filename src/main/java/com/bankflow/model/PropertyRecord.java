package com.bankflow.model;

import java.math.BigDecimal;

/**
 * 房产信息模型
 */
public class PropertyRecord {
    private String ownerName;         // 产权人姓名
    private String ownerIdCard;       // 产权人身份证号
    private String location;          // 房地坐落
    private BigDecimal area;          // 建筑面积(平方米)
    private String purpose;           // 规划用途
    private String propertyType;      // 房屋性质
    private String status;            // 权属状态
    private String registerDate;      // 登记时间
    private BigDecimal transactionAmount; // 交易金额(万元)
    private String coOwnership;       // 共有情况
    private String coOwnerName;       // 共有人名称
    private String certificateNo;     // 不动产权证号
    private String unitNo;            // 不动产单元号（跨"房地产权/预告登记"识别同一单元）
    private String sheetType;         // 来源sheet（房地产权/预告登记）

    public String getUnitNo() { return unitNo; }
    public void setUnitNo(String unitNo) { this.unitNo = unitNo; }

    /** 权利人归一化键（去空白） */
    public String ownerKey() {
        return normalize(ownerName);
    }

    /**
     * 单元归一化键：优先不动产单元号，其次权证号，最后用坐落+面积兜底。
     * 同一单元被"房地产权"和"预告登记"各记一次时，单元号相同 → 只算一套。
     */
    public String unitKey() {
        String unit = normalize(unitNo);
        if (!unit.isEmpty()) return unit;
        String cert = normalize(certificateNo);
        if (!cert.isEmpty()) return cert;
        return normalize(location) + "|" + (area == null ? "" : area.stripTrailingZeros().toPlainString());
    }

    /** 权利人 + 单元 的全局去重键 */
    public String dedupKey() {
        return ownerKey() + "#" + unitKey();
    }

    private static String normalize(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").trim();
    }

    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
    public String getOwnerIdCard() { return ownerIdCard; }
    public void setOwnerIdCard(String ownerIdCard) { this.ownerIdCard = ownerIdCard; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }
    public BigDecimal getArea() { return area; }
    public void setArea(BigDecimal area) { this.area = area; }
    public String getPurpose() { return purpose; }
    public void setPurpose(String purpose) { this.purpose = purpose; }
    public String getPropertyType() { return propertyType; }
    public void setPropertyType(String propertyType) { this.propertyType = propertyType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRegisterDate() { return registerDate; }
    public void setRegisterDate(String registerDate) { this.registerDate = registerDate; }
    public BigDecimal getTransactionAmount() { return transactionAmount; }
    public void setTransactionAmount(BigDecimal transactionAmount) { this.transactionAmount = transactionAmount; }
    public String getCoOwnership() { return coOwnership; }
    public void setCoOwnership(String coOwnership) { this.coOwnership = coOwnership; }
    public String getCoOwnerName() { return coOwnerName; }
    public void setCoOwnerName(String coOwnerName) { this.coOwnerName = coOwnerName; }
    public String getCertificateNo() { return certificateNo; }
    public void setCertificateNo(String certificateNo) { this.certificateNo = certificateNo; }
    public String getSheetType() { return sheetType; }
    public void setSheetType(String sheetType) { this.sheetType = sheetType; }
}
