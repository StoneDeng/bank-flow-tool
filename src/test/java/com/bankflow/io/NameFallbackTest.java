package com.bankflow.io;

import com.bankflow.analysis.result.AnalysisResultStore;
import com.bankflow.ui.AnalysisController;
import com.bankflow.ui.AnalysisView;
import com.bankflow.ui.task.LoadNameTask;
import com.bankflow.ui.task.TaskContext;
import com.bankflow.util.NameNormalizer;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 名称列兜底测试：名称列为空时取「查询对象名称」列的值。
 * 覆盖流式读取（xlsx 事件模型）、普通读取（xls 用户模型）与名称加载任务。
 */
class NameFallbackTest {

    @TempDir
    Path tempDir;

    /** 标准输出表头（与 application.properties 的 target.headers 一致），避免测试依赖运行目录配置 */
    private static final List<String> TARGET_HEADERS = Arrays.asList(
            "名称", "反馈单位", "查询卡号", "本方账号", "本方卡号", "交易类型", "借贷标志", "币种", "交易金额", "交易余额",
            "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行", "交易摘要", "交易网点名称",
            "现金标志", "商户名称", "交易柜员号", "备注", "曾用账号");

    private static final List<String> SOURCE_HEADERS =
            Arrays.asList("名称", "查询对象名称", "交易时间", "交易金额");

    /** 名称优先；名称为空取兜底；名称纯空白取兜底；两列都空保持为空 */
    private static final List<List<String>> ROWS = Arrays.asList(
            Arrays.asList("张三", "李四", "2024-01-01 10:00:00", "100"),
            Arrays.asList("", "王五", "2024-01-02 10:00:00", "200"),
            Arrays.asList("\u00a0\u3000 ", "赵六", "2024-01-03 10:00:00", "300"),
            Arrays.asList("", "", "2024-01-04 10:00:00", "400"));

    private static final List<String> EXPECTED_NAMES = Arrays.asList("张三", "王五", "赵六", "");

    @Test
    void 流式读取xlsx按行兜底查询对象名称() throws Exception {
        File file = writeWorkbook(true, "名称兜底.xlsx", SOURCE_HEADERS, ROWS);
        assertEquals(EXPECTED_NAMES, readNames(file));
    }

    @Test
    void 普通读取xls按行兜底查询对象名称() throws Exception {
        File file = writeWorkbook(false, "名称兜底.xls", SOURCE_HEADERS, ROWS);
        assertEquals(EXPECTED_NAMES, readNames(file));
    }

    @Test
    void 只有查询对象名称列时也能取到值() throws Exception {
        File xlsx = writeWorkbook(true, "仅查询对象名称.xlsx",
                Arrays.asList("查询对象名称", "交易时间", "交易金额"),
                Arrays.asList(
                        Arrays.asList("孙七", "2024-01-01 10:00:00", "100"),
                        Arrays.asList("周八", "2024-01-02 10:00:00", "200")));
        assertEquals(Arrays.asList("孙七", "周八"), readNames(xlsx));

        File xls = writeWorkbook(false, "仅查询对象名称.xls",
                Arrays.asList("查询对象名称", "交易时间", "交易金额"),
                Arrays.asList(
                        Arrays.asList("孙七", "2024-01-01 10:00:00", "100"),
                        Arrays.asList("周八", "2024-01-02 10:00:00", "200")));
        assertEquals(Arrays.asList("孙七", "周八"), readNames(xls));
    }

    @Test
    void 名称加载任务使用查询对象名称兜底() throws Exception {
        File file = writeWorkbook(true, "名称兜底加载.xlsx",
                Arrays.asList("名称", "查询对象名称", "交易时间", "交易金额"),
                Arrays.asList(
                        Arrays.asList("", "孙七", "2024-01-01 10:00:00", "100"),
                        Arrays.asList("", "周八", "2024-01-02 10:00:00", "200")));

        LoadNameTask.NameListResult result = newTask(file).execute();
        assertEquals(new HashSet<>(Arrays.asList("孙七", "周八")), new HashSet<>(result.uniqueNames));
    }

    @Test
    void 两列都为空时名称加载仍报原错误() throws Exception {
        File file = writeWorkbook(true, "两列都空.xlsx", SOURCE_HEADERS,
                Collections.singletonList(Arrays.asList("", "", "2024-01-01 10:00:00", "100")));

        RuntimeException error = assertThrows(RuntimeException.class, () -> newTask(file).execute());
        assertEquals("Excel中\"名称\"列无有效数据", error.getMessage());
    }

    private LoadNameTask newTask(File file) {
        AnalysisController controller = mock(AnalysisController.class);
        AnalysisView view = mock(AnalysisView.class);
        TaskContext ctx = new TaskContext(controller, view, new AnalysisResultStore(),
                new DataLoaderService(), new ExcelReaderImpl(), null, null, null, null, null);
        return new LoadNameTask(ctx, Collections.singletonList(file.getAbsolutePath()), "大数据查询");
    }

    /** 读取文件并返回名称列（按名称加载任务的归一化口径） */
    private List<String> readNames(File file) {
        ExcelReaderImpl reader = new ExcelReaderImpl();
        try {
            List<List<String>> data = reader.readSingleFile(file.getAbsolutePath(), TARGET_HEADERS);
            int nameIndex = data.get(0).indexOf("名称");
            assertTrue(nameIndex >= 0, "输出表头应包含名称列");
            List<String> names = new ArrayList<>();
            for (int i = 1; i < data.size(); i++) {
                names.add(NameNormalizer.normalize(data.get(i).get(nameIndex)));
            }
            return names;
        } finally {
            reader.shutdown();
        }
    }

    private File writeWorkbook(boolean xlsx, String fileName, List<String> headers,
                               List<List<String>> rows) throws Exception {
        File file = tempDir.resolve(fileName).toFile();
        try (Workbook workbook = xlsx ? new XSSFWorkbook() : new HSSFWorkbook();
             OutputStream out = new FileOutputStream(file)) {
            Sheet sheet = workbook.createSheet("流水");
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                headerRow.createCell(i).setCellValue(headers.get(i));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> values = rows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    row.createCell(c).setCellValue(values.get(c));
                }
            }
            workbook.write(out);
        }
        return file;
    }
}
