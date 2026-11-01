package com.bankflow.io.multisource;

import com.bankflow.model.PropertyRecord;
import com.bankflow.model.VehicleRecord;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.bankflow.util.BankFlowLogger;

import java.io.File;
import java.io.FileInputStream;
import java.math.BigDecimal;
import java.util.*;

/**
 * 家庭资产数据解析工具
 * 从自然资源部和公安部机动车Excel中提取房产和车辆记录
 */
public class FamilyAssetParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(FamilyAssetParser.class);

    /**
     * 解析线索目录下所有房产记录
     */
    public static List<PropertyRecord> parseProperties(File caseDir) {
        List<PropertyRecord> records = new ArrayList<>();
        if (caseDir == null || !caseDir.isDirectory()) return records;

        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) return records;

        log.info("[家庭资产] 扫描房产目录，线索目录：" + caseDir.getAbsolutePath());
        log.info("[家庭资产] 子目录数量：" + subDirs.length);
        boolean foundMatch = false;
        for (File subDir : subDirs) {
            log.info("[家庭资产] 检查子目录：" + subDir.getName());
            if (!subDir.getName().contains("自然资源部")) continue;
            foundMatch = true;
            log.info("[家庭资产] 匹配房产目录：" + subDir.getName());
            File[] files = subDir.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
            if (files == null) continue;
            log.info("[家庭资产] 房产Excel文件数量：" + files.length);

            for (File file : files) {
                try {
                    List<PropertyRecord> fileRecords = parsePropertyFile(file);
                    log.info("[家庭资产] 解析房产文件：" + file.getName() + " -> " + fileRecords.size() + " 条记录");
                    records.addAll(fileRecords);
                } catch (Exception e) {
                    log.warning("[家庭资产] 解析房产文件失败: " + file.getName() + " - " + e.getMessage());
                }
            }
        }
        if (!foundMatch) {
            log.info("[家庭资产] 未找到包含'自然资源部'的子目录");
        }
        log.info("[家庭资产] 房产记录总数：" + records.size());
        return records;
    }

    /**
     * 解析单个房产Excel文件
     */
    private static List<PropertyRecord> parsePropertyFile(File file) throws Exception {
        List<PropertyRecord> records = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            // 解析"房地产权" sheet
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                String sheetName = workbook.getSheetName(s);
                if (!"房地产权".equals(sheetName) && !"预告登记".equals(sheetName)) continue;

                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIndex = buildColumnIndex(headerRow);
                int nameIdx = colIndex.getOrDefault("名称", -1);
                int idCardIdx = colIndex.getOrDefault("证件号码", -1);
                int locationIdx = colIndex.getOrDefault(sheetName.equals("房地产权") ? "房地坐落" : "坐落", -1);
                int areaIdx = colIndex.getOrDefault(sheetName.equals("房地产权") ? "建筑面积(平方米)" : "建筑面积（平方米）", -1);
                int purposeIdx = colIndex.getOrDefault("规划用途", -1);
                int typeIdx = colIndex.getOrDefault("房屋性质", -1);
                int statusIdx = colIndex.getOrDefault("权属状态", -1);
                int dateIdx = colIndex.getOrDefault("登记时间", -1);
                int amountIdx = colIndex.getOrDefault("交易金额(万元)", -1);
                if (amountIdx < 0) amountIdx = colIndex.getOrDefault("交易金额（万元）", -1);
                int coOwnIdx = colIndex.getOrDefault("共有情况", -1);
                int coNameIdx = colIndex.getOrDefault("共有人名称", -1);
                int certIdx = colIndex.getOrDefault("不动产权证号", -1);
                if (certIdx < 0) certIdx = colIndex.getOrDefault("不动产登记证明号", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    String name = getCellStr(row, nameIdx);
                    if (name.isEmpty()) continue;

                    PropertyRecord record = new PropertyRecord();
                    record.setOwnerName(name);
                    record.setOwnerIdCard(getCellStr(row, idCardIdx));
                    record.setLocation(getCellStr(row, locationIdx));
                    record.setArea(parseBigDecimal(getCellStr(row, areaIdx)));
                    record.setPurpose(getCellStr(row, purposeIdx));
                    record.setPropertyType(getCellStr(row, typeIdx));
                    record.setStatus(getCellStr(row, statusIdx));
                    record.setRegisterDate(getCellStr(row, dateIdx));
                    record.setTransactionAmount(parseBigDecimal(getCellStr(row, amountIdx)));
                    record.setCoOwnership(getCellStr(row, coOwnIdx));
                    record.setCoOwnerName(getCellStr(row, coNameIdx));
                    record.setCertificateNo(getCellStr(row, certIdx));
                    record.setSheetType(sheetName);
                    records.add(record);
                }
            }
        }
        return records;
    }

    /**
     * 解析线索目录下所有车辆记录
     */
    public static List<VehicleRecord> parseVehicles(File caseDir) {
        List<VehicleRecord> records = new ArrayList<>();
        if (caseDir == null || !caseDir.isDirectory()) return records;

        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) return records;

        log.info("[家庭资产] 扫描车辆目录，线索目录：" + caseDir.getAbsolutePath());
        boolean foundMatch = false;
        for (File subDir : subDirs) {
            if (!subDir.getName().contains("公安部机动车")) continue;
            foundMatch = true;
            log.info("[家庭资产] 匹配车辆目录：" + subDir.getName());
            File[] files = subDir.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
            if (files == null) continue;
            log.info("[家庭资产] 车辆Excel文件数量：" + files.length);

            for (File file : files) {
                try {
                    List<VehicleRecord> fileRecords = parseVehicleFile(file);
                    log.info("[家庭资产] 解析车辆文件：" + file.getName() + " -> " + fileRecords.size() + " 条记录");
                    records.addAll(fileRecords);
                } catch (Exception e) {
                    log.warning("[家庭资产] 解析车辆文件失败: " + file.getName() + " - " + e.getMessage());
                }
            }
        }
        if (!foundMatch) {
            log.info("[家庭资产] 未找到包含'公安部机动车'的子目录");
        }
        log.info("[家庭资产] 车辆记录总数：" + records.size());
        return records;
    }

    /**
     * 解析单个车辆Excel文件
     */
    private static List<VehicleRecord> parseVehicleFile(File file) throws Exception {
        List<VehicleRecord> records = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                String sheetName = workbook.getSheetName(s);
                if (!"机动车信息".equals(sheetName)) continue;

                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIndex = buildColumnIndex(headerRow);
                int ownerIdx = colIndex.getOrDefault("机动车所有人", -1);
                int idCardIdx = colIndex.getOrDefault("身份证号", -1);
                int plateIdx = colIndex.getOrDefault("号牌号码", -1);
                int plateTypeIdx = colIndex.getOrDefault("号牌种类", -1);
                int brandIdx = colIndex.getOrDefault("中文品牌", -1);
                int colorIdx = colIndex.getOrDefault("车身颜色", -1);
                int regDateIdx = colIndex.getOrDefault("初次登记日期", -1);
                int statusIdx = colIndex.getOrDefault("机动车状态", -1);
                int mortgageIdx = colIndex.getOrDefault("是否抵押/质押", -1);
                int energyIdx = colIndex.getOrDefault("机动车能源种类", -1);
                int dispIdx = colIndex.getOrDefault("机动车发动机排量", -1);
                int addrIdx = colIndex.getOrDefault("住所地址", -1);
                int tempAddrIdx = colIndex.getOrDefault("暂住地址", -1);
                int vinIdx = colIndex.getOrDefault("车辆识别代码", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    String owner = getCellStr(row, ownerIdx);
                    if (owner.isEmpty()) continue;

                    VehicleRecord record = new VehicleRecord();
                    record.setOwnerName(owner);
                    record.setOwnerIdCard(getCellStr(row, idCardIdx));
                    record.setPlateNumber(getCellStr(row, plateIdx));
                    record.setPlateType(getCellStr(row, plateTypeIdx));
                    record.setBrand(getCellStr(row, brandIdx));
                    record.setColor(getCellStr(row, colorIdx));
                    record.setRegisterDate(getCellStr(row, regDateIdx));
                    record.setStatus(getCellStr(row, statusIdx));
                    record.setMortgaged(getCellStr(row, mortgageIdx));
                    record.setEnergyType(getCellStr(row, energyIdx));
                    record.setDisplacement(getCellStr(row, dispIdx));
                    record.setAddress(getCellStr(row, addrIdx));
                    record.setTemporaryAddress(getCellStr(row, tempAddrIdx));
                    record.setVin(getCellStr(row, vinIdx));
                    records.add(record);
                }
            }
        }
        return records;
    }

    private static Map<String, Integer> buildColumnIndex(Row headerRow) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < headerRow.getLastCellNum(); i++) {
            Cell cell = headerRow.getCell(i);
            if (cell != null) {
                String header = getCellStr(headerRow, i).trim();
                if (!header.isEmpty()) index.put(header, i);
            }
        }
        return index;
    }

    private static String getCellStr(Row row, int index) {
        if (row == null || index < 0 || index >= row.getLastCellNum()) return "";
        Cell cell = row.getCell(index);
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING: return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    return cell.getDateCellValue().toString();
                }
                double num = cell.getNumericCellValue();
                if (num == (long) num) return String.valueOf((long) num);
                return String.valueOf(num);
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default: return "";
        }
    }

    private static BigDecimal parseBigDecimal(String str) {
        if (str == null || str.isEmpty()) return null;
        try {
            return new BigDecimal(str.replace(",", "").replace("元", "").trim());
        } catch (Exception e) {
            return null;
        }
    }
}
