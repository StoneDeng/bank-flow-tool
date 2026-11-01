package com.bankflow.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Excel读取异常单元测试
 */
class ExcelReadExceptionTest {

    @Test
    void testFileNotFound() {
        ExcelReadException exception = ExcelReadException.fileNotFound("test.xlsx");
        
        assertNotNull(exception);
        assertTrue(exception.getMessage().contains("Excel文件不存在"));
        assertTrue(exception.getMessage().contains("test.xlsx"));
        assertEquals("test.xlsx", exception.getFilePath());
    }

    @Test
    void testUnsupportedFormat() {
        ExcelReadException exception = ExcelReadException.unsupportedFormat("test.txt", "TXT");
        
        assertNotNull(exception);
        assertTrue(exception.getMessage().contains("不支持的Excel文件格式"));
        assertTrue(exception.getMessage().contains("TXT"));
        assertEquals("test.txt", exception.getFilePath());
    }

    @Test
    void testHeaderNotFound() {
        ExcelReadException exception = ExcelReadException.headerNotFound("test.xlsx");
        
        assertNotNull(exception);
        assertTrue(exception.getMessage().contains("未找到表头行"));
        assertEquals("test.xlsx", exception.getFilePath());
    }

    @Test
    void testExcelReadExceptionWithRowIndex() {
        ExcelReadException exception = new ExcelReadException("解析失败", "test.xlsx", 5);
        
        assertNotNull(exception);
        assertTrue(exception.getMessage().contains("解析失败"));
        assertEquals("test.xlsx", exception.getFilePath());
        assertEquals(Integer.valueOf(5), exception.getRowIndex());
    }

    @Test
    void testExcelReadExceptionWithContext() {
        ExcelReadException exception = new ExcelReadException("错误消息", "test.xlsx", 10, "测试上下文");
        
        assertNotNull(exception);
        assertTrue(exception.getMessage().contains("错误消息"));
        assertTrue(exception.getMessage().contains("测试上下文"));
        assertEquals("test.xlsx", exception.getFilePath());
        assertEquals(Integer.valueOf(10), exception.getRowIndex());
    }
}
