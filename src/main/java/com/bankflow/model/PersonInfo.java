package com.bankflow.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 目标人员信息模型
 * 从多源数据中提取的人物统一表示
 */
public class PersonInfo {
    private String name;              // 姓名（必填）
    private String idCard;            // 身份证号（可选）
    private String phone;             // 手机号（可选）
    private Set<String> dataSources;  // 数据来源
    private int recordCount;          // 出现次数
    private Map<String, Object> attributes; // 扩展属性（职务、单位等）

    public PersonInfo(String name) {
        this.name = name;
        this.dataSources = new HashSet<>();
        this.recordCount = 0;
        this.attributes = new HashMap<>();
    }

    public PersonInfo(String name, String idCard) {
        this(name);
        this.idCard = idCard;
    }

    public PersonInfo(String name, String idCard, String phone) {
        this(name, idCard);
        this.phone = phone;
    }

    // 合并另一个PersonInfo的信息（去重用）
    public void merge(PersonInfo other) {
        if (other.idCard != null && !other.idCard.isEmpty()) {
            // 同名不同人：优先保留与已知出生日期一致的证件号，避免同名他人账户的证件号覆盖主体
            String knownBirth = birthDigits(this);
            if (knownBirth == null) knownBirth = birthDigits(other);
            boolean currentMatches = idMatchesBirth(this.idCard, knownBirth);
            boolean incomingMatches = idMatchesBirth(other.idCard, knownBirth);
            if (this.idCard == null || this.idCard.isEmpty()
                    || (incomingMatches && !currentMatches)) {
                this.idCard = other.idCard;
            }
        }
        if (other.phone != null && !other.phone.isEmpty()) {
            this.phone = other.phone;
        }
        this.dataSources.addAll(other.dataSources);
        this.recordCount += other.recordCount;
        // 合并扩展属性
        for (Map.Entry<String, Object> entry : other.attributes.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            
            // 如果两个都是List，合并去重
            if (this.attributes.containsKey(key)) {
                Object existing = this.attributes.get(key);
                if (existing instanceof List && value instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<Object> existingList = (List<Object>) existing;
                    @SuppressWarnings("unchecked")
                    List<Object> newList = (List<Object>) value;
                    for (Object item : newList) {
                        if (!existingList.contains(item)) {
                            existingList.add(item);
                        }
                    }
                } else {
                    // 非List类型或类型不匹配，保留已有值（putIfAbsent语义）
                    this.attributes.putIfAbsent(key, value);
                }
            } else {
                this.attributes.put(key, value);
            }
        }
    }

    /** 取出生日期数字（支持 1968-03-07 / 1968.03.07 / 1968/03/07） */
    private static String birthDigits(PersonInfo p) {
        Object v = p.attributes.get("出生日期");
        if (v == null) v = p.attributes.get("birthDate");
        if (v == null) return null;
        String digits = String.valueOf(v).replaceAll("[^0-9]", "");
        return digits.length() >= 8 ? digits.substring(0, 8) : null;
    }

    /** 证件号第 7-14 位是否为指定出生日期 */
    private static boolean idMatchesBirth(String idCard, String birthDigits) {
        return idCard != null && idCard.length() >= 14 && birthDigits != null
                && birthDigits.equals(idCard.substring(6, 14));
    }

    // 扩展属性操作
    public void setAttribute(String key, Object value) {
        this.attributes.put(key, value);
    }

    public Object getAttribute(String key) {
        return this.attributes.get(key);
    }

    public String getAttributeAsString(String key) {
        Object value = this.attributes.get(key);
        return value != null ? value.toString() : null;
    }

    public Map<String, Object> getAttributes() {
        return this.attributes;
    }

    public void addDataSource(String source) {
        this.dataSources.add(source);
    }

    public void incrementRecordCount() {
        this.recordCount++;
    }

    // Getters and Setters
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getIdCard() { return idCard; }
    public void setIdCard(String idCard) { this.idCard = idCard; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public Set<String> getDataSources() { return dataSources; }
    public void setDataSources(Set<String> dataSources) { this.dataSources = dataSources; }

    public int getRecordCount() { return recordCount; }
    public void setRecordCount(int recordCount) { this.recordCount = recordCount; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PersonInfo that = (PersonInfo) o;
        // 按姓名+身份证号去重（身份证号可能为空）
        if (idCard != null && !idCard.isEmpty() && that.idCard != null && !that.idCard.isEmpty()) {
            return Objects.equals(idCard, that.idCard);
        }
        return Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        // 身份证号优先，姓名为辅
        if (idCard != null && !idCard.isEmpty()) {
            return Objects.hash(idCard);
        }
        return Objects.hash(name);
    }

    @Override
    public String toString() {
        return name;
    }
}
