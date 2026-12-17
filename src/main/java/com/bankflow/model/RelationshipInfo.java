package com.bankflow.model;

import java.util.ArrayList;
import java.util.Arrays;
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
    private String plateNumber;       // 关联车牌号（同车违章等结构化字段，可为null）
    private String plateType;         // 号牌种类（可为null）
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

    public String getPlateNumber() { return plateNumber; }
    public void setPlateNumber(String plateNumber) { this.plateNumber = plateNumber; }

    public String getPlateType() { return plateType; }
    public void setPlateType(String plateType) { this.plateType = plateType; }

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

    /**
     * 近亲属关系白名单：只用于交易分类里的「家庭往来」。
     * 姨、姑、叔、伯、舅、侄、甥、朋友等不计入；关系缺失时保留原口径（视为家庭关系）。
     */
    private static final Set<String> CLOSE_RELATIONS = new HashSet<>(Arrays.asList(
            "配偶", "夫", "妻", "丈夫", "妻子",
            "父", "母", "父亲", "母亲", "父母",
            "子", "女", "儿子", "女儿", "子女",
            "兄", "弟", "姐", "妹", "兄弟", "姐妹",
            "妻弟", "妻妹", "妻兄", "妻姐", "夫弟", "夫妹", "夫兄", "夫姐",
            "祖父", "祖母", "外祖父", "外祖母", "爷爷", "奶奶", "姥爷", "姥姥",
            "孙", "孙女", "孙子", "外孙", "外孙女"
    ));

    public static boolean isCloseRelative(String relation) {
        if (relation == null) return true;
        String r = relation.replaceAll("\\s+", "").trim();
        if (r.isEmpty()) return true;
        return CLOSE_RELATIONS.contains(r);
    }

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
