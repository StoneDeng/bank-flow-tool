package com.bankflow.exception;

/**
 * 银行流水工具异常基类
 * 所有自定义异常的父类，提供上下文信息支持
 */
public class BankFlowException extends RuntimeException {
    
    private static final long serialVersionUID = 1L;
    
    // 上下文信息
    private final String filePath;
    private final Integer rowIndex;
    private final String context;

    /**
     * 基础构造函数
     */
    public BankFlowException(String message) {
        super(message);
        this.filePath = null;
        this.rowIndex = null;
        this.context = null;
    }

    /**
     * 带原因的构造函数
     */
    public BankFlowException(String message, Throwable cause) {
        super(message, cause);
        this.filePath = null;
        this.rowIndex = null;
        this.context = null;
    }

    /**
     * 带上下文的构造函数
     */
    public BankFlowException(String message, String context) {
        super(message);
        this.filePath = null;
        this.rowIndex = null;
        this.context = context;
    }

    /**
     * 带上下文和原因的构造函数
     */
    public BankFlowException(String message, String context, Throwable cause) {
        super(message, cause);
        this.filePath = null;
        this.rowIndex = null;
        this.context = context;
    }

    /**
     * 完全参数构造函数
     */
    public BankFlowException(String message, String filePath, Integer rowIndex, String context, Throwable cause) {
        super(message, cause);
        this.filePath = filePath;
        this.rowIndex = rowIndex;
        this.context = context;
    }

    /**
     * 获取完整的异常消息（包含上下文信息）
     */
    @Override
    public String getMessage() {
        StringBuilder sb = new StringBuilder();
        sb.append(super.getMessage());
        
        if (filePath != null) {
            sb.append(" | 文件: ").append(filePath);
        }
        if (rowIndex != null) {
            sb.append(" | 行号: ").append(rowIndex);
        }
        if (context != null) {
            sb.append(" | 上下文: ").append(context);
        }
        
        return sb.toString();
    }

    // Getter 方法
    public String getFilePath() {
        return filePath;
    }

    public Integer getRowIndex() {
        return rowIndex;
    }

    public String getContext() {
        return context;
    }

    /**
     * 生成简短的异常摘要（用于日志）
     */
    public String getSummary() {
        String type = getClass().getSimpleName();
        String location = filePath != null ? filePath : (context != null ? context : "未知");
        return String.format("[%s] %s (位置: %s)", type, getLocalizedMessage(), location);
    }
}
