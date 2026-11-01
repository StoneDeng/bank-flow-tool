package com.bankflow.annotation;

/**
 * 汇总流水核查标注记录
 * status ∈ verified(已核查) / attention(关注) / key(重点) / excluded(排除)
 */
public class AnnotationRecord {

    public static final String STATUS_VERIFIED = "verified";
    public static final String STATUS_ATTENTION = "attention";
    public static final String STATUS_KEY = "key";
    public static final String STATUS_EXCLUDED = "excluded";

    private String status;
    private String note;
    private String updatedTime;

    public AnnotationRecord() {
    }

    public AnnotationRecord(String status, String note, String updatedTime) {
        this.status = status;
        this.note = note;
        this.updatedTime = updatedTime;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getUpdatedTime() {
        return updatedTime;
    }

    public void setUpdatedTime(String updatedTime) {
        this.updatedTime = updatedTime;
    }
}
