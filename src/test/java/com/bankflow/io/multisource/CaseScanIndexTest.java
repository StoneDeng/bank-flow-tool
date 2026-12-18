package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目录索引：一次遍历完成目录→解析器归类，多源扫描、状态与各数据源步骤都消费同一份索引。
 */
class CaseScanIndexTest {

    private static void mkDir(Path parent, String name) throws IOException {
        Files.createDirectories(parent.resolve(name));
    }

    @Test
    void matchesDirectoriesByParserKey(@TempDir Path tmp) throws IOException {
        mkDir(tmp, "自然资源部全国总库（定向查询）");
        mkDir(tmp, "公安部机动车（定向查询）");
        mkDir(tmp, "公安部交通违法（定向查询）");
        mkDir(tmp, "公安部户籍人口（定向查询）");
        mkDir(tmp, "银行业金融机构交易流水（定向查询）");
        mkDir(tmp, "无关目录");

        CaseScanIndex index = new CaseScanIndex(new CaseScanner(), Collections.singletonList(tmp.toFile()));

        assertEquals(1, index.matches(DataSourceKey.PROPERTY).size());
        // 违章目录同时含「公安部机动车」字样，必须仍归机动车违章而不是车辆登记
        assertEquals(1, index.matches(DataSourceKey.VEHICLE).size());
        assertEquals("公安部机动车（定向查询）",
                index.matches(DataSourceKey.VEHICLE).get(0).getDirectory().getName());
        assertEquals(1, index.matches(DataSourceKey.TRAFFIC_VIOLATION).size());
        assertEquals(1, index.matches(DataSourceKey.HOUSEHOLD).size());
        assertTrue(index.matches(DataSourceKey.TAX).isEmpty());
        assertTrue(index.matches(DataSourceKey.BANK_FLOW).isEmpty(), "银行流水没有目录解析器");
        assertEquals(4, index.matches(tmp.toFile()).size(), "一个目录只匹配一个解析器，无关目录不计入");

        assertTrue(index.bankFlowExcludeDirs(tmp.toFile()).contains("银行业金融机构交易流水（定向查询）"));
        assertNotNull(index.parser(DataSourceKey.PROPERTY));
        assertNotNull(index.familyAssets());
    }

    @Test
    void scanMultiSourceFillsStatusesAndIsCached(@TempDir Path tmp) throws IOException {
        Path propertyDir = tmp.resolve("自然资源部全国总库（定向查询）");
        mkDir(tmp, "自然资源部全国总库（定向查询）");
        Files.write(propertyDir.resolve("张三_110101199001011234_案件_自然资源部（全国库）.xlsx"), new byte[0]);
        mkDir(tmp, "银行业金融机构交易流水（定向查询）");

        CaseScanner scanner = new CaseScanner();
        CaseScanIndex index = new CaseScanIndex(scanner, Collections.singletonList(tmp.toFile()));

        CaseScanIndex.ScanResult first = index.scanMultiSource(tmp.toFile());
        CaseScanIndex.ScanResult second = index.scanMultiSource(tmp.toFile());
        assertSame(first, second, "同一批次只扫描一次，后续步骤复用结果");

        assertEquals(scanner.getParsers().size(), first.sourceStatuses.size(), "每个已注册解析器都要有状态");
        DataSourceStatus property = first.sourceStatuses.get(DataSourceKey.PROPERTY);
        assertNotNull(property);
        assertEquals(DataSourceStatus.State.COLLECTED, property.getState());
        assertEquals(1, property.getFileCount());
        assertEquals("张三", first.persons.get(0).getName());

        DataSourceStatus tax = first.sourceStatuses.get(DataSourceKey.TAX);
        assertEquals(DataSourceStatus.State.NOT_COLLECTED, tax.getState());
        assertEquals("未匹配到目录", tax.getDetail());
    }

    @Test
    void multipleRootsKeepTraversalOrder(@TempDir Path tmp1, @TempDir Path tmp2) throws IOException {
        mkDir(tmp1, "自然资源部全国总库（定向查询）");
        mkDir(tmp2, "自然资源部全国总库（定向查询）");
        mkDir(tmp2, "国税（定向查询）");

        List<File> roots = Arrays.asList(tmp1.toFile(), tmp2.toFile());
        CaseScanIndex index = new CaseScanIndex(new CaseScanner(), roots);

        List<CaseScanIndex.DirectoryMatch> property = index.matches(DataSourceKey.PROPERTY);
        assertEquals(2, property.size());
        assertEquals(tmp1.toFile(), property.get(0).getCaseRoot());
        assertEquals(tmp2.toFile(), property.get(1).getCaseRoot());
        assertEquals(1, index.matches(tmp2.toFile(), DataSourceKey.TAX).size());
        assertFalse(index.matches(tmp1.toFile(), DataSourceKey.TAX).iterator().hasNext());
    }
}
