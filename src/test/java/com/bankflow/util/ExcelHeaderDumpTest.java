package com.bankflow.util;

import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.io.PrintWriter;

public class ExcelHeaderDumpTest {
    @Test
    public void dumpHeaders() throws Exception {
        String path = "c:\\Users\\David\\Desktop\\test\\20260708工行查询结果.xlsx";
        String outPath = "c:\\Users\\David\\Desktop\\test\\icbc_dump.txt";
        try (FileInputStream fis = new FileInputStream(path);
             Workbook wb = WorkbookFactory.create(fis, "");
             PrintWriter pw = new PrintWriter(new OutputStreamWriter(new FileOutputStream(outPath), "UTF-8"))) {
            Sheet sheet = wb.getSheetAt(0);
            pw.println("=== ICBC Excel Structure ===");
            pw.println("Sheet: " + sheet.getSheetName());
            pw.println("Total rows: " + (sheet.getLastRowNum() + 1));
            
            for (int r = 0; r <= Math.min(5, sheet.getLastRowNum()); r++) {
                Row row = sheet.getRow(r);
                if (row == null) { pw.println("Row " + r + ": (null)"); continue; }
                StringBuilder sb = new StringBuilder("Row " + r + " (cells=" + row.getLastCellNum() + "): ");
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c);
                    String val = "";
                    if (cell != null) {
                        switch (cell.getCellType()) {
                            case STRING: val = cell.getStringCellValue().trim(); break;
                            case NUMERIC: val = String.valueOf(cell.getNumericCellValue()); break;
                            case BOOLEAN: val = String.valueOf(cell.getBooleanCellValue()); break;
                            default: val = "";
                        }
                    }
                    sb.append("[").append(c).append("]=").append(val).append(" | ");
                }
                pw.println(sb.toString());
            }
        }
        System.out.println("Dumped to: " + outPath);
    }
}
