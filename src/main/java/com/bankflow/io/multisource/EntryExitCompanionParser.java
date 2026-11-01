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
 * 公安部同出入境（定向查询）解析器
 * 目录名关键字：公安部同出入境
 * 文件名格式：姓名_身份证号_案件号.xlsx
 * 
 * Sheet（同出入境）：与目标人员同出入境的人员信息
 * 列：姓名、性别、身份证号、年龄、户籍地址、民族、文化程度、同次数
 */
public class EntryExitCompanionParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(EntryExitCompanionParser.class);

    private static final String DIR_KEYWORD = "公安部同出入境";
    private static final String SHEET_NAME = "同出入境";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "公安部";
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

                // 添加目标人员
                if (!subjectName.isEmpty()) {
                    PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                    subject.addDataSource(getDataSourceName());
                    persons.add(subject);
                }

                // 从"同出入境"sheet提取同行人基本信息
                List<PersonInfo> companions = parseCompanionInfo(file);
                persons.addAll(companions);

            } catch (Exception e) {
                log.warning("[同出入境] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 遍历目录下所有Excel文件，提取每个人的同出入境关系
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
                log.info("[同出入境] " + subjectName + " → 提取 " + fileRels.size() + " 条同出入境关系");
            } catch (Exception e) {
                log.warning("[同出入境] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        log.info("[同出入境] 关系提取完成: " + relationships.size() + " 条");
        return relationships;
    }

    /**
     * 从"同出入境"sheet提取同行人基本信息
     */
    private List<PersonInfo> parseCompanionInfo(File file) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();
        try (FileInputStream fis = new FileInputStream(file);
             Workbook wb = new XSSFWorkbook(fis)) {

            Sheet sheet = wb.getSheet(SHEET_NAME);
            if (sheet == null) return persons;

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return persons;

            Map<String, Integer> colIdx = buildColIndex(headerRow);
            int nameCol = colIdx.getOrDefault("姓名", -1);
            int idCol = colIdx.getOrDefault("身份证号", -1);
            int genderCol = colIdx.getOrDefault("性别", -1);
            int ageCol = colIdx.getOrDefault("年龄", -1);
            int addressCol = colIdx.getOrDefault("户籍地址", -1);
            int nationCol = colIdx.getOrDefault("民族", -1);
            int eduCol = colIdx.getOrDefault("文化程度", -1);

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                if (name.isEmpty()) continue;

                String idCard = idCol >= 0 ? getCellStr(row.getCell(idCol)) : "";
                String gender = genderCol >= 0 ? getCellStr(row.getCell(genderCol)) : "";
                String age = ageCol >= 0 ? getCellStr(row.getCell(ageCol)) : "";
                String address = addressCol >= 0 ? getCellStr(row.getCell(addressCol)) : "";
                String nation = nationCol >= 0 ? getCellStr(row.getCell(nationCol)) : "";
                String edu = eduCol >= 0 ? getCellStr(row.getCell(eduCol)) : "";

                PersonInfo p = new PersonInfo(name, idCard);
                p.addDataSource(getDataSourceName());
                p.incrementRecordCount();
                if (!gender.isEmpty()) p.setAttribute("性别", gender);
                if (!age.isEmpty()) p.setAttribute("年龄", age);
                if (!address.isEmpty()) p.setAttribute("户籍地址", address);
                if (!nation.isEmpty()) p.setAttribute("民族", nation);
                if (!edu.isEmpty()) p.setAttribute("文化程度", edu);
                persons.add(p);
            }
        }
        return persons;
    }

    /**
     * 从"同出入境"sheet提取同出入境关系
     */
    private List<RelationshipInfo> parseRelationshipsFromExcel(File file, String targetName) throws Exception {
        List<RelationshipInfo> relationships = new ArrayList<>();
        try (FileInputStream fis = new FileInputStream(file);
             Workbook wb = new XSSFWorkbook(fis)) {

            Sheet sheet = wb.getSheet(SHEET_NAME);
            if (sheet == null) return relationships;

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return relationships;

            Map<String, Integer> colIdx = buildColIndex(headerRow);
            int nameCol = colIdx.getOrDefault("姓名", -1);
            int idCol = colIdx.getOrDefault("身份证号", -1);
            int genderCol = colIdx.getOrDefault("性别", -1);
            int ageCol = colIdx.getOrDefault("年龄", -1);
            int addressCol = colIdx.getOrDefault("户籍地址", -1);
            int nationCol = colIdx.getOrDefault("民族", -1);
            int eduCol = colIdx.getOrDefault("文化程度", -1);
            int countCol = colIdx.getOrDefault("同次数", -1);

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;

                String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                if (name.isEmpty()) continue;
                if (name.equals(targetName)) continue;

                String idCard = idCol >= 0 ? getCellStr(row.getCell(idCol)) : "";
                String key = name + "|" + idCard;

                RelationshipInfo rel = new RelationshipInfo(targetName, name, "同出入境");
                rel.addDataSource("公安部");
                if (!idCard.isEmpty()) {
                    rel.setIdCard(idCard);
                    rel.putDetail("证件号", idCard);
                }

                String gender = genderCol >= 0 ? getCellStr(row.getCell(genderCol)) : "";
                String age = ageCol >= 0 ? getCellStr(row.getCell(ageCol)) : "";
                String address = addressCol >= 0 ? getCellStr(row.getCell(addressCol)) : "";
                String nation = nationCol >= 0 ? getCellStr(row.getCell(nationCol)) : "";
                String edu = eduCol >= 0 ? getCellStr(row.getCell(eduCol)) : "";
                String count = countCol >= 0 ? getCellStr(row.getCell(countCol)) : "";

                if (!gender.isEmpty()) rel.putDetail("性别", gender);
                if (!age.isEmpty()) rel.putDetail("年龄", age);
                if (!address.isEmpty()) rel.putDetail("户籍地址", address);
                if (!nation.isEmpty()) rel.putDetail("民族", nation);
                if (!edu.isEmpty()) rel.putDetail("文化程度", edu);
                if (!count.isEmpty()) {
                    rel.putDetail("同次数", count);
                    try {
                        int cnt = (int) Double.parseDouble(count);
                        rel.setStrength(cnt);
                    } catch (NumberFormatException ignored) {}
                }
                rel.setEvidenceCount(1);

                relationships.add(rel);
            }
        }
        return relationships;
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
                    return new java.text.SimpleDateFormat("yyyy-MM-dd").format(cell.getDateCellValue());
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
