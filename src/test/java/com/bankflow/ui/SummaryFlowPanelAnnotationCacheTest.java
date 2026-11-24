package com.bankflow.ui;

import com.bankflow.annotation.AnnotationRecord;
import com.bankflow.annotation.AnnotationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 标注缓存后台重建的等价性测试：
 * 后台批量构建（buildAnnotationCache / fingerprintWithIndices）必须与原同步实现逐行一致。
 */
public class SummaryFlowPanelAnnotationCacheTest {

    private static List<String> headers() {
        return Arrays.asList("名称", "本方账号", "交易金额", "交易时间", "交易对方账号", "备注");
    }

    private static List<List<String>> sampleData() {
        List<List<String>> data = new ArrayList<>();
        data.add(headers());
        data.add(Arrays.asList(" 张 三 ", "6222 0001", "￥1,234.00", "2026-03-04 12:00:00", "6222 0002", ""));
        data.add(Arrays.asList("李四", "62220003", "1000", "2026/03/04 12:00", "62220004", "x"));
        data.add(Arrays.asList("王五", null, "  ", null, null, null));
        data.add(Arrays.asList("", "6222", "-500.00", "2026-03-04", "", null));
        return data;
    }

    @Test
    public void 指纹快照版与原同步版逐行一致() {
        List<String> headers = headers();
        int[] indices = AnnotationService.snapshotFingerprintColumnIndices(headers);
        List<List<String>> data = sampleData();
        for (int i = 1; i < data.size(); i++) {
            List<String> row = data.get(i);
            assertEquals(AnnotationService.fingerprint(headers, row),
                    AnnotationService.fingerprintWithIndices(row, indices),
                    "第 " + i + " 行指纹不一致");
        }
        assertNull(AnnotationService.fingerprintWithIndices(null, indices));
    }

    @Test
    public void 后台缓存构建与原同步构建逐行一致() {
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        AnnotationRecord[] actual = SummaryFlowPanel.buildAnnotationCache(
                data, headers, data.size() - 1, i -> true);
        assertNotNull(actual);
        assertEquals(data.size() - 1, actual.length);

        AnnotationRecord[] expected = new AnnotationRecord[data.size() - 1];
        for (int i = 1; i < data.size(); i++) {
            expected[i - 1] = AnnotationService.get(AnnotationService.fingerprint(headers, data.get(i)));
        }
        assertArrayEquals(expected, actual);
    }

    @Test
    public void 新版本取代旧任务时构建中止() {
        List<String> headers = headers();
        List<List<String>> data = new ArrayList<>(5000);
        data.add(headers);
        for (int i = 0; i < 5000; i++) {
            data.add(Arrays.asList("用户" + i, "6222" + i, "100", "2026-03-04 12:00:00", "6222" + i, ""));
        }
        // 第 4096 行回调返回 false，模拟数据版本在此期间被替换
        AnnotationRecord[] cache = SummaryFlowPanel.buildAnnotationCache(
                data, headers, data.size() - 1, i -> false);
        assertNull(cache);
    }

    @Test
    public void 预构建结果与同步构建逐行一致() {
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        SummaryFlowPanel.PrebuiltAnnotationCache task =
                new SummaryFlowPanel.PrebuiltAnnotationCache(data, headers, data.size() - 1, 0);
        task.cache = SummaryFlowPanel.buildAnnotationCache(data, headers, data.size() - 1, i -> true);
        assertNotNull(task.cache);

        AnnotationRecord[] expected = new AnnotationRecord[data.size() - 1];
        for (int i = 1; i < data.size(); i++) {
            expected[i - 1] = AnnotationService.get(AnnotationService.fingerprint(headers, data.get(i)));
        }
        assertArrayEquals(expected, task.cache, "预构建缓存的每一行都必须与同步构建一致");
    }

    @AfterEach
    public void 清理静态状态() {
        SummaryFlowPanel.abortPrebuiltAnnotationCache();
        AnnotationService.setCaseDir(null);
    }

