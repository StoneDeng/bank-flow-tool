package com.bankflow.io.multisource;

import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公安部同车违章数据解析器
 * 目录名：公安部同车违章（定向查询）
 * 文件名格式：姓名_身份证号_案件号__序号.xlsx
 * 文件内容：姓名、身份证号、车号牌、同次数、照片
 */
public class SameCarViolationParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(SameCarViolationParser.class);

    private static final String DIR_KEYWORD = "同车违章";
    // 文件名格式：姓名_身份证号_案件号__序号.xlsx
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "同车违章";
    }

    @Override
    public boolean canParse(File directory) {
        return directory.isDirectory() && directory.getName().contains(DIR_KEYWORD);
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        List<PersonInfo> persons = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        
        if (files == null || files.length == 0) {
            return persons;
        }

        for (File file : files) {
            try {
                // 从文件名提取主体人员信息
                String fileName = file.getName().replaceAll("\\.(xlsx|xls)$", "");
                Matcher matcher = FILE_NAME_PATTERN.matcher(fileName);
                        
                String subjectName = "";
                String subjectIdCard = "";
                        
                if (matcher.matches()) {
                    subjectName = matcher.group(1).trim();
                    subjectIdCard = matcher.group(2).trim();
                } else {
                    // 容错：如果文件名格式不匹配，尝试简单分割
                    String[] parts = fileName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                    if (parts.length > 1) subjectIdCard = parts[1].trim();
                }
        
                // 添加主体人员
                if (!subjectName.isEmpty()) {
                    PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                    subject.addDataSource(getDataSourceName());
                    persons.add(subject);
                }
        
                // 解析Excel内容，提取同车人员
                List<PersonInfo> coPersons = parseExcel(file, subjectName);
                persons.addAll(coPersons);
        
            } catch (Exception e) {
                log.warning("[同车违章] 解析文件失败: " + file.getName() + " - " + e.getMessage());
                // 继续处理其他文件，不中断
            }
        }

        return persons;
    }

    /**
     * 遍历目录下所有Excel文件，提取每个人的同车违章关系
     * 每个文件的文件名包含主体人员，文件内容为与该主体同车的人员
     * @param directory 同车违章目录
     * @return 所有主体的关系列表
     */
    public List<RelationshipInfo> parseAllRelationships(File directory) {
        List<RelationshipInfo> relationships = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) {
            return relationships;
        }

        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return relationships;

        for (File file : files) {
            String fileName = file.getName().replaceAll("\\.(xlsx|xls)$", "");
            Matcher matcher = FILE_NAME_PATTERN.matcher(fileName);
            String subjectName = "";

            if (matcher.matches()) {
                subjectName = matcher.group(1).trim();
            } else {
                String[] parts = fileName.split("_", 3);
                if (parts.length > 0) subjectName = parts[0].trim();
            }

            if (subjectName.isEmpty()) continue;

            try {
                List<RelationshipInfo> fileRels = parseRelationshipsFromExcel(file, subjectName);
                relationships.addAll(fileRels);
                log.info("[同车违章] " + subjectName + " → 提取 " + fileRels.size() + " 条同车关系");
            } catch (Exception e) {
                log.warning("[同车违章] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        log.info("[同车违章] 关系提取完成: " + relationships.size() + " 条");
        return relationships;
    }

    // 不需要存入details的列（已在其他字段存储或无展示价值）
    private static final Set<String> SKIP_DETAIL_COLUMNS = new HashSet<>(Arrays.asList(
            "姓名", "身份证号", "同次数", "照片", "图片", "头像"
    ));

    private List<RelationshipInfo> parseRelationshipsFromExcel(File file, String targetName) throws Exception {
        List<RelationshipInfo> relationships = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) return relationships;

            // 读取表头
            Row headerRow = sheet.getRow(0);
            List<String> headers = new ArrayList<>();
            if (headerRow != null) {
                for (int c = 0; c <= headerRow.getLastCellNum(); c++) {
                    String h = getCellStringValue(headerRow.getCell(c));
                    headers.add(h);
                }
            }

            // 跳过标题行，读取所有数据列
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String name = getCellStringValue(row.getCell(0));
                String idCard = getCellStringValue(row.getCell(1));
                String plateNumber = getCellStringValue(row.getCell(2));
                int coCount = getCellIntValue(row.getCell(3));

                if (name != null && !name.isEmpty()) {
                    RelationshipInfo rel = new RelationshipInfo(targetName, name, "同车违章");
                    rel.addDataSource("同车违章");
                    rel.setEvidenceCount(Math.max(coCount, 1));
                    if (!idCard.isEmpty()) {
                        rel.setIdCard(idCard);
                    }
                    // 存储有价值的详细信息（过滤重复和无用列）
                    for (int c = 0; c < headers.size() && c < row.getLastCellNum(); c++) {
                        String header = headers.get(c);
                        String value = getCellStringValue(row.getCell(c));
                        if (header != null && !header.isEmpty() && value != null && !value.isEmpty()
                                && !SKIP_DETAIL_COLUMNS.contains(header)) {
                            rel.putDetail(header, value);
                        }
                    }
                    relationships.add(rel);
                }
            }
        }

        return relationships;
    }

    private List<PersonInfo> parseExcel(File file, String subjectName) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();
        
        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {
            
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) return persons;

            // 跳过标题行，从第2行开始读取
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String name = getCellStringValue(row.getCell(0));
                String idCard = getCellStringValue(row.getCell(1));
                // String plateNumber = getCellStringValue(row.getCell(2)); // 车号牌
                // int coCount = getCellIntValue(row.getCell(3)); // 同次数

                if (name != null && !name.isEmpty()) {
                    PersonInfo person = new PersonInfo(name, idCard);
                    person.addDataSource(getDataSourceName());
                    person.incrementRecordCount();
                    persons.add(person);
                }
            }
        }

        return persons;
    }

    private String getCellStringValue(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                // 身份证号可能是数字，需要特殊处理
                double value = cell.getNumericCellValue();
                if (value == Math.floor(value)) {
                    return String.valueOf((long) value);
                }
                return String.valueOf(value);
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            default:
                return "";
        }
    }

    private int getCellIntValue(Cell cell) {
        if (cell == null) return 0;
        try {
            return (int) cell.getNumericCellValue();
        } catch (Exception e) {
            return 0;
        }
    }
}
