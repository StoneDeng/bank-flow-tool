package com.bankflow.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 关系信息模型
 * 表示两人之间的关联关系
 */
public class RelationshipInfo {
    private String fromPerson;        // 主体人（目标人员）
    private String toPerson;          // 关联人
    private String idCard;            // 关联人身份证号（用于同名区分，可为null）
    private String relationshipType;  // 关系类型（同车、转账、住宿…）
    private int strength;             // 关系强度（数值越大关系越密切）
    private int evidenceCount;        // 证据条数
    private Set<String> dataSources;  // 数据来源
    private Map<String, Object> details;  // 扩展详情（车号牌、案件号等）
    private List<Map<String, Object>> recordList;  // 多条明细记录（如快递往来明细）

    public RelationshipInfo(String fromPerson, String toPerson, String relationshipType) {
        this.fromPerson = fromPerson;
        this.toPerson = toPerson;
        this.relationshipType = relationshipType;
        this.strength = 0;
        this.evidenceCount = 0;
        this.dataSources = new HashSet<>();
        this.details = new HashMap<>();
        this.recordList = new ArrayList<>();
    }

    public RelationshipInfo(String fromPerson, String toPerson, String relationshipType, int strength) {
        this(fromPerson, toPerson, relationshipType);
        this.strength = strength;
    }

    // 合并另一条关系（同类型关系累加）
    public void merge(RelationshipInfo other) {
        this.strength += other.strength;
        this.evidenceCount += other.evidenceCount;
        this.dataSources.addAll(other.dataSources);
    }

    public void addDataSource(String source) {
        this.dataSources.add(source);
    }

    public void incrementEvidence() {
        this.evidenceCount++;
    }

    // Getters and Setters
    public String getFromPerson() { return fromPerson; }
    public void setFromPerson(String fromPerson) { this.fromPerson = fromPerson; }

    public String getToPerson() { return toPerson; }
    public void setToPerson(String toPerson) { this.toPerson = toPerson; }

    public String getIdCard() { return idCard; }
    public void setIdCard(String idCard) { this.idCard = idCard; }

    public String getRelationshipType() { return relationshipType; }
    public void setRelationshipType(String relationshipType) { this.relationshipType = relationshipType; }

    public int getStrength() { return strength; }
    public void setStrength(int strength) { this.strength = strength; }

    public int getEvidenceCount() { return evidenceCount; }
    public void setEvidenceCount(int evidenceCount) { this.evidenceCount = evidenceCount; }

    public Set<String> getDataSources() { return dataSources; }
    public void setDataSources(Set<String> dataSources) { this.dataSources = dataSources; }

    public Map<String, Object> getDetails() { return details; }
    public void setDetails(Map<String, Object> details) { this.details = details; }
    public void putDetail(String key, Object value) { if (this.details == null) this.details = new HashMap<>(); this.details.put(key, value); }

    public List<Map<String, Object>> getRecordList() { return recordList; }
    public void addRecord(Map<String, Object> record) { if (this.recordList == null) this.recordList = new ArrayList<>(); this.recordList.add(record); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        RelationshipInfo that = (RelationshipInfo) o;
        return Objects.equals(fromPerson, that.fromPerson) &&
               Objects.equals(toPerson, that.toPerson) &&
               Objects.equals(relationshipType, that.relationshipType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fromPerson, toPerson, relationshipType);
    }

    @Override
    public String toString() {
        return fromPerson + " → " + toPerson + (idCard != null && !idCard.isEmpty() ? "[" + idCard.substring(Math.max(0, idCard.length() - 4)) + "]" : "") + " (" + relationshipType + ", 强度:" + strength + ")";
    }
}
