package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.TransactionRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * io 层案件目录端口：注入 provider 后文件落在指定目录；provider 返回 null 时不落盘、读空；
 * 不注入时默认仍跟随 AnnotationService 的当前案件目录（改造前行为不变）。
 */
class CaseDirProviderInjectionTest {

    @Test
    void watchlistUsesInjectedProvider(@TempDir Path dir) {
        WatchlistService.setCaseDirProvider(() -> dir);
        try {
            WatchlistService.save(Arrays.asList("张三 ", "", "张三", "李四"));

            assertTrue(Files.exists(dir.resolve("关注名单.json")));
            assertEquals(Arrays.asList("张三", "李四"), WatchlistService.load());
        } finally {
            WatchlistService.setCaseDirProvider(null);
        }
    }

    @Test
    void categoryOverrideUsesInjectedProvider(@TempDir Path dir) {
        CategoryOverrideStore.setCaseDirProvider(() -> dir);
        try {
            assertTrue(CategoryOverrideStore.putAll("工资", Collections.singletonList(record())));

            assertTrue(Files.exists(dir.resolve("交易分类手动调整.json")));
            assertEquals("工资", CategoryOverrideStore.loadSubMap().values().iterator().next());
        } finally {
            CategoryOverrideStore.setCaseDirProvider(null);
        }
    }

    @Test
    void personnelCacheUsesInjectedProvider(@TempDir Path dir) {
        PersonnelCacheService.setCaseDirProvider(() -> dir);
        try {
            PersonnelRecord record = new PersonnelRecord();
            record.setName("张三");
            assertTrue(PersonnelCacheService.save(record, "source.xlsx", false));

            assertTrue(Files.exists(dir.resolve("人事档案缓存.json")));
            assertNotNull(PersonnelCacheService.load("张三"));
        } finally {
            PersonnelCacheService.setCaseDirProvider(null);
        }
    }

    @Test
    void nullProviderMeansNoPersistence(@TempDir Path dir) {
        WatchlistService.setCaseDirProvider(() -> null);
        try {
            WatchlistService.save(Collections.singletonList("王五"));

            assertEquals(Collections.emptyList(), WatchlistService.load());
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                assertEquals(0, files.count());
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
        } finally {
            WatchlistService.setCaseDirProvider(null);
        }
    }

    @Test
    void defaultProviderStillFollowsAnnotationServiceCaseDir(@TempDir Path dir) {
        try {
            AnnotationService.setCaseDir(dir.toString());

            WatchlistService.save(Collections.singletonList("赵六"));

            assertTrue(Files.exists(dir.resolve("关注名单.json")));
            assertEquals(Collections.singletonList("赵六"), WatchlistService.load());
        } finally {
            AnnotationService.setCaseDir(null);
        }
    }

    private static TransactionRecord record() {
        TransactionRecord record = new TransactionRecord();
        record.setName("张三");
        record.setAccount("6222001");
        record.setCounterparty("某公司");
        record.setAmount(new BigDecimal("1000"));
        record.setTime(LocalDateTime.of(2024, 1, 2, 10, 0));
        return record;
    }
}
