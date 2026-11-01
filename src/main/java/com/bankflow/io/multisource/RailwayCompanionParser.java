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
 * 铁路总公司同行人信息（定向查询）解析器
 * 目录名关键字：铁路总公司同行人
 * 文件名格式：姓名_身份证号_案件号_铁路总公司同行人信息.xlsx
 * 
 * Sheet1（同行人员信息）：同行人序号、姓名、证件类型、证件号码、手机号码、固定电话、性别、国籍、电子邮箱、旅客类型、生日
 * Sheet2（同行人员客票信息）：同行人序号、姓名、证件号码、同行车次、乘车时间、起始站、终止站、车厢号、席别、席位号、购票人等
 */
public class RailwayCompanionParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(RailwayCompanionParser.class);

    private static final String DIR_KEYWORD = "铁路总公司同行人";
    // 文件名格式：姓名_身份证号_案件号_...
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    // 不需要存入details的列
    private static final Set<String> SKIP_DETAIL_COLUMNS = new HashSet<>(Arrays.asList(
            "同行人序号", "同行人姓名", "姓名", "证件号码", "身份证号"
    ));

    @Override
    public String getDataSourceName() {
        return "铁路同行人";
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

                // 解析Sheet1提取同行人基本信息
                List<PersonInfo> companions = parseCompanionInfo(file);
                persons.addAll(companions);

            } catch (Exception e) {
                log.warning("[铁路同行人] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 遍历目录下所有Excel文件，提取每个人的铁路同行关系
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
                log.info("[铁路同行人] " + subjectName + " → 提取 " + fileRels.size() + " 条同行关系");
            } catch (Exception e) {
                log.warning("[铁路同行人] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        log.info("[铁路同行人] 关系提取完成: " + relationships.size() + " 条");
        return relationships;
    }

    /**
     * 解析Sheet1（同行人员信息），提取同行人基本信息
     */
    private List<PersonInfo> parseCompanionInfo(File file) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheet("同行人员信息");
            if (sheet == null) sheet = workbook.getSheetAt(0);
            if (sheet == null) return persons;

            // 读取表头，找到各列索引
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return persons;

            Map<String, Integer> colIndex = new HashMap<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                String h = getCellStringValue(headerRow.getCell(c));
                if (!h.isEmpty()) colIndex.put(h, c);
            }

            int nameCol = colIndex.getOrDefault("同行人姓名", -1);
            int idCol = colIndex.getOrDefault("证件号码", -1);
            int phoneCol = colIndex.getOrDefault("手机号码", -1);
            int genderCol = colIndex.getOrDefault("性别", -1);
            int emailCol = colIndex.getOrDefault("电子邮箱", -1);
            int birthdayCol = colIndex.getOrDefault("生日", -1);

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String name = nameCol >= 0 ? getCellStringValue(row.getCell(nameCol)) : "";
                String idCard = idCol >= 0 ? getCellStringValue(row.getCell(idCol)) : "";
                String phone = phoneCol >= 0 ? getCellStringValue(row.getCell(phoneCol)) : "";

                if (name.isEmpty()) continue;

                PersonInfo person = new PersonInfo(name, idCard, phone.isEmpty() ? null : phone);
                person.addDataSource(getDataSourceName());
                person.incrementRecordCount();

                // 存储扩展属性
                if (genderCol >= 0) {
                    String gender = getCellStringValue(row.getCell(genderCol));
                    if (!gender.isEmpty()) person.setAttribute("性别", gender);
                }
                if (emailCol >= 0) {
                    String email = getCellStringValue(row.getCell(emailCol));
                    if (!email.isEmpty()) person.setAttribute("电子邮箱", email);
                }
                if (birthdayCol >= 0) {
                    String birthday = getCellStringValue(row.getCell(birthdayCol));
                    if (!birthday.isEmpty()) person.setAttribute("出生日期", birthday);
                }

                persons.add(person);
            }
        }

        return persons;
    }

    /**
     * 解析Sheet2（同行人员客票信息），提取同行关系
     * 按同行人分组，统计同行次数，收集乘车详情
     */
    private List<RelationshipInfo> parseRelationshipsFromExcel(File file, String targetName) throws Exception {
        List<RelationshipInfo> relationships = new ArrayList<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            Sheet sheet = workbook.getSheet("同行人员客票信息");
            if (sheet == null) sheet = workbook.getSheetAt(1);
            if (sheet == null) return relationships;

            // 读取表头
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return relationships;

            List<String> headers = new ArrayList<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                headers.add(getCellStringValue(headerRow.getCell(c)));
            }

            // 找到关键列索引
            Map<String, Integer> colIndex = new HashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                if (!headers.get(c).isEmpty()) colIndex.put(headers.get(c), c);
            }

            int nameCol = colIndex.getOrDefault("同行人姓名", -1);
            int idCol = colIndex.getOrDefault("证件号码", -1);
            int trainCol = colIndex.getOrDefault("同行车次", -1);
            int timeCol = colIndex.getOrDefault("乘车时间", -1);
            int fromCol = colIndex.getOrDefault("乘车起始站", -1);
            int toCol = colIndex.getOrDefault("乘车终止站", -1);
            int seatCol = colIndex.getOrDefault("席别", -1);

            // 按同行人分组统计
            Map<String, RelationshipInfo> relMap = new LinkedHashMap<>();
            Map<String, StringBuilder> ticketStrMap = new LinkedHashMap<>();

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                String name = nameCol >= 0 ? getCellStringValue(row.getCell(nameCol)) : "";
                if (name.isEmpty()) continue;

                // 跳过主体人自己的记录
                if (name.equals(targetName)) continue;

                String idCard = idCol >= 0 ? getCellStringValue(row.getCell(idCol)) : "";

                RelationshipInfo rel = relMap.get(name);
                if (rel == null) {
                    rel = new RelationshipInfo(targetName, name, "铁路同行");
                    rel.addDataSource("铁路同行人");
                    if (!idCard.isEmpty()) {
                        rel.setIdCard(idCard);
                    }
                    relMap.put(name, rel);
                    ticketStrMap.put(name, new StringBuilder());
                }
                rel.incrementEvidence();

                // 拼接乘车记录字符串
                StringBuilder sb = ticketStrMap.get(name);
                if (sb.length() > 0) sb.append("\n");
                String train = trainCol >= 0 ? getCellStringValue(row.getCell(trainCol)) : "";
                String time = timeCol >= 0 ? getCellStringValue(row.getCell(timeCol)) : "";
                String from = fromCol >= 0 ? getCellStringValue(row.getCell(fromCol)) : "";
                String to = toCol >= 0 ? getCellStringValue(row.getCell(toCol)) : "";
                // 格式: "G3 2024-03-07 北京南→上海"
                if (!train.isEmpty() || !time.isEmpty() || !from.isEmpty()) {
                    sb.append(train);
                    if (!time.isEmpty()) sb.append(" ").append(time.length() > 10 ? time.substring(0, 10) : time);
                    if (!from.isEmpty() || !to.isEmpty()) {
                        sb.append(" ").append(from).append("→").append(to);
                    }
                }
            }

            // 将拼接好的乘车记录存入details
            for (Map.Entry<String, StringBuilder> entry : ticketStrMap.entrySet()) {
                String str = entry.getValue().toString();
                if (!str.isEmpty()) {
                    relMap.get(entry.getKey()).putDetail("同行记录", str);
                }
            }

            relationships.addAll(relMap.values());
        }

        return relationships;
    }

    private String getCellStringValue(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    java.util.Date date = cell.getDateCellValue();
                    return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(date);
                }
                double value = cell.getNumericCellValue();
                if (value == Math.floor(value) && !Double.isInfinite(value)) {
                    return String.valueOf((long) value);
                }
                return String.valueOf(value);
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try {
                    return cell.getStringCellValue().trim();
                } catch (Exception e) {
                    try {
                        return String.valueOf((long) cell.getNumericCellValue());
                    } catch (Exception e2) {
                        return "";
                    }
                }
            default:
                return "";
        }
    }
}
