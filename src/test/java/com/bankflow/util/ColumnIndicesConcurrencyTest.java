package com.bankflow.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 表头缓存并发安全：FullAnalysisTask 会在工作线程里并发初始化分析器，
 * 同一份表头必须只解析一次且不因并发而丢缓存或串用结果。
 */
class ColumnIndicesConcurrencyTest {

    private static final List<String> HEADER = Arrays.asList(
            "名称", "交易对方名称", "交易金额", "借贷标志", "交易时间",
            "交易摘要", "现金标志", "查询卡号", "本方账号", "本方卡号",
            "交易对方账号", "账户余额");

    @Test
    void equalHeadersShareOneInstance() {
        ColumnIndices first = ColumnIndices.fromHeader(HEADER);
        ColumnIndices second = ColumnIndices.fromHeader(new ArrayList<>(HEADER));
        assertSame(first, second, "内容相等的表头应命中同一份解析结果");
        assertEquals(0, first.nameIndex);
        assertEquals(1, first.counterpartyNameIndex);
        assertEquals(2, first.amountIndex);
        assertEquals(8, first.ownAccountIndex);
        assertEquals(11, first.balanceIndex);
    }

    @Test
    void nullHeaderDoesNotTouchCache() {
        ColumnIndices nullIndices = ColumnIndices.fromHeader(null);
        assertNotNull(nullIndices);
        assertEquals(-1, nullIndices.nameIndex);
        assertEquals(-1, nullIndices.counterpartyNameIndex);
    }

    @Test
    void concurrentCallsConvergeOnOneInstance() throws Exception {
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        Set<ColumnIndices> results = ConcurrentHashMap.newKeySet();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int round = 0; round < 200; round++) {
                            // 每个线程传入不同实例但内容相等的表头，模拟并发初始化
                            List<String> header = new ArrayList<>(HEADER);
                            if (index == 0 && round == 0) {
                                header.add("备注");
                            }
                            ColumnIndices indices = ColumnIndices.fromHeader(header);
                            if (header.size() == HEADER.size()) {
                                results.add(indices);
                            }
                        }
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(30, TimeUnit.SECONDS), "并发解析超时");
        } finally {
            pool.shutdownNow();
        }

        assertNull(failure.get(), "并发解析抛出异常: " + failure.get());
        assertEquals(1, results.size(), "内容相等的表头在并发下应只解析出一份结果");
    }

    @Test
    void differentHeadersGetDifferentInstances() {
        ColumnIndices withRemark = ColumnIndices.fromHeader(new ArrayList<>(HEADER));
        List<String> extended = new ArrayList<>(HEADER);
        extended.add("备注");
        ColumnIndices other = ColumnIndices.fromHeader(extended);
        assertNotSame(withRemark, other);
        assertEquals(HEADER.size(), other.remarkIndex);
    }
}
