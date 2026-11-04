package com.bankflow.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阶段耗时打点工具（第 0 期 0-1）。
 * 用法：TimingLogger.start("xxx") …… TimingLogger.stop("xxx") 输出 [TIMING] xxx=Nms 到 logback FILE appender。
 * 纯日志，零业务影响；线程安全。
 */
public final class TimingLogger {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(TimingLogger.class);
    private static final Map<String, Long> STARTS = new ConcurrentHashMap<>();

    private TimingLogger() {
    }

    /** 开始计时（同名重复调用会覆盖起点） */
    public static void start(String name) {
        STARTS.put(name, System.nanoTime());
    }

    /** 结束计时并输出日志；无对应 start 时输出 -1 便于发现配对缺失 */
    public static void stop(String name) {
        stop(name, null);
    }

    /** 结束计时并附带明细（行数/条数等）；无对应 start 时输出 -1 便于发现配对缺失 */
    public static void stop(String name, String detail) {
        Long t0 = STARTS.remove(name);
        long ms = t0 == null ? -1 : (System.nanoTime() - t0) / 1_000_000;
        log.info("[TIMING] " + name + "=" + ms + "ms" + (detail == null || detail.isEmpty() ? "" : " " + detail));
    }

    /** 直接记录一段已知耗时 */
    public static void record(String name, long ms) {
        log.info("[TIMING] " + name + "=" + ms + "ms");
    }

    /** 直接记录一段已知耗时并附带明细 */
    public static void record(String name, long ms, String detail) {
        log.info("[TIMING] " + name + "=" + ms + "ms" + (detail == null || detail.isEmpty() ? "" : " " + detail));
    }
}
