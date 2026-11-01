package com.bankflow.util;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.*;

public class ExcelHeaderDump2 {
    public static void main(String[] args) throws Exception {
        String path = "c:\\Users\\David\\Desktop\\test\\20260708工行查询结果.xlsx";
        try (FileInputStream fis = new FileInputStream(path);
             Workbook wb = new XSSFWorkbook(fis)) {
            Sheet sheet = wb.getSheetAt(0);
            System.out.println("Sheet: " + sheet.getSheetName());
            System.out.println("Rows: " + (sheet.getLastRowNum() + 1));
            
            // Print header row (row 1) with index mapping
            Row header = sheet.getRow(1);
            if (header != null) {
                System.out.println("\n=== Header Row (Row 2) ===");
                for (int c = 0; c < header.getLastCellNum(); c++) {
                    Cell cell = header.getCell(c);
                    String val = (cell != null) ? cell.toString().trim() : "";
                    System.out.println("  Col " + c + ": " + val);
                }
            }
            
            // Print first 3 data rows
            System.out.println("\n=== Data Rows ===");
            for (int r = 2; r <= Math.min(4, sheet.getLastRowNum()); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                System.out.println("\n-- Row " + (r+1) + " (cells=" + row.getLastCellNum() + ") --");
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
                    if (!val.isEmpty()) {
                        System.out.println("  [" + c + "] " + val);
                    }
                }
            }
        }
    }
}
