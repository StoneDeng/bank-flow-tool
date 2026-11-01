package com.bankflow.util;

import org.apache.poi.ss.usermodel.*;
import java.io.*;

public class ExcelHeaderDumpCCB {
    public static void main(String[] args) throws Exception {
        String path = "c:\\Users\\David\\Desktop\\test\\批量查询结果_建行test.xlsx";
        try (FileInputStream fis = new FileInputStream(path);
             Workbook wb = WorkbookFactory.create(fis)) {
            Sheet sheet = null;
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                String name = wb.getSheetName(i);
                System.out.println("Sheet " + i + ": " + name);
                if (name.contains("个人活期明细信息")) {
                    sheet = wb.getSheetAt(i);
                }
            }
            if (sheet == null) {
                System.out.println("No transaction sheet found");
                return;
            }
            System.out.println("\nUsing sheet: " + sheet.getSheetName());
            System.out.println("Total rows: " + (sheet.getLastRowNum() + 1));

            for (int r = 0; r <= Math.min(14, sheet.getLastRowNum()); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    System.out.println("\nRow " + (r + 1) + ": [null]");
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                sb.append("\nRow ").append(r + 1).append(" (cells=").append(row.getLastCellNum()).append("): ");
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    if (cell != null) {
                        String val = cell.toString().trim();
                        if (!val.isEmpty()) {
                            sb.append("[").append(c).append("]").append(val).append(" | ");
                        }
                    }
                }
                System.out.println(sb.toString());
            }
        }
    }
}
