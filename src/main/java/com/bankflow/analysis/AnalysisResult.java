package com.bankflow.analysis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一分析结果
 */
public class AnalysisResult {
    
    private String analyzerName;
    private int recordCount;
    private BigDecimal totalAmount;
    private List<List<String>> exportData;
    private Map<String, Object> metadata;
    private String summary;
    
    public AnalysisResult() {
        this.exportData = new ArrayList<>();
        this.metadata = new HashMap<>();
    }
    
    public AnalysisResult(String analyzerName) {
        this.analyzerName = analyzerName;
        this.exportData = new ArrayList<>();
        this.metadata = new HashMap<>();
    }
    
    public String getAnalyzerName() {
        return analyzerName;
    }
    
    public void setAnalyzerName(String analyzerName) {
        this.analyzerName = analyzerName;
    }
    
    public int getRecordCount() {
        return recordCount;
    }
    
    public void setRecordCount(int recordCount) {
        this.recordCount = recordCount;
    }
    
    public BigDecimal getTotalAmount() {
        return totalAmount;
    }
    
    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }
    
    public List<List<String>> getExportData() {
        return exportData;
    }
    
    public void setExportData(List<List<String>> exportData) {
        this.exportData = exportData;
    }
    
    public Map<String, Object> getMetadata() {
        return metadata;
    }
    
    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }
    
    public void addMetadata(String key, Object value) {
        if (this.metadata == null) {
            this.metadata = new HashMap<>();
        }
        this.metadata.put(key, value);
    }
    
    public String getSummary() {
        return summary;
    }
    
    public void setSummary(String summary) {
        this.summary = summary;
    }
}