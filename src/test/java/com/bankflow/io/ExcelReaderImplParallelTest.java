package com.bankflow.io;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExcelReaderImplParallelTest {

    @TempDir
    Path tempDir;

    @Test
    void 并行读取限制队列容量并保持文件顺序() throws Exception {
        List<String> headers = Arrays.asList("名称", "金额");
        List<File> files = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Path file = tempDir.resolve(String.format("%02d.xls", i));
            writeWorkbook(file, "文件" + i);
            files.add(file.toFile());
        }

        ExcelReaderImpl reader = new ExcelReaderImpl();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        reader.setFilePostProcessor((file, data) -> {
            int current = active.incrementAndGet();
            maxActive.accumulateAndGet(current, Math::max);
            try {
                Thread.sleep(file.getName().startsWith("00") ? 80L : 5L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                active.decrementAndGet();
            }
        });

        try {
            Field executorField = ExcelReaderImpl.class.getDeclaredField("executorService");
            executorField.setAccessible(true);
            ThreadPoolExecutor executor = (ThreadPoolExecutor) executorField.get(reader);
            assertTrue(executor.getQueue().remainingCapacity() <= executor.getMaximumPoolSize() * 2);

            Method method = ExcelReaderImpl.class.getDeclaredMethod(
                    "readDirectoryParallel", List.class, List.class);
            method.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<List<String>> result = (List<List<String>>) method.invoke(reader, files, headers);

            assertEquals(headers, result.get(0));
            assertEquals(12, result.size() - 1);
            for (int i = 0; i < 12; i++) {
                assertEquals("文件" + i, result.get(i + 1).get(0));
            }
            assertTrue(maxActive.get() <= executor.getMaximumPoolSize());
        } finally {
            reader.shutdown();
        }
    }

    private static void writeWorkbook(Path path, String name) throws Exception {
        try (Workbook workbook = new HSSFWorkbook();
             FileOutputStream output = new FileOutputStream(path.toFile())) {
            Sheet sheet = workbook.createSheet("流水");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("名称");
            header.createCell(1).setCellValue("金额");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(name);
            row.createCell(1).setCellValue("100");
            workbook.write(output);
        }
    }
}
