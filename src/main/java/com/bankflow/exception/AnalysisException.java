package com.bankflow.exception;

/**
 * 数据分析异常
 * 当分析银行流水数据发生错误时抛出
 */
public class AnalysisException extends BankFlowException {

    private static final long serialVersionUID = 1L;

    /**
     * 基础构造函数
     */
    public AnalysisException(String message) {
        super(message);
    }

    /**
     * 带原因的构造函数
     */
    public AnalysisException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * 带上下文的构造函数
     */
    public AnalysisException(String message, String context) {
        super(message, context);
    }

    /**
     * 带完整上下文的构造函数
     */
    public AnalysisException(String message, String context, Throwable cause) {
        super(message, context, cause);
    }

    // ==================== 静态工厂方法 ====================
    
    /**
     * 必要列缺失的异常
     */
    public static AnalysisException missingRequiredColumn(String columnName) {
        return new AnalysisException(
            "缺少必要分析列: " + columnName + "，无法进行数据分析",
            "列校验"
        );
    }

    /**
     * 数据格式错误的异常
     */
    public static AnalysisException invalidDataFormat(String fieldName, String value, String expectedFormat) {
        return new AnalysisException(
            String.format("数据格式错误: 字段[%s] 值[%s] 不符合预期格式[%s]", fieldName, value, expectedFormat),
            "数据校验"
        );
    }

    /**
     * 金额解析失败的异常
     */
    public static AnalysisException amountParseError(int rowIndex, String value) {
        return new AnalysisException(
            "金额解析失败: 无法将 [" + value + "] 转换为数字",
            "金额解析"
        );
    }

    /**
     * 时间解析失败的异常
     */
    public static AnalysisException timeParseError(int rowIndex, String value) {
        return new AnalysisException(
            "时间解析失败: 无法解析 [" + value + "] 为有效时间格式",
            "时间解析"
        );
    }

    /**
     * 空数据的异常
     */
    public static AnalysisException emptyData(String description) {
        return new AnalysisException(
            "分析数据为空或无效: " + description,
            "数据检查"
        );
    }

    /**
     * 计算溢出的异常
     */
    public static AnalysisException calculationOverflow(String operation, String detail) {
        return new AnalysisException(
            "计算溢出: " + operation + " - " + detail,
            "数值计算"
        );
    }
}
