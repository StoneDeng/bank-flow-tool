package com.bankflow.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 异常处理单元测试
 */
class BankFlowExceptionTest {

    @Test
    void testBankFlowExceptionWithAllFields() {
        BankFlowException exception = new BankFlowException(
                "测试错误",
                "test.xlsx",
                10,
                "测试上下文",
                null
        );
        
        assertEquals("test.xlsx", exception.getFilePath());
        assertEquals(Integer.valueOf(10), exception.getRowIndex());
        assertEquals("测试上下文", exception.getContext());
        
        // 验证getMessage包含所有信息
        String message = exception.getMessage();
        assertTrue(message.contains("测试错误"));
        assertTrue(message.contains("test.xlsx"));
        assertTrue(message.contains("行号"));
        assertTrue(message.contains("上下文"));
    }

    @Test
    void testBankFlowExceptionWithPartialFields() {
        BankFlowException exception = new BankFlowException("简单错误");
        
        assertNull(exception.getFilePath());
        assertNull(exception.getRowIndex());
        assertNull(exception.getContext());
        assertEquals("简单错误", exception.getMessage());
    }
}
