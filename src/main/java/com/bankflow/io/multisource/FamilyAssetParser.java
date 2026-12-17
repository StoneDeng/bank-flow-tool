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
 *
 * 解析结果按文件缓存（指纹 = 修改时间 + 文件长度），供 PropertyParser 与本类共用：
 * 同一批源文件在整条主链路中只被物理打开一次。每轮分析开始时调用 {@link #clearCache()}。
 */
public class FamilyAssetParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(FamilyAssetParser.class);

    private static final Map<String, CachedPropertyFile> PROPERTY_CACHE = new HashMap<>();
    private static final Map<String, CachedVehicleFile> VEHICLE_CACHE = new HashMap<>();

    /** 新一轮分析开始：丢弃上一轮的解析缓存 */
    public static synchronized void clearCache() {
        PROPERTY_CACHE.clear();
        VEHICLE_CACHE.clear();
    }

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
                    List<PropertyRecord> fileRecords = toPropertyRecords(readPropertyRows(file));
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
     * 读取单个房产Excel的全部数据行（含共有人列，供 PropertyParser 复用）。
     * 同一文件只物理打开一次，之后命中缓存。
     */
    static synchronized List<PropertyRow> readPropertyRows(File file) throws Exception {
        String key = file.getAbsolutePath();
        long stamp = file.lastModified() * 31 + file.length();
        CachedPropertyFile cached = PROPERTY_CACHE.get(key);
        if (cached != null && cached.stamp == stamp) return cached.rows;

        List<PropertyRow> rows = parsePropertyRows(file);
        PROPERTY_CACHE.put(key, new CachedPropertyFile(stamp, rows));
        return rows;
    }

    private static List<PropertyRow> parsePropertyRows(File file) throws Exception {
        List<PropertyRow> rows = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = WorkbookFactory.create(fis)) {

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
                int coIdTypeIdx = colIndex.getOrDefault("共有人证件类型", -1);
                int coIdCardIdx = colIndex.getOrDefault("共有人证件号码", -1);
                int certIdx = colIndex.getOrDefault("不动产权证号", -1);
                if (certIdx < 0) certIdx = colIndex.getOrDefault("不动产登记证明号", -1);
                int unitIdx = colIndex.getOrDefault("不动产单元号", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    PropertyRow record = new PropertyRow();
                    record.sheetType = sheetName;
                    record.ownerName = getCellStr(row, nameIdx);
                    record.ownerIdCard = getCellStr(row, idCardIdx);
                    record.location = getCellStr(row, locationIdx);
                    record.area = getCellStr(row, areaIdx);
                    record.purpose = getCellStr(row, purposeIdx);
                    record.propertyType = getCellStr(row, typeIdx);
                    record.status = getCellStr(row, statusIdx);
                    record.registerDate = getCellStr(row, dateIdx);
                    record.transactionAmount = getCellStr(row, amountIdx);
                    record.coOwnership = getCellStr(row, coOwnIdx);
                    record.coOwnerName = getCellStr(row, coNameIdx);
                    record.coOwnerIdType = getCellStr(row, coIdTypeIdx);
                    record.coOwnerIdCard = getCellStr(row, coIdCardIdx);
                    record.certificateNo = getCellStr(row, certIdx);
                    record.unitNo = getCellStr(row, unitIdx);
                    rows.add(record);
                }
            }
        }
        return rows;
    }

    /** 数据行 → 房产记录：保持原有"名称非空才计入"的口径与字段映射 */
    private static List<PropertyRecord> toPropertyRecords(List<PropertyRow> rows) {
        List<PropertyRecord> records = new ArrayList<>(rows.size());
        for (PropertyRow row : rows) {
            if (row.ownerName == null || row.ownerName.isEmpty()) continue;
            PropertyRecord record = new PropertyRecord();
            record.setOwnerName(row.ownerName);
            record.setOwnerIdCard(row.ownerIdCard);
            record.setLocation(row.location);
            record.setArea(parseBigDecimal(row.area));
            record.setPurpose(row.purpose);
            record.setPropertyType(row.propertyType);
            record.setStatus(row.status);
            record.setRegisterDate(row.registerDate);
            record.setTransactionAmount(parseBigDecimal(row.transactionAmount));
            record.setCoOwnership(row.coOwnership);
            record.setCoOwnerName(row.coOwnerName);
            record.setCertificateNo(row.certificateNo);
            record.setUnitNo(row.unitNo);
            record.setSheetType(row.sheetType);
            records.add(record);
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
            // 排除「公安部机动车违章信息」「公安部交通违法」目录：同含「公安部机动车」子串，但不是车辆登记表
            String subDirName = subDir.getName();
            if (!subDirName.contains("公安部机动车")
                    || subDirName.contains("违章") || subDirName.contains("违法")) continue;
            foundMatch = true;
            log.info("[家庭资产] 匹配车辆目录：" + subDir.getName());
            File[] files = subDir.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
            if (files == null) continue;
            log.info("[家庭资产] 车辆Excel文件数量：" + files.length);

            for (File file : files) {
                try {
                    List<VehicleRecord> fileRecords = toVehicleRecords(readVehicleRows(file));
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

    /** 读取单个车辆Excel的全部数据行；同一文件只物理打开一次，之后命中缓存 */
    static synchronized List<VehicleRow> readVehicleRows(File file) throws Exception {
        String key = file.getAbsolutePath();
        long stamp = file.lastModified() * 31 + file.length();
        CachedVehicleFile cached = VEHICLE_CACHE.get(key);
        if (cached != null && cached.stamp == stamp) return cached.rows;

        List<VehicleRow> rows = parseVehicleRows(file);
        VEHICLE_CACHE.put(key, new CachedVehicleFile(stamp, rows));
        return rows;
    }

    private static List<VehicleRow> parseVehicleRows(File file) throws Exception {
        List<VehicleRow> rows = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = WorkbookFactory.create(fis)) {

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

                    VehicleRow record = new VehicleRow();
                    record.ownerName = getCellStr(row, ownerIdx);
                    record.ownerIdCard = getCellStr(row, idCardIdx);
                    record.plateNumber = getCellStr(row, plateIdx);
                    record.plateType = getCellStr(row, plateTypeIdx);
                    record.brand = getCellStr(row, brandIdx);
                    record.color = getCellStr(row, colorIdx);
                    record.registerDate = getCellStr(row, regDateIdx);
                    record.status = getCellStr(row, statusIdx);
                    record.mortgaged = getCellStr(row, mortgageIdx);
                    record.energyType = getCellStr(row, energyIdx);
                    record.displacement = getCellStr(row, dispIdx);
                    record.address = getCellStr(row, addrIdx);
                    record.temporaryAddress = getCellStr(row, tempAddrIdx);
                    record.vin = getCellStr(row, vinIdx);
                    rows.add(record);
                }
            }
        }
        return rows;
    }

    /** 数据行 → 车辆记录：保持原有"所有人非空才计入"的口径与字段映射 */
    private static List<VehicleRecord> toVehicleRecords(List<VehicleRow> rows) {
        List<VehicleRecord> records = new ArrayList<>(rows.size());
        for (VehicleRow row : rows) {
            if (row.ownerName == null || row.ownerName.isEmpty()) continue;
            VehicleRecord record = new VehicleRecord();
            record.setOwnerName(row.ownerName);
            record.setOwnerIdCard(row.ownerIdCard);
            record.setPlateNumber(row.plateNumber);
            record.setPlateType(row.plateType);
            record.setBrand(row.brand);
            record.setColor(row.color);
            record.setRegisterDate(row.registerDate);
            record.setStatus(row.status);
            record.setMortgaged(row.mortgaged);
            record.setEnergyType(row.energyType);
            record.setDisplacement(row.displacement);
            record.setAddress(row.address);
            record.setTemporaryAddress(row.temporaryAddress);
            record.setVin(row.vin);
            records.add(record);
        }
        return records;
    }

    /** 房产单行原始值（含共有人证件列，PropertyParser 复用同一份解析结果） */
    static final class PropertyRow {
        String sheetType;
        String ownerName;
        String ownerIdCard;
        String location;
        String area;
        String purpose;
        String propertyType;
        String status;
        String registerDate;
        String transactionAmount;
        String coOwnership;
        String coOwnerName;
        String coOwnerIdType;
        String coOwnerIdCard;
        String certificateNo;
        String unitNo;
    }

    /** 车辆单行原始值 */
    static final class VehicleRow {
        String ownerName;
        String ownerIdCard;
        String plateNumber;
        String plateType;
        String brand;
        String color;
        String registerDate;
        String status;
        String mortgaged;
        String energyType;
        String displacement;
        String address;
        String temporaryAddress;
        String vin;
    }

    private static final class CachedPropertyFile {
        final long stamp;
        final List<PropertyRow> rows;

        CachedPropertyFile(long stamp, List<PropertyRow> rows) {
            this.stamp = stamp;
            this.rows = rows;
        }
    }

    private static final class CachedVehicleFile {
        final long stamp;
        final List<VehicleRow> rows;

        CachedVehicleFile(long stamp, List<VehicleRow> rows) {
            this.stamp = stamp;
            this.rows = rows;
        }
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
