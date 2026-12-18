package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.PersonInfo;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公安部人口和户籍信息（定向查询）解析器
 * 目录名关键字：公安部人口和户籍 或 公安部户籍
 * 文件名格式：姓名_身份证号_案件号_公安部人口和户籍信息.xlsx
 *
 * Sheet（基本人员信息）：
 * 姓名、性别、身份证号、民族、出生日期、曾用名、籍贯、身高、职业、户籍地区划、籍贯国家、出生地区划、
 * 出生地国家/地区、兵役情况、死亡日期、文化程度、婚姻状况、户籍地、人员状态、从业单位、照片
 */
public class HouseholdRegistrationParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(HouseholdRegistrationParser.class);

    private static final String DIR_KEYWORD = "公安部"; // 匹配"公安部人口和户籍"或"公安部户籍"
    private static final Pattern FILE_NAME_PATTERN =
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public DataSourceKey getKey() {
        return DataSourceKey.HOUSEHOLD;
    }

    @Override
    public String getDataSourceName() {
        return "公安部户籍";
    }

    @Override
    public boolean canParse(File directory) {
        if (!directory.isDirectory()) return false;
        String dirName = directory.getName();
        return dirName.contains("公安部") && (dirName.contains("人口") || dirName.contains("户籍"));
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        List<PersonInfo> persons = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) ->
                name.endsWith(".xlsx") || name.endsWith(".xls") || name.endsWith(".doc"));
        if (files == null || files.length == 0) return persons;

        // 先解析 xlsx 文件，构建 PersonInfo
        for (File file : files) {
            if (!file.getName().endsWith(".xlsx") && !file.getName().endsWith(".xls")) continue;
            try {
                String rawName = file.getName().replaceAll("\\.(xlsx|xls)$", "");
                Matcher m = FILE_NAME_PATTERN.matcher(rawName);
                String subjectName = "", subjectIdCard = "";
                if (m.matches()) {
                    subjectName = m.group(1).trim();
                    subjectIdCard = m.group(2).trim();
                } else {
                    String[] parts = rawName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                    if (parts.length > 1) subjectIdCard = parts[1].trim();
                }
                if (subjectName.isEmpty()) continue;

                List<PersonInfo> parsedPersons = parseHouseholdRecords(file, subjectName, subjectIdCard);
                persons.addAll(parsedPersons);
                log.info("[公安部户籍] " + subjectName + " → 户籍记录 " + parsedPersons.size() + " 条 (来自: " + file.getName() + ")");
            } catch (Exception e) {
                log.warning("[公安部户籍] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        // 再解析 .doc 文件，仅提取照片合并到已有 PersonInfo
        for (File file : files) {
            if (!file.getName().endsWith(".doc")) continue;
            try {
                String rawName = file.getName().replaceAll("\\.doc$", "");
                Matcher m = FILE_NAME_PATTERN.matcher(rawName);
                String subjectName = "";
                if (m.matches()) {
                    subjectName = m.group(1).trim();
                } else {
                    String[] parts = rawName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                }
                if (subjectName.isEmpty()) continue;

                byte[] photoData = extractPhotoFromDoc(file);
                if (photoData != null) {
                    // 合并到已有的 PersonInfo
                    boolean merged = false;
                    for (PersonInfo p : persons) {
                        if (subjectName.equals(p.getName())) {
                            p.setAttribute("照片", photoData);
                            merged = true;
                            break;
                        }
                    }
                    log.info("[公安部户籍] " + subjectName + " 照片提取" + (merged ? "成功" : "未找到对应PersonInfo")
                            + ", 大小=" + photoData.length + " bytes (来自: " + file.getName() + ")");
                }
            } catch (Exception e) {
                log.warning("[公安部户籍] 照片提取失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 解析户籍记录，可能有多条（正常/注销等状态）
     */
    private List<PersonInfo> parseHouseholdRecords(File file, String subjectName, String subjectIdCard) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = WorkbookFactory.create(fis)) {

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIdx = buildColIndex(headerRow);
                int nameIdx = colIdx.getOrDefault("姓名", -1);
                int genderIdx = colIdx.getOrDefault("性别", -1);
                int idCardIdx = colIdx.getOrDefault("身份证号", -1);
                int nationIdx = colIdx.getOrDefault("民族", -1);
                int birthDateIdx = colIdx.getOrDefault("出生日期", -1);
                int formerNameIdx = colIdx.getOrDefault("曾用名", -1);
                int nativePlaceIdx = colIdx.getOrDefault("籍贯", -1);
                int heightIdx = colIdx.getOrDefault("身高", -1);
                int occupationIdx = colIdx.getOrDefault("职业", -1);
                int educationIdx = colIdx.getOrDefault("文化程度", -1);
                int maritalStatusIdx = colIdx.getOrDefault("婚姻状况", -1);
                int householdAddrIdx = colIdx.getOrDefault("户籍地", -1);
                int statusIdx = colIdx.getOrDefault("人员状态", -1);
                int employerIdx = colIdx.getOrDefault("从业单位", -1);
                int militaryServiceIdx = colIdx.getOrDefault("兵役情况", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    String name = getCellStr(row, nameIdx).trim();
                    if (name.isEmpty() || !name.equals(subjectName)) continue;

                    PersonInfo person = new PersonInfo(name, subjectIdCard);
                    person.addDataSource(getDataSourceName());
                    person.incrementRecordCount();

                    // 提取所有字段到 attributes
                    setAttributeIfNotEmpty(person, "性别", getCellStr(row, genderIdx));
                    setAttributeIfNotEmpty(person, "民族", getCellStr(row, nationIdx));
                    setAttributeIfNotEmpty(person, "出生日期", getCellStr(row, birthDateIdx));
                    setAttributeIfNotEmpty(person, "曾用名", getCellStr(row, formerNameIdx));
                    setAttributeIfNotEmpty(person, "籍贯", getCellStr(row, nativePlaceIdx));
                    setAttributeIfNotEmpty(person, "身高", getCellStr(row, heightIdx));
                    setAttributeIfNotEmpty(person, "职业", getCellStr(row, occupationIdx));
                    setAttributeIfNotEmpty(person, "文化程度", getCellStr(row, educationIdx));
                    setAttributeIfNotEmpty(person, "婚姻状况", getCellStr(row, maritalStatusIdx));
                    setAttributeIfNotEmpty(person, "户籍地", getCellStr(row, householdAddrIdx));
                    setAttributeIfNotEmpty(person, "人员状态", getCellStr(row, statusIdx));
                    setAttributeIfNotEmpty(person, "从业单位", getCellStr(row, employerIdx));
                    setAttributeIfNotEmpty(person, "兵役情况", getCellStr(row, militaryServiceIdx));

                    persons.add(person);
                }
            }
        }
        return persons;
    }

    /**
     * 从 Word XML (.doc) 文件中提取嵌入照片（base64 编码在 <w:binData> 中）
     */
    private byte[] extractPhotoFromDoc(File file) throws Exception {
        byte[] content = Files.readAllBytes(file.toPath());
        String xml = new String(content, "UTF-8");

        Pattern binDataPattern = Pattern.compile("<w:binData[^>]*>(.*?)</w:binData>", Pattern.DOTALL);
        Matcher binMatcher = binDataPattern.matcher(xml);
        if (binMatcher.find()) {
            String base64 = binMatcher.group(1).replaceAll("\\s+", "");
            if (!base64.isEmpty()) {
                return Base64.getDecoder().decode(base64);
            }
        }
        return null;
    }

    private void setAttributeIfNotEmpty(PersonInfo person, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            person.setAttribute(key, value.trim());
        }
    }

    // ==================== 工具方法 ====================

    private static Map<String, Integer> buildColIndex(Row headerRow) {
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
                if (org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell)) {
                    java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd");
                    return sdf.format(cell.getDateCellValue());
                }
                double num = cell.getNumericCellValue();
                if (num == (long) num) return String.valueOf((long) num);
                return String.valueOf(num);
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default: return "";
        }
    }
}
