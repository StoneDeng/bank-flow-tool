package com.bankflow.analysis;

import java.math.BigDecimal;

/**
 * 分析上下文
 * 传递分析所需的参数
 */
public class AnalysisContext {
    
    private String targetName;
    private int depth;
    private BigDecimal amountThreshold;
    private BigDecimal cashThreshold;
    private int splittingTimeThreshold;
    private BigDecimal splittingAmountThreshold;
    
    public static Builder builder() {
        return new Builder();
    }
    
    public String getTargetName() {
        return targetName;
    }
    
    public void setTargetName(String targetName) {
        this.targetName = targetName;
    }
    
    public int getDepth() {
        return depth;
    }
    
    public void setDepth(int depth) {
        this.depth = depth;
    }
    
    public BigDecimal getAmountThreshold() {
        return amountThreshold;
    }
    
    public void setAmountThreshold(BigDecimal amountThreshold) {
        this.amountThreshold = amountThreshold;
    }
    
    public BigDecimal getCashThreshold() {
        return cashThreshold;
    }
    
    public void setCashThreshold(BigDecimal cashThreshold) {
        this.cashThreshold = cashThreshold;
    }
    
    public int getSplittingTimeThreshold() {
        return splittingTimeThreshold;
    }
    
    public void setSplittingTimeThreshold(int splittingTimeThreshold) {
        this.splittingTimeThreshold = splittingTimeThreshold;
    }
    
    public BigDecimal getSplittingAmountThreshold() {
        return splittingAmountThreshold;
    }
    
    public void setSplittingAmountThreshold(BigDecimal splittingAmountThreshold) {
        this.splittingAmountThreshold = splittingAmountThreshold;
    }
    
    public static class Builder {
        private final AnalysisContext context = new AnalysisContext();
        
        public Builder targetName(String targetName) {
            context.targetName = targetName;
            return this;
        }
        
        public Builder depth(int depth) {
            context.depth = depth;
            return this;
        }
        
        public Builder amountThreshold(BigDecimal amountThreshold) {
            context.amountThreshold = amountThreshold;
            return this;
        }
        
        public Builder cashThreshold(BigDecimal cashThreshold) {
            context.cashThreshold = cashThreshold;
            return this;
        }
        
        public Builder splittingTimeThreshold(int splittingTimeThreshold) {
            context.splittingTimeThreshold = splittingTimeThreshold;
            return this;
        }
        
        public Builder splittingAmountThreshold(BigDecimal splittingAmountThreshold) {
            context.splittingAmountThreshold = splittingAmountThreshold;
            return this;
        }
        
        public AnalysisContext build() {
            return context;
        }
    }
}