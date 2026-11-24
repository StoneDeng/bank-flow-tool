package com.bankflow.util;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Excel 表头/前几行转储自检：测试内生成最小 xlsx，转储后断言内容，再把临时文件删掉，不依赖桌面外部文件。
 */
public class ExcelHeaderDumpTest {

    @Test
    public void dumpHeaders() throws Exception {
        Path dir = Files.createTempDirectory("bft-excel-dump-");
        Path input = dir.resolve("minimal.xlsx");
        Path outPath = dir.resolve("dump.txt");
        try {
            createMinimalWorkbook(input.toFile());
            dumpHeaders(input.toFile(), outPath.toFile());

            String text = new String(Files.readAllBytes(outPath), StandardCharsets.UTF_8);
            assertTrue(text.contains("=== ICBC Excel Structure ==="), text);
            assertTrue(text.contains("Sheet: 流水"), text);
            assertTrue(text.contains("Row 0"), text);
            assertTrue(text.contains("[0]=交易日期"), text);
            assertTrue(text.contains("[1]=交易金额"), text);
            assertTrue(text.contains("1234.56"), text);
        } finally {
            deleteQuietly(outPath.toFile());
            deleteQuietly(input.toFile());
            deleteQuietly(dir.toFile());
        }
    }

    /** 生成一个两列表头 + 一行数据的最小 xlsx */
    private static void createMinimalWorkbook(File file) throws IOException {
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("流水");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("交易日期");
            header.createCell(1).setCellValue("交易金额");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("2026-03-04");
            row.createCell(1).setCellValue(1234.56);
            try (OutputStream os = new FileOutputStream(file)) {
                wb.write(os);
            }
        }
    }

    private static void dumpHeaders(File path, File outPath) throws Exception {
        try (FileInputStream fis = new FileInputStream(path);
             Workbook wb = WorkbookFactory.create(fis);
             PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                     new FileOutputStream(outPath), StandardCharsets.UTF_8))) {
            Sheet sheet = wb.getSheetAt(0);
            pw.println("=== ICBC Excel Structure ===");
            pw.println("Sheet: " + sheet.getSheetName());
            pw.println("Total rows: " + (sheet.getLastRowNum() + 1));

            for (int r = 0; r <= Math.min(5, sheet.getLastRowNum()); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    pw.println("Row " + r + ": (null)");
                    continue;
                }
                StringBuilder sb = new StringBuilder("Row " + r + " (cells=" + row.getLastCellNum() + "): ");
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c);
                    String val = "";
                    if (cell != null) {
                        switch (cell.getCellType()) {
                            case STRING:
                                val = cell.getStringCellValue().trim();
                                break;
                            case NUMERIC:
                                val = String.valueOf(cell.getNumericCellValue());
                                break;
                            case BOOLEAN:
                                val = String.valueOf(cell.getBooleanCellValue());
                                break;
                            default:
                                val = "";
                        }
                    }
                    sb.append("[").append(c).append("]=").append(val).append(" | ");
                }
                pw.println(sb.toString());
            }
        }
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            // 临时产物删除失败不影响断言，交由系统临时目录回收
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
