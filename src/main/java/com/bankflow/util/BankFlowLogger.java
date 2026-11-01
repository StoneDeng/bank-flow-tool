package com.bankflow.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * 统一日志工具类
 * 基于 SLF4J + Logback 实现，提供统一的日志接口
 * 
 * 设计原则：
 * 1. 完全依赖 Logback 配置进行日志输出控制
 * 2. 避免重复输出（不额外调用 System.out/err）
 * 3. 提供 Consumer 适配器用于工具类集成
 */
public class BankFlowLogger {

    private final Logger logger;
    private final String moduleName;

    /**
     * 获取指定类的日志实例
     */
    public static BankFlowLogger getLogger(Class<?> clazz) {
        return new BankFlowLogger(clazz);
    }

    /**
     * 获取指定模块名的日志实例
     */
    public static BankFlowLogger getLogger(String moduleName) {
        return new BankFlowLogger(moduleName);
    }

    private BankFlowLogger(Class<?> clazz) {
        this.logger = LoggerFactory.getLogger(clazz);
        this.moduleName = clazz.getSimpleName();
    }

    private BankFlowLogger(String moduleName) {
        this.logger = LoggerFactory.getLogger(moduleName);
        this.moduleName = moduleName;
    }

    // ==================== 标准日志方法 ====================

    public void trace(String msg) {
        logger.trace(msg);
    }

    public void trace(String msg, Throwable e) {
        logger.trace(msg, e);
    }

    public void debug(String msg) {
        logger.debug("[{}] {}", moduleName, msg);
    }

    public void debug(String msg, Throwable e) {
        logger.debug("[{}] {}", moduleName, msg, e);
    }

    public void info(String msg) {
        logger.info("[{}] {}", moduleName, msg);
    }

    public void info(String msg, Throwable e) {
        logger.info("[{}] {}", moduleName, msg, e);
    }

    public void warn(String msg) {
        logger.warn("[{}] {}", moduleName, msg);
    }

    public void warn(String msg, Throwable e) {
        logger.warn("[{}] {}", moduleName, msg, e);
    }

    /**
     * 兼容 java.util.logging 的 warning 方法
     */
    public void warning(String msg) {
        warn(msg);
    }

    /**
     * 兼容 java.util.logging 的 warning 方法（带异常）
     */
    public void warning(String msg, Throwable e) {
        warn(msg, e);
    }

    public void error(String msg) {
        logger.error("[{}] {}", moduleName, msg);
    }

    public void error(String msg, Throwable e) {
        logger.error("[{}] {}", moduleName, msg, e);
    }

    // ==================== 兼容旧代码的简单日志方法 ====================

    /**
     * 兼容旧代码的简单日志方法（默认DEBUG级别）
     */
    public void log(String msg) {
        debug(msg);
    }

    /**
     * 带异常的日志方法
     */
    public void log(String msg, Throwable e) {
        debug(msg, e);
    }

    // ==================== Consumer适配器 ====================

    /**
     * 获取 Consumer<String> 适配器，用于工具类日志输出
     * @return Consumer<String> 实例，调用 accept() 时输出日志
     */
    public Consumer<String> asConsumer() {
        return this::log;
    }

    /**
     * 获取警告级别的 Consumer<String> 适配器
     */
    public Consumer<String> asWarnConsumer() {
        return this::warn;
    }

    /**
     * 获取错误级别的 Consumer<String> 适配器
     */
    public Consumer<String> asErrorConsumer() {
        return this::error;
    }

    // ==================== 静态便捷方法 ====================

    public static void debug(Class<?> clazz, String msg) {
        getLogger(clazz).debug(msg);
    }

    public static void info(Class<?> clazz, String msg) {
        getLogger(clazz).info(msg);
    }

    public static void warn(Class<?> clazz, String msg) {
        getLogger(clazz).warn(msg);
    }

    public static void error(Class<?> clazz, String msg) {
        getLogger(clazz).error(msg);
    }

    public static void error(Class<?> clazz, String msg, Throwable e) {
        getLogger(clazz).error(msg, e);
    }
}