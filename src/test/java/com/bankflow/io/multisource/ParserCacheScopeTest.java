package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 解析缓存作用域：缓存绑定到一次分析 run 的 {@link DataSourceParseContext}，
 * 同一轮内共享、跨轮次（新实例/新上下文）互不影响，不再依赖静态 clearCache。
 */
class ParserCacheScopeTest {

    private static File writePropertyWorkbook(Path dir) throws IOException {
        File file = dir.resolve("张三_110101199001011234_案件_自然资源部（全国库）.xlsx").toFile();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("房地产权");
            Row header = sheet.createRow(0);
            String[] names = {"名称", "证件号码", "房地坐落", "建筑面积(平方米)", "共有情况", "共有人名称"};
            for (int i = 0; i < names.length; i++) header.createCell(i).setCellValue(names[i]);
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("张三");
            data.createCell(1).setCellValue("110101199001011234");
            data.createCell(2).setCellValue("北京市西城区金融大街1号");
            data.createCell(3).setCellValue("88.5");
            data.createCell(4).setCellValue("共同共有");
            data.createCell(5).setCellValue("李四");
            try (FileOutputStream out = new FileOutputStream(file)) {
                wb.write(out);
            }
        }
        return file;
    }

    private static File writeTaxWorkbook(Path dir) throws IOException {
        File file = dir.resolve("张三_110101199001011234_案件_个人所得税.xlsx").toFile();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("个人所得税-基本信息");
            Sheet sheet = wb.createSheet("个人所得税-收入纳税明细");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("所得期间");
            header.createCell(1).setCellValue("收入额");
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("2024-03");
            data.createCell(1).setCellValue(10000);
            try (FileOutputStream out = new FileOutputStream(file)) {
                wb.write(out);
            }
        }
        return file;
    }

    @Test
    void contextCachesWithinSameInstanceOnly() throws Exception {
        DataSourceParseContext first = new DataSourceParseContext();
        DataSourceParseContext second = new DataSourceParseContext();
        AtomicInteger loads = new AtomicInteger();
        DataSourceParseContext.Loader<String> loader = () -> "v" + loads.incrementAndGet();

        assertEquals("v1", first.getOrLoad("k", loader));
        assertEquals("v1", first.getOrLoad("k", loader), "同一上下文内命中缓存");
        assertEquals("v2", second.getOrLoad("k", loader), "新上下文不得复用上一轮缓存");
    }

    @Test
    void taxBundleIsScopedToRun(@TempDir Path tmp) throws IOException {
        writeTaxWorkbook(tmp);
        File dir = tmp.toFile();

        TaxInfoParser first = new TaxInfoParser();
        TaxInfoParser.ParseBundle firstBundle = first.parseBundle(dir);
        assertSame(firstBundle, first.parseBundle(dir), "同一轮内同一目录只解析一次");
        assertEquals(1, firstBundle.persons.size());

        // 下一轮分析新建解析器：不得命中上一轮的静态缓存
        TaxInfoParser nextRun = new TaxInfoParser();
        assertNotSame(firstBundle, nextRun.parseBundle(dir));

        // 同一轮内多个实例 bind 同一上下文时共享同一份解析结果
        DataSourceParseContext shared = new DataSourceParseContext();
        TaxInfoParser a = new TaxInfoParser();
        TaxInfoParser b = new TaxInfoParser();
        a.bind(shared);
        b.bind(shared);
        assertSame(a.parseBundle(dir), b.parseBundle(dir));
    }

    @Test
    void familyAssetRowsSharedWithinRun(@TempDir Path tmp) throws Exception {
        File file = writePropertyWorkbook(tmp);

        DataSourceParseContext context = new DataSourceParseContext();
        FamilyAssetParser propertyParserSide = new FamilyAssetParser(context);
        FamilyAssetParser indexSide = new FamilyAssetParser(context);
        // PropertyParser（共有人）与索引（房产记录）共用同一份按文件缓存
        assertSame(propertyParserSide.readPropertyRows(file), indexSide.readPropertyRows(file));

        FamilyAssetParser nextRun = new FamilyAssetParser(new DataSourceParseContext());
        assertNotSame(propertyParserSide.readPropertyRows(file), nextRun.readPropertyRows(file));

        assertEquals(1, indexSide.parsePropertyDirectory(tmp.toFile()).size());
    }

    @Test
    void scannerCreatesFreshContextPerRun() {
        CaseScanner first = new CaseScanner();
        CaseScanner second = new CaseScanner();
        assertNotSame(first.getParseContext(), second.getParseContext(), "每轮扫描应使用独立上下文");
        assertNotNull(first.getParser(DataSourceKey.PROPERTY));
        assertNotNull(first.getParser(DataSourceKey.TAX));
        assertNotNull(first.getParser(DataSourceKey.BUSINESS));
        assertNotNull(first.getParser(DataSourceKey.TRAFFIC_VIOLATION));
    }
}
