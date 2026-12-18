package com.bankflow.analysis;

import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 数据源状态收口：property / vehicle / tax 的采集状态只由目录单次扫描产出，
 * 家庭资产步骤不得二次写入（否则文件数、记录数会翻倍）。
 */
class MultiSourceStatusTest {

    private static final MultiSourceIntegrationService.ProgressListener NOOP =
            new MultiSourceIntegrationService.ProgressListener() {
                @Override public void onProgress(int percent, String message) { }
                @Override public void onLog(String message) { }
            };

    private static void writeBlankWorkbook(Path file) throws IOException {
        Files.write(file, new byte[0]);
    }

    private static void writeTaxWorkbook(Path file) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("个人所得税-基本信息");
            Sheet sheet = wb.createSheet("个人所得税-收入纳税明细");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("所得期间");
            header.createCell(1).setCellValue("收入额");
            header.createCell(2).setCellValue("扣缴义务人名称");
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("2024-03");
            data.createCell(1).setCellValue(10000);
            data.createCell(2).setCellValue("北京某某科技有限公司");
            try (FileOutputStream out = new FileOutputStream(file.toFile())) {
                wb.write(out);
            }
        }
    }

    @Test
    void familyAssetStatusesAreCountedOnce(@TempDir Path tmp) throws IOException {
        Path propertyDir = Files.createDirectories(tmp.resolve("自然资源部全国总库（定向查询）"));
        writeBlankWorkbook(propertyDir.resolve("张三_110101199001011234_案件_自然资源部（全国库）.xlsx"));

        Path vehicleDir = Files.createDirectories(tmp.resolve("公安部机动车（定向查询）"));
        writeBlankWorkbook(vehicleDir.resolve("张三_110101199001011234_案件_公安部机动车.xlsx"));

        Path taxDir = Files.createDirectories(tmp.resolve("国税（定向查询）"));
        writeTaxWorkbook(taxDir.resolve("张三_110101199001011234_案件_个人所得税.xlsx"));

        AnalysisResultStore store = new AnalysisResultStore();
        MultiSourceIntegrationService service = new MultiSourceIntegrationService(
                store.getCaseData(), store.getGlobalResults());
        service.setCaseDirs(Collections.singletonList(tmp.toFile()));

        service.scanMultiSourceRelationships(NOOP);
        service.scanFamilyAssets(NOOP);

        Map<DataSourceKey, DataSourceStatus> statuses = store.getDataSourceStatusMap();
        DataSourceStatus property = statuses.get(DataSourceKey.PROPERTY);
        DataSourceStatus vehicle = statuses.get(DataSourceKey.VEHICLE);
        DataSourceStatus tax = statuses.get(DataSourceKey.TAX);
        assertNotNull(property);
        assertNotNull(vehicle);
        assertNotNull(tax);

        // 家庭资产步骤不再累加文件数：每个目录 1 个 Excel，状态里只能是 1
        assertEquals(1, property.getFileCount(), "房产状态被家庭资产步骤二次写入");
        assertEquals(1, vehicle.getFileCount(), "车辆状态被家庭资产步骤二次写入");
        assertEquals(DataSourceStatus.State.COLLECTED, property.getState());
        assertEquals(DataSourceStatus.State.COLLECTED, vehicle.getState());

        // tax 记录数只来自单次扫描（主体人 1 条），不再叠加个税收入条数
        assertEquals(1, tax.getFileCount());
        assertEquals(1, tax.getRowCount(), "个税状态被家庭资产步骤二次写入");
        assertEquals(DataSourceStatus.State.COLLECTED, tax.getState());

        // 解析结果本身不受状态收口影响
        assertEquals(1, store.getTaxIncomeRecords().size());

        // 未匹配目录的数据源仍为未采集，且每个 key 只有一条状态
        assertEquals(DataSourceStatus.State.NOT_COLLECTED, statuses.get(DataSourceKey.CREDIT).getState());
        assertEquals(new com.bankflow.io.multisource.CaseScanner().getParsers().size(), statuses.size());
        assertNull(statuses.get(DataSourceKey.BANK_FLOW));
    }

    @Test
    void emptyFamilyAssetDirectoryStaysCollectedEmpty(@TempDir Path tmp) throws IOException {
        Files.createDirectories(tmp.resolve("自然资源部全国总库（定向查询）"));

        AnalysisResultStore store = new AnalysisResultStore();
        MultiSourceIntegrationService service = new MultiSourceIntegrationService(
                store.getCaseData(), store.getGlobalResults());
        service.setCaseDirs(Collections.singletonList(tmp.toFile()));

        service.scanMultiSourceRelationships(NOOP);
        service.scanFamilyAssets(NOOP);

        DataSourceStatus property = store.getDataSourceStatusMap().get(DataSourceKey.PROPERTY);
        assertNotNull(property);
        // 目录存在但没有 Excel：仍为“已采集，无记录”，不得变成未采集
        assertEquals(DataSourceStatus.State.COLLECTED_EMPTY, property.getState());
        assertEquals(0, property.getFileCount());
    }
}
