package com.bankflow.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 交易对方关联关系模型
 * 统一表示银行流水交易对方和多源数据中的关联人
 */
public class CounterpartyRelation {
    private String toPerson;          // 关联人姓名
    private String idCard;            // 关联人身份证号（用于同名区分，可为null）
    private String relationshipType;  // 关系类型（资金往来/同车/同住/...）
    private int txCount;              // 交互次数
    private double totalAmount;       // 涉及金额（非资金类为0）
    private double inAmount;          // 转入金额
    private double outAmount;         // 转出金额
    private String direction;         // 方向（转出/转入/双向）
    private String dataSource;        // 数据来源（银行流水/同车违章/...）
    private String suspicionLevel;    // 可疑度（高/中/低，可为null）
    private String evidenceDetail;    // 多源证据详情（如"同车5次"，可为null）
    private List<Map<String, Object>> violationDetails;  // 违章明细列表（车号牌、案件号等）
    private String familyRelation;     // 家庭关系（配偶/子女/父母等，非家庭成员为null）
    private String firstTime;          // 首次交易时间
    private String lastTime;           // 末次交易时间
    private String notes;              // 办案备注（人工手写，Gson自动持久化）

    public CounterpartyRelation(String toPerson, String relationshipType, String dataSource) {
        this.toPerson = toPerson;
        this.relationshipType = relationshipType;
        this.dataSource = dataSource;
        this.txCount = 0;
        this.totalAmount = 0;
        this.inAmount = 0;
        this.outAmount = 0;
        this.direction = "双向";
    }

    // 合并另一条关系（同类型关系累加）
    public void merge(CounterpartyRelation other) {
        this.txCount += other.txCount;
        this.totalAmount += other.totalAmount;
        this.inAmount += other.inAmount;
        this.outAmount += other.outAmount;
        // 更新方向
        if (this.inAmount > 0 && this.outAmount > 0) {
            this.direction = "双向";
        } else if (this.inAmount > 0) {
            this.direction = "转入";
        } else if (this.outAmount > 0) {
            this.direction = "转出";
        }
        // 合并时间范围
        if (other.firstTime != null && !other.firstTime.isEmpty()) {
            if (this.firstTime == null || other.firstTime.compareTo(this.firstTime) < 0) {
                this.firstTime = other.firstTime;
            }
        }
        if (other.lastTime != null && !other.lastTime.isEmpty()) {
            if (this.lastTime == null || other.lastTime.compareTo(this.lastTime) > 0) {
                this.lastTime = other.lastTime;
            }
        }
    }

    public void addTransaction(double amount, boolean isIncoming) {
        addTransaction(amount, isIncoming, null);
    }

    public void addTransaction(double amount, boolean isIncoming, String timeStr) {
        this.txCount++;
        this.totalAmount += amount;
        if (isIncoming) {
            this.inAmount += amount;
        } else {
            this.outAmount += amount;
        }
        // 更新方向
        if (this.inAmount > 0 && this.outAmount > 0) {
            this.direction = "双向";
        } else if (this.inAmount > 0) {
            this.direction = "转入";
        } else if (this.outAmount > 0) {
            this.direction = "转出";
        }
        // 更新时间范围
        if (timeStr != null && !timeStr.isEmpty()) {
            if (firstTime == null || timeStr.compareTo(firstTime) < 0) firstTime = timeStr;
            if (lastTime == null || timeStr.compareTo(lastTime) > 0) lastTime = timeStr;
        }
    }

    // Getters and Setters
    public String getToPerson() { return toPerson; }
    public void setToPerson(String toPerson) { this.toPerson = toPerson; }

    public String getIdCard() { return idCard; }
    public void setIdCard(String idCard) { this.idCard = idCard; }

    public String getRelationshipType() { return relationshipType; }
    public void setRelationshipType(String relationshipType) { this.relationshipType = relationshipType; }

    public int getTxCount() { return txCount; }
    public void setTxCount(int txCount) { this.txCount = txCount; }

    public double getTotalAmount() { return totalAmount; }
    public void setTotalAmount(double totalAmount) { this.totalAmount = totalAmount; }

    public double getInAmount() { return inAmount; }
    public void setInAmount(double inAmount) { this.inAmount = inAmount; }

    public double getOutAmount() { return outAmount; }
    public void setOutAmount(double outAmount) { this.outAmount = outAmount; }

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }

    public String getSuspicionLevel() { return suspicionLevel; }
    public void setSuspicionLevel(String suspicionLevel) { this.suspicionLevel = suspicionLevel; }

    public String getEvidenceDetail() { return evidenceDetail; }
    public void setEvidenceDetail(String evidenceDetail) { this.evidenceDetail = evidenceDetail; }
    // 追加证据详情（去重追加）
    public void appendEvidenceDetail(String detail) {
        if (detail == null || detail.isEmpty()) return;
        if (this.evidenceDetail == null || this.evidenceDetail.isEmpty()) {
            this.evidenceDetail = detail;
        } else if (!this.evidenceDetail.contains(detail)) {
            this.evidenceDetail += "；" + detail;
        }
    }

    public String getFamilyRelation() { return familyRelation; }
    public void setFamilyRelation(String familyRelation) { this.familyRelation = familyRelation; }

    public String getFirstTime() { return firstTime; }
    public void setFirstTime(String firstTime) { this.firstTime = firstTime; }

    public String getLastTime() { return lastTime; }
    public void setLastTime(String lastTime) { this.lastTime = lastTime; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public List<Map<String, Object>> getViolationDetails() { return violationDetails; }
    public void setViolationDetails(List<Map<String, Object>> violationDetails) { this.violationDetails = violationDetails; }
    public void addViolationDetail(Map<String, Object> detail) {
        if (this.violationDetails == null) this.violationDetails = new ArrayList<>();
        this.violationDetails.add(detail);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        CounterpartyRelation that = (CounterpartyRelation) o;
        return Objects.equals(toPerson, that.toPerson) &&
               Objects.equals(relationshipType, that.relationshipType) &&
               Objects.equals(dataSource, that.dataSource);
    }

    @Override
    public int hashCode() {
        return Objects.hash(toPerson, relationshipType, dataSource);
    }

    @Override
    public String toString() {
        return toPerson + " (" + relationshipType + ", " + txCount + "笔, " + 
               String.format("%.2f", totalAmount) + "元, " + direction + ")";
    }
}