    @Test
    public void 零标注时预构建不扫描并产出可用空缓存() {
        AnnotationService.setCaseDir(null); // 清空内存标注，确保零标注
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        int rowCount = data.size() - 1;

        SummaryFlowPanel.prebuildAnnotationCache(data, headers);
        SummaryFlowPanel.PrebuiltAnnotationCache task = SummaryFlowPanel.peekPrebuiltAnnotationCache();
        assertNotNull(task);
        assertTrue(task.noAnnotations, "零标注必须走空缓存路径");
        assertEquals(0, task.rowsScanned, "零标注不得扫描任何行");
        assertNotNull(task.cache, "零标注也必须产出可复用的空缓存");
        assertEquals(rowCount, task.cache.length, "空缓存长度必须与行数对齐");
        for (AnnotationRecord record : task.cache) {
            assertNull(record, "零标注空缓存每一行都应为 null");
        }
        assertTrue(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount,
                AnnotationService.getAnnotationEpoch()), "空缓存必须被判定为可用");
    }

    @Test
    public void 零标注空缓存被UI直接复用而非重算() {
        AnnotationService.setCaseDir(null);
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        int rowCount = data.size() - 1;

        SummaryFlowPanel.prebuildAnnotationCache(data, headers);
        SummaryFlowPanel.PrebuiltAnnotationCache task = SummaryFlowPanel.peekPrebuiltAnnotationCache();
        assertNotNull(task);
        // 建表时 adoptOrRebuildAnnotationCache 的复用判据就是 prebuiltMatches + 数据引用/行数：
        // 这里按同样条件连续判定两次，均须命中，且全程 rowsScanned 保持 0（未触发任何重算）
        assertTrue(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount,
                AnnotationService.getAnnotationEpoch()));
        assertTrue(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount,
                AnnotationService.getAnnotationEpoch()));
        assertEquals(0, task.rowsScanned, "复用空缓存不得触发行扫描");
        assertFalse(task.aborted, "复用时缓存不得被作废");
    }

    @Test
    public void 首次新增标注后空缓存失效并需重建() throws IOException {
        // 自建唯一目录，不让 JUnit 负责清理：标注服务会持有文件句柄，Windows 下 @TempDir 清理会报错
        Path caseDir = Files.createTempDirectory("bft-annotation-case-");
        AnnotationService.setCaseDir(caseDir.toString());
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        int rowCount = data.size() - 1;

        SummaryFlowPanel.prebuildAnnotationCache(data, headers);
        SummaryFlowPanel.PrebuiltAnnotationCache task = SummaryFlowPanel.peekPrebuiltAnnotationCache();
        assertNotNull(task);
        int epochBefore = task.annotationEpoch;

        String fingerprint = AnnotationService.fingerprint(headers, data.get(1));
        AnnotationService.setStatus(fingerprint, AnnotationRecord.STATUS_VERIFIED);
        assertTrue(AnnotationService.hasAnnotations(), "首条标注必须写入标注库");
        assertNotEquals(epochBefore, AnnotationService.getAnnotationEpoch(), "标注变更必须递增 epoch");

        // 空缓存因 epoch 失配而不可复用 → UI 侧走重建路径，重建结果该行必须带上新标注
        assertFalse(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount,
                AnnotationService.getAnnotationEpoch()), "新增标注后旧空缓存必须失配");
        AnnotationRecord[] rebuilt = SummaryFlowPanel.buildAnnotationCache(data, headers, rowCount, i -> true);
        assertNotNull(rebuilt);
        assertNotNull(rebuilt[0], "重建后首行应命中新增标注");
        assertEquals(AnnotationRecord.STATUS_VERIFIED, rebuilt[0].getStatus());
    }

    @Test
    public void 版本不匹配的预构建结果不可复用() {
        List<String> headers = headers();
        List<List<String>> data = sampleData();
        int rowCount = data.size() - 1;
        int epoch = 7;
        SummaryFlowPanel.PrebuiltAnnotationCache task =
                new SummaryFlowPanel.PrebuiltAnnotationCache(data, headers, rowCount, epoch);
        task.cache = SummaryFlowPanel.buildAnnotationCache(data, headers, rowCount, i -> true);

        // 完全匹配 → 可复用
        assertTrue(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount, epoch));
        // 标注纪元变化（建表前用户改过标注）→ 不可复用，必须回退重算
        assertFalse(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount, epoch + 1));
        // 数据集/行数不匹配 → 不可复用
        assertFalse(SummaryFlowPanel.prebuiltMatches(task, new ArrayList<>(data), headers, rowCount, epoch));
        assertFalse(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount + 1, epoch));
        // 已作废 → 不可复用
        task.aborted = true;
        assertFalse(SummaryFlowPanel.prebuiltMatches(task, data, headers, rowCount, epoch));
    }
}
