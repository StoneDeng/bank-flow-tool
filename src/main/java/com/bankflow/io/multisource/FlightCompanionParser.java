package com.bankflow.io.multisource;

import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 中航信航班同行人信息（定向查询）解析器
 * 目录名关键字：中航信航班同行人
 * 文件名格式：姓名_身份证号_案件号_航班同行人信息.xlsx
 * 
 * Sheet1（同订单同行人(已成行)）：同订单航班同行人
 * Sheet2（同订单同行人(未成行)）：通常为空
 * Sheet3（同乘三次以上同行人）：多次同行记录
 */
public class FlightCompanionParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(FlightCompanionParser.class);

    private static final String DIR_KEYWORD = "中航信航班同行人";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "航班同行人";
    }

    @Override
    public boolean canParse(File directory) {
        return directory.isDirectory() && directory.getName().contains(DIR_KEYWORD);
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        List<PersonInfo> persons = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null || files.length == 0) return persons;

        for (File file : files) {
            try {
                String fileName = file.getName().replaceAll("\\.(xlsx|xls)$", "");
                Matcher m = FILE_NAME_PATTERN.matcher(fileName);
                String subjectName = "", subjectIdCard = "";
                if (m.matches()) {
                    subjectName = m.group(1).trim();
                    subjectIdCard = m.group(2).trim();
                } else {
                    String[] parts = fileName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                    if (parts.length > 1) subjectIdCard = parts[1].trim();
                }

                if (!subjectName.isEmpty()) {
                    PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                    subject.addDataSource(getDataSourceName());
                    persons.add(subject);
                }

                // 从"同订单同行人(已成行)"提取同行人基本信息
                List<PersonInfo> companions = parseCompanionInfo(file);
                persons.addAll(companions);

            } catch (Exception e) {
                log.warning("[航班同行人] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 遍历目录下所有Excel文件，提取每个人的航班同行关系
     */
    public List<RelationshipInfo> parseAllRelationships(File directory) {
        List<RelationshipInfo> relationships = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) return relationships;

        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return relationships;

        for (File file : files) {
            String fileName = file.getName().replaceAll("\\.(xlsx|xls)$", "");
            Matcher m = FILE_NAME_PATTERN.matcher(fileName);
            String subjectName = "";
            if (m.matches()) {
                subjectName = m.group(1).trim();
            } else {
                String[] parts = fileName.split("_", 3);
                if (parts.length > 0) subjectName = parts[0].trim();
            }
            if (subjectName.isEmpty()) continue;

            try {
                List<RelationshipInfo> fileRels = parseRelationshipsFromExcel(file, subjectName);
                relationships.addAll(fileRels);
                log.info("[航班同行人] " + subjectName + " → 提取 " + fileRels.size() + " 条同行关系");
            } catch (Exception e) {
                log.warning("[航班同行人] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        log.info("[航班同行人] 关系提取完成: " + relationships.size() + " 条");
        return relationships;
    }

    /**
     * 从"同订单同行人(已成行)"和"同乘三次以上同行人"提取同行人基本信息
     * 两个sheet的数据合并去重（按身份证号）
     */
    private List<PersonInfo> parseCompanionInfo(File file) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();
        Map<String, PersonInfo> personByIdCard = new LinkedHashMap<>();
        try (FileInputStream fis = new FileInputStream(file);
             Workbook wb = new XSSFWorkbook(fis)) {

            // 从两个sheet提取
            String[] sheetNames = {"同订单同行人(已成行)", "同乘三次以上同行人"};
            for (String sheetName : sheetNames) {
                Sheet sheet = wb.getSheet(sheetName);
                if (sheet == null) continue;

                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIdx = buildColIndex(headerRow);
                int nameCol = colIdx.getOrDefault("旅客中文姓名", -1);
                int idCol = colIdx.getOrDefault("旅客证件号", -1);
                int phoneCol = colIdx.getOrDefault("手机号", -1);

                for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) continue;
                    String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                    if (name.isEmpty()) continue;

                    String idCard = idCol >= 0 ? getCellStr(row.getCell(idCol)) : "";
                    String phone = phoneCol >= 0 ? getCellStr(row.getCell(phoneCol)) : "";

                    // 按身份证号去重，保留已有信息（如手机号）
                    if (!idCard.isEmpty()) {
                        PersonInfo existing = personByIdCard.get(idCard);
                        if (existing != null) {
                            // 补充手机号（如果之前没有）
                            if (existing.getPhone() == null && !phone.isEmpty()) {
                                existing.setPhone(phone);
                            }
                            existing.incrementRecordCount();
                            continue;
                        }
                    }

                    PersonInfo p = new PersonInfo(name, idCard, phone.isEmpty() ? null : phone);
                    p.addDataSource(getDataSourceName());
                    p.incrementRecordCount();
                    if (!idCard.isEmpty()) {
                        personByIdCard.put(idCard, p);
                    }
                    persons.add(p);
                }
            }
        }
        return persons;
    }

    /**
     * 从"同订单同行人(已成行)"和"同乘三次以上同行人"提取同行关系
     * 按同行人分组，收集航班记录
     */
    private List<RelationshipInfo> parseRelationshipsFromExcel(File file, String targetName) throws Exception {
        List<RelationshipInfo> relationships = new ArrayList<>();
        try (FileInputStream fis = new FileInputStream(file);
             Workbook wb = new XSSFWorkbook(fis)) {

            // 共享map，两个sheet的数据合并到同一个RelationshipInfo
            Map<String, RelationshipInfo> relMap = new LinkedHashMap<>();
            Map<String, StringBuilder> flightStrMap = new LinkedHashMap<>();

            // 解析"同订单同行人(已成行)"
            Sheet sheet1 = wb.getSheet("同订单同行人(已成行)");
            if (sheet1 != null) {
                parseSheetRelationships(sheet1, targetName, relMap, flightStrMap);
            }

            // 解析"同乘三次以上同行人"
            Sheet sheet3 = wb.getSheet("同乘三次以上同行人");
            if (sheet3 != null) {
                parseSheetRelationships(sheet3, targetName, relMap, flightStrMap);
            }

            // 将航班记录存入details
            for (Map.Entry<String, StringBuilder> entry : flightStrMap.entrySet()) {
                String str = entry.getValue().toString();
                if (!str.isEmpty()) {
                    relMap.get(entry.getKey()).putDetail("航班记录", str);
                }
            }

            relationships.addAll(relMap.values());
        }
        return relationships;
    }

    /**
     * 解析单个sheet的同行关系（共享relMap和flightStrMap，支持多sheet合并）
     */
    private void parseSheetRelationships(Sheet sheet, String targetName, 
                                          Map<String, RelationshipInfo> relMap,
                                          Map<String, StringBuilder> flightStrMap) throws Exception {
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) return;

        Map<String, Integer> colIdx = buildColIndex(headerRow);
        int nameCol = colIdx.getOrDefault("旅客中文姓名", -1);
        int idCol = colIdx.getOrDefault("旅客证件号", -1);
        int airlineCol = colIdx.getOrDefault("航空公司", -1);
        int flightCol = colIdx.getOrDefault("航班号", -1);
        int depDateCol = colIdx.getOrDefault("起飞日期", -1);
        int depTimeCol = colIdx.getOrDefault("起飞时间", -1);
        int arrDateCol = colIdx.getOrDefault("到达日期", -1);
        int arrTimeCol = colIdx.getOrDefault("到达时间", -1);
        int depAirportCol = colIdx.getOrDefault("起飞机场", -1);
        int arrAirportCol = colIdx.getOrDefault("到达机场", -1);

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;

            String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
            if (name.isEmpty()) continue;
            if (name.equals(targetName)) continue;

            // 检查是否是无记录行
            if (name.contains("无记录") || name.contains("暂无")) continue;

            String idCard = idCol >= 0 ? getCellStr(row.getCell(idCol)) : "";
            String key = name + "|" + idCard;

            RelationshipInfo rel = relMap.get(key);
            if (rel == null) {
                rel = new RelationshipInfo(targetName, name, "航班同行");
                rel.addDataSource("航班同行人");
                if (!idCard.isEmpty()) {
                    rel.setIdCard(idCard);
                    rel.putDetail("证件号", idCard);
                }
                relMap.put(key, rel);
                flightStrMap.put(key, new StringBuilder());
            }
            rel.incrementEvidence();

            // 拼接航班记录
            StringBuilder sb = flightStrMap.get(key);
            if (sb.length() > 0) sb.append("\n");

            String airline = airlineCol >= 0 ? getCellStr(row.getCell(airlineCol)) : "";
            String flight = flightCol >= 0 ? getCellStr(row.getCell(flightCol)) : "";
            String depDate = depDateCol >= 0 ? getCellStr(row.getCell(depDateCol)) : "";
            String depTime = depTimeCol >= 0 ? getCellStr(row.getCell(depTimeCol)) : "";
            String arrDate = arrDateCol >= 0 ? getCellStr(row.getCell(arrDateCol)) : "";
            String arrTime = arrTimeCol >= 0 ? getCellStr(row.getCell(arrTimeCol)) : "";
            String depAirport = depAirportCol >= 0 ? getCellStr(row.getCell(depAirportCol)) : "";
            String arrAirport = arrAirportCol >= 0 ? getCellStr(row.getCell(arrAirportCol)) : "";

            // 格式: "CA1150 2024-07-17 15:00 东胜机场→首都机场"
            if (!airline.isEmpty() || !flight.isEmpty()) {
                sb.append(airline).append(flight);
            }
            if (!depDate.isEmpty()) {
                sb.append(" ").append(formatDate(depDate));
            }
            if (!depTime.isEmpty()) {
                sb.append(" ").append(depTime.length() > 5 ? depTime.substring(0, 5) : depTime);
            }
            if (!depAirport.isEmpty() || !arrAirport.isEmpty()) {
                sb.append(" ").append(depAirport).append("→").append(arrAirport);
            }
        }
    }

    /**
     * 格式化日期：20240717 → 2024-07-17
     */
    private String formatDate(String dateStr) {
        if (dateStr == null || dateStr.length() < 8) return dateStr;
        // 已经是 yyyy-MM-dd 格式
        if (dateStr.contains("-")) return dateStr.length() > 10 ? dateStr.substring(0, 10) : dateStr;
        // yyyyMMdd 格式
        if (dateStr.length() >= 8) {
            return dateStr.substring(0, 4) + "-" + dateStr.substring(4, 6) + "-" + dateStr.substring(6, 8);
        }
        return dateStr;
    }

    private Map<String, Integer> buildColIndex(Row headerRow) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int c = 0; c < headerRow.getLastCellNum(); c++) {
            String h = getCellStr(headerRow.getCell(c));
            if (!h.isEmpty()) map.put(h, c);
        }
        return map;
    }

    private String getCellStr(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(cell.getDateCellValue());
                }
                double v = cell.getNumericCellValue();
                if (v == Math.floor(v) && !Double.isInfinite(v)) return String.valueOf((long) v);
                return String.valueOf(v);
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try { return cell.getStringCellValue().trim(); }
                catch (Exception e) {
                    try { return String.valueOf((long) cell.getNumericCellValue()); }
                    catch (Exception e2) { return ""; }
                }
            default:
                return "";
        }
    }
}
