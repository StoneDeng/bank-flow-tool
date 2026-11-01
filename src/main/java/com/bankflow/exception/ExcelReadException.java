package com.bankflow.exception;

/**
 * Excel 读取异常
 * 当读取 Excel 文件发生错误时抛出
 */
public class ExcelReadException extends BankFlowException {

    private static final long serialVersionUID = 1L;

    /**
     * 基础构造函数
     */
    public ExcelReadException(String message) {
        super(message);
    }

    /**
     * 带原因的构造函数
     */
    public ExcelReadException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * 带文件路径的构造函数
     */
    public ExcelReadException(String message, String filePath) {
        super(message, filePath, null, null, null);
    }

    /**
     * 带文件路径和行号的构造函数
     */
    public ExcelReadException(String message, String filePath, int rowIndex) {
        super(message, filePath, rowIndex, null, null);
    }

    /**
     * 带完整上下文的构造函数
     */
    public ExcelReadException(String message, String filePath, Integer rowIndex, String context) {
        super(message, filePath, rowIndex, context, null);
    }

    /**
     * 带完整上下文和原因的构造函数
     */
    public ExcelReadException(String message, String filePath, Integer rowIndex, String context, Throwable cause) {
        super(message, filePath, rowIndex, context, cause);
    }

    // ==================== 静态工厂方法 ====================
    
    /**
     * 文件不存在的异常
     */
    public static ExcelReadException fileNotFound(String filePath) {
        return new ExcelReadException("Excel文件不存在或无法访问", filePath, null, "文件检查");
    }

    /**
     * 文件格式不支持的异常
     */
    public static ExcelReadException unsupportedFormat(String filePath, String format) {
        return new ExcelReadException("不支持的Excel文件格式: " + format, filePath, null, "格式验证");
    }

    /**
     * 未找到表头的异常
     */
    public static ExcelReadException headerNotFound(String filePath) {
        return new ExcelReadException("未找到表头行，请检查Excel文件格式", filePath, null, "表头查找");
    }

    /**
     * 读取IO异常的便捷方法
     */
    public static ExcelReadException ioError(String filePath, Throwable cause) {
        return new ExcelReadException("读取Excel文件失败: " + cause.getMessage(), filePath, null, "IO操作", cause);
    }

    /**
     * 数据解析异常的便捷方法
     */
    public static ExcelReadException parseError(String filePath, int rowIndex, String field, String value) {
        return new ExcelReadException(
            String.format("解析数据失败: 字段[%s] 值[%s]格式不正确", field, value),
            filePath, rowIndex, "数据解析"
        );
    }
}
