package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchlistServiceTest {

    @TempDir
    Path caseDir;

    @AfterEach
    void resetCaseDir() {
        AnnotationService.setCaseDir(null);
    }

    @Test
    void saveAndLoadRoundTripWithCleanup() {
        AnnotationService.setCaseDir(caseDir.toString());

        WatchlistService.save(Arrays.asList(" 李四 ", "某某建筑工程有限公司", "李四", "", null));

        assertTrue(Files.exists(caseDir.resolve("关注名单.json")));
        List<String> loaded = WatchlistService.load();
        assertEquals(2, loaded.size());
        assertEquals("李四", loaded.get(0));
        assertEquals("某某建筑工程有限公司", loaded.get(1));
    }

    @Test
    void missingFileReturnsEmptyList() {
        AnnotationService.setCaseDir(caseDir.toString());
        assertTrue(WatchlistService.load().isEmpty());
    }
}
