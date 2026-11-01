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
 * 国家邮政局快递信息（定向查询）解析器
 * 目录名关键字：国家邮政局快递
 * 文件名格式：姓名_身份证号_案件号_国家邮政局快递信息.xlsx
 *
 * Sheet（国家邮政局快递信息）：
 * 快递单号、快递企业名称、寄件日期、寄件人姓名、寄件人身份证号、寄件人电话、寄件详细地址、
 * 收件人姓名、收件人电话、收件详细地址、物品名称
 */
public class ExpressDeliveryParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(ExpressDeliveryParser.class);

    private static final String DIR_KEYWORD = "国家邮政局快递";
    private static final Pattern FILE_NAME_PATTERN =
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    // 预编译正则（地址清洗热路径，每条地址都会调用）
    private static final Pattern ZERO_WIDTH_PATTERN =
        Pattern.compile("[\\u200B-\\u200D\\uFEFF\\u200e\\u200f\\u200c\\u200d]");
    private static final Pattern NOISE_CHAR_PATTERN =
        Pattern.compile("[`'\"~\u200d‎]");
    private static final Pattern SEPARATOR_PATTERN = Pattern.compile("[-~]+");
    private static final Pattern RANDOM_INSERT_PATTERN =
        Pattern.compile("(?<=[\\u4e00-\\u9fa5])[a-zA-Z0-9](?=[\\u4e00-\\u9fa5])");
    private static final Pattern DISTRICT_PATTERN =
        Pattern.compile("([\\u4e00-\\u9fa5]{2,4}(?:区|县|旗))");
    private static final Pattern DUP_CITY_PREFIX_PATTERN =
        Pattern.compile("^([\\u4e00-\\u9fa5]{2,6}市)(?=([\\u4e00-\\u9fa5]))");
    private static final Pattern WS_PATTERN = Pattern.compile("\\s+");
    private static final Pattern PERSON_NAME_NOISE_PATTERN =
        Pattern.compile("[\\u200B-\\u200D\\uFEFF\\u200e\\u200f\\u200c\\u200d‍‎`'\"~]");

    @Override
    public String getDataSourceName() {
        return "国家邮政局快递";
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
                // 从文件名提取主体人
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
                    subject.incrementRecordCount();
                    // 提取主体人的快递地址
                    extractSubjectAddresses(file, subject, subjectName, subjectIdCard);
                    persons.add(subject);
                }

                // 从快递记录中提取其他关联人员
                List<PersonInfo> relatedPersons = parseRelatedPersons(file, subjectName, subjectIdCard);
                persons.addAll(relatedPersons);
                log.info("[国家邮政局快递] " + subjectName + " → 关联人员 " + relatedPersons.size() + " 人 (来自: " + file.getName() + ")");

            } catch (Exception e) {
                log.warning("[国家邮政局快递] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 提取主体人的快递地址（寄件地址和收件地址），存入 PersonInfo.attributes
     * 取出现次数最多的地址作为代表
     */
    private void extractSubjectAddresses(File file, PersonInfo subject, String subjectName, String subjectIdCard) throws Exception {
        Map<String, Integer> sendAddrCount = new LinkedHashMap<>();
        Map<String, Integer> recvAddrCount = new LinkedHashMap<>();
        Map<String, String> sendAddrOriginal = new LinkedHashMap<>();
        Map<String, String> recvAddrOriginal = new LinkedHashMap<>();

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            // 先从寄件记录中提取主体人的电话号码
            String subjectPhone = extractSubjectPhone(workbook, subjectName, subjectIdCard);

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIdx = buildColIndex(headerRow);
                int senderNameIdx = colIdx.getOrDefault("寄件人姓名", -1);
                int senderIdIdx = colIdx.getOrDefault("寄件人身份证号", -1);
                int senderAddrIdx = colIdx.getOrDefault("寄件详细地址", -1);
                int receiverNameIdx = colIdx.getOrDefault("收件人姓名", -1);
                int receiverPhoneIdx = colIdx.getOrDefault("收件人电话", -1);
                int receiverAddrIdx = colIdx.getOrDefault("收件详细地址", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    // 主体人作为寄件人 → 提取寄件地址（优先身份证号匹配）
                    if (isSubjectPerson(row, senderNameIdx, senderIdIdx, subjectName, subjectIdCard)) {
                        String rawAddr = getCellStr(row, senderAddrIdx);
                        String cleaned = cleanExpressAddress(rawAddr);
                        if (!cleaned.isEmpty() && cleaned.length() >= 6) {
                            sendAddrCount.merge(cleaned, 1, Integer::sum);
                            sendAddrOriginal.putIfAbsent(cleaned, rawAddr);
                        }
                    }
                    // 主体人作为收件人 → 提取收件地址（姓名或电话匹配）
                    if (isSubjectReceiver(row, receiverNameIdx, receiverPhoneIdx, subjectName, subjectPhone)) {
                        String rawAddr = getCellStr(row, receiverAddrIdx);
                        String cleaned = cleanExpressAddress(rawAddr);
                        if (!cleaned.isEmpty() && cleaned.length() >= 6) {
                            recvAddrCount.merge(cleaned, 1, Integer::sum);
                            recvAddrOriginal.putIfAbsent(cleaned, rawAddr);
                        }
                    }
                }
            }
        }

        // 取出现次数最多的地址存入 attributes
        if (!sendAddrCount.isEmpty()) {
            String topAddr = sendAddrCount.entrySet().stream()
                    .max(Map.Entry.comparingByValue()).get().getKey();
            subject.setAttribute("快递寄件地址", topAddr);
        }
        if (!recvAddrCount.isEmpty()) {
            String topAddr = recvAddrCount.entrySet().stream()
                    .max(Map.Entry.comparingByValue()).get().getKey();
            subject.setAttribute("快递收件地址", topAddr);
        }
    }

    /**
     * 从快递记录中提取寄件人/收件人（有身份证号或有姓名的）
     */
    private List<PersonInfo> parseRelatedPersons(File file, String subjectName, String subjectIdCard) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();
        Set<String> addedNames = new HashSet<>();
        addedNames.add(subjectName);

        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            // 先从寄件记录中提取主体人的电话号码
            String subjectPhone = extractSubjectPhone(workbook, subjectName, subjectIdCard);

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIdx = buildColIndex(headerRow);
                int senderNameIdx = colIdx.getOrDefault("寄件人姓名", -1);
                int senderIdIdx = colIdx.getOrDefault("寄件人身份证号", -1);
                int senderPhoneIdx = colIdx.getOrDefault("寄件人电话", -1);
                int receiverNameIdx = colIdx.getOrDefault("收件人姓名", -1);
                int receiverPhoneIdx = colIdx.getOrDefault("收件人电话", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    // 跳过主体人自己的记录
                    if (isSubjectPerson(row, senderNameIdx, senderIdIdx, subjectName, subjectIdCard)) continue;
                    if (isSubjectReceiver(row, receiverNameIdx, receiverPhoneIdx, subjectName, subjectPhone)) continue;

                    // 提取寄件人
                    String senderName = cleanPersonName(getCellStr(row, senderNameIdx));
                    String senderId = getCellStr(row, senderIdIdx);
                    if (!senderName.isEmpty() && !addedNames.contains(senderName) && senderName.length() <= 20) {
                        PersonInfo p = new PersonInfo(senderName, senderId.isEmpty() ? null : senderId);
                        p.addDataSource(getDataSourceName());
                        p.incrementRecordCount();
                        if (senderPhoneIdx >= 0) {
                            String phone = getCellStr(row, senderPhoneIdx);
                            if (!phone.isEmpty()) p.setAttribute("电话", phone);
                        }
                        persons.add(p);
                        addedNames.add(senderName);
                    }

                    // 提取收件人
                    String receiverName = cleanPersonName(getCellStr(row, receiverNameIdx));
                    if (!receiverName.isEmpty() && !addedNames.contains(receiverName) && receiverName.length() <= 20) {
                        PersonInfo p = new PersonInfo(receiverName);
                        p.addDataSource(getDataSourceName());
                        p.incrementRecordCount();
                        if (receiverPhoneIdx >= 0) {
                            String phone = getCellStr(row, receiverPhoneIdx);
                            if (!phone.isEmpty()) p.setAttribute("电话", phone);
                        }
                        persons.add(p);
                        addedNames.add(receiverName);
                    }
                }
            }
        }
        return persons;
    }

    /**
     * 提取快递往来关系
     * 主体人寄出→收件人为关联人；主体人收到→寄件人为关联人
     */
    public List<RelationshipInfo> parseAllRelationships(File directory) {
        List<RelationshipInfo> relationships = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null || files.length == 0) return relationships;

        for (File file : files) {
            try {
                // 从文件名提取主体人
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

                // 从文件名提取主体人身份证号
                String subjectIdCard = "";
                Matcher m2 = FILE_NAME_PATTERN.matcher(fileName);
                if (m2.matches()) {
                    subjectIdCard = m2.group(2).trim();
                } else {
                    String[] parts2 = fileName.split("_", 3);
                    if (parts2.length > 1) subjectIdCard = parts2[1].trim();
                }

                // 解析快递记录，建立关系
                // 用 Map 聚合同一人的多次往来
                Map<String, RelationshipInfo> relMap = new LinkedHashMap<>();
                parseExpressRecords(file, subjectName, subjectIdCard, relMap);
                relationships.addAll(relMap.values());

            } catch (Exception e) {
                log.warning("[国家邮政局快递] 关系解析失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        log.info("[国家邮政局快递] 关系提取完成: " + relationships.size() + " 条");
        return relationships;
    }

    private void parseExpressRecords(File file, String subjectName, String subjectIdCard, Map<String, RelationshipInfo> relMap) throws Exception {
        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {

            // 先从寄件记录中提取主体人的电话号码
            String subjectPhone = extractSubjectPhone(workbook, subjectName, subjectIdCard);

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                Row headerRow = sheet.getRow(0);
                if (headerRow == null) continue;

                Map<String, Integer> colIdx = buildColIndex(headerRow);
                int trackNoIdx = colIdx.getOrDefault("快递单号", -1);
                int companyIdx = colIdx.getOrDefault("快递企业名称", -1);
                int dateIdx = colIdx.getOrDefault("寄件日期", -1);
                int senderNameIdx = colIdx.getOrDefault("寄件人姓名", -1);
                int senderIdIdx = colIdx.getOrDefault("寄件人身份证号", -1);
                int senderPhoneIdx = colIdx.getOrDefault("寄件人电话", -1);
                int senderAddrIdx = colIdx.getOrDefault("寄件详细地址", -1);
                int receiverNameIdx = colIdx.getOrDefault("收件人姓名", -1);
                int receiverPhoneIdx = colIdx.getOrDefault("收件人电话", -1);
                int receiverAddrIdx = colIdx.getOrDefault("收件详细地址", -1);
                int itemIdx = colIdx.getOrDefault("物品名称", -1);

                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    String senderName = cleanPersonName(getCellStr(row, senderNameIdx));
                    String receiverName = cleanPersonName(getCellStr(row, receiverNameIdx));
                    if (senderName.isEmpty() || receiverName.isEmpty()) continue;

                    String trackNo = getCellStr(row, trackNoIdx);
                    String company = getCellStr(row, companyIdx);
                    String date = getCellStr(row, dateIdx);
                    String item = getCellStr(row, itemIdx);

                    // 判断主体人是寄件人还是收件人
                    String counterpartName = null;
                    String counterpartAddr = null;
                    String addressType = null;

                    if (isSubjectPerson(row, senderNameIdx, senderIdIdx, subjectName, subjectIdCard)) {
                        // 主体人寄出 → 对方是收件人
                        counterpartName = receiverName;
                        counterpartAddr = cleanExpressAddress(getCellStr(row, receiverAddrIdx));
                        addressType = "快递收件地址";
                    } else if (isSubjectReceiver(row, receiverNameIdx, receiverPhoneIdx, subjectName, subjectPhone)) {
                        // 主体人收到 → 对方是寄件人
                        counterpartName = senderName;
                        counterpartAddr = cleanExpressAddress(getCellStr(row, senderAddrIdx));
                        addressType = "快递寄件地址";
                    }

                    if (counterpartName == null || counterpartName.isEmpty() || counterpartName.length() > 20) continue;

                    // 聚合关系
                    RelationshipInfo rel = relMap.get(counterpartName);
                    if (rel == null) {
                        rel = new RelationshipInfo(subjectName, counterpartName, "快递往来", 10);
                        rel.addDataSource(getDataSourceName());
                        relMap.put(counterpartName, rel);
                    } else {
                        rel.setStrength(rel.getStrength() + 10);
                    }
                    rel.incrementEvidence();

                    // 每条快递记录作为独立明细存入 recordList
                    Map<String, Object> record = new LinkedHashMap<>();
                    if (date != null && !date.isEmpty()) record.put("日期", date);
                    if (company != null && !company.isEmpty()) record.put("快递公司", company);
                    if (trackNo != null && !trackNo.isEmpty()) record.put("快递单号", trackNo);
                    if (item != null && !item.isEmpty()) record.put("物品", item);
                    // 记录方向：寄出/收到
                    if (isSubjectPerson(row, senderNameIdx, senderIdIdx, subjectName, subjectIdCard)) {
                        record.put("方向", "寄出");
                    } else {
                        record.put("方向", "收到");
                    }
                    if (counterpartAddr != null && !counterpartAddr.isEmpty()) {
                        record.put(addressType, counterpartAddr);
                    }
                    rel.addRecord(record);
                }
            }
        }
    }

    /**
     * 判断某行是否为主体人的记录（优先身份证号匹配，回退姓名匹配）
     */
    private static boolean isSubjectPerson(Row row, int nameIdx, int idIdx, String subjectName, String subjectIdCard) {
        // 优先用身份证号匹配
        if (subjectIdCard != null && !subjectIdCard.isEmpty() && idIdx >= 0) {
            String id = getCellStr(row, idIdx).trim();
            if (!id.isEmpty()) {
                return subjectIdCard.equalsIgnoreCase(id);
            }
        }
        // 回退到姓名匹配
        String name = cleanPersonName(getCellStr(row, nameIdx));
        return subjectName.equals(name);
    }

    /**
     * 判断某行收件人是否为主体人（姓名匹配或电话匹配）
     * 收件人姓名可能随意填写（如"冯女士"），电话更可靠
     */
    private static boolean isSubjectReceiver(Row row, int nameIdx, int phoneIdx, String subjectName, String subjectPhone) {
        // 优先用电话匹配
        if (subjectPhone != null && !subjectPhone.isEmpty() && phoneIdx >= 0) {
            String phone = getCellStr(row, phoneIdx).trim();
            if (!phone.isEmpty() && subjectPhone.equals(phone)) {
                return true;
            }
        }
        // 回退到姓名匹配
        String name = cleanPersonName(getCellStr(row, nameIdx));
        return subjectName.equals(name);
    }

    /**
     * 从主体人作为寄件人的记录中提取电话号码
     */
    private static String extractSubjectPhone(Workbook workbook, String subjectName, String subjectIdCard) {
        for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
            Sheet sheet = workbook.getSheetAt(s);
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) continue;

            Map<String, Integer> colIdx = buildColIndex(headerRow);
            int senderNameIdx = colIdx.getOrDefault("寄件人姓名", -1);
            int senderIdIdx = colIdx.getOrDefault("寄件人身份证号", -1);
            int senderPhoneIdx = colIdx.getOrDefault("寄件人电话", -1);
            if (senderPhoneIdx < 0) continue;

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                // 找到主体人作为寄件人的记录，提取其电话
                if (isSubjectPerson(row, senderNameIdx, senderIdIdx, subjectName, subjectIdCard)) {
                    String phone = getCellStr(row, senderPhoneIdx).trim();
                    if (!phone.isEmpty()) {
                        return phone;
                    }
                }
            }
        }
        return null;
    }

    // ==================== 地址清洗 ====================

    /**
     * 激进清洗快递地址
     * 原始地址噪音很大：重复行政区划前缀、零宽字符、随机插入的字母数字
     * 例："北京市北京市丰台区北京北京市丰台区石榴f庄一街8号院" → "丰台区石榴庄一街8号院"
     */
    static String cleanExpressAddress(String addr) {
        if (addr == null) return "";
        String s = addr.trim();
        if (s.isEmpty()) return "";

        // 1. 去除零宽字符和不可见符号
        s = ZERO_WIDTH_PATTERN.matcher(s).replaceAll("");
        s = NOISE_CHAR_PATTERN.matcher(s).replaceAll("");
        
        // 2. 去除分隔符（-、~）
        s = SEPARATOR_PATTERN.matcher(s).replaceAll("");
        
        // 3. 去除随机插入的单个英文字母/数字（夹在两个中文字符之间）
        s = RANDOM_INSERT_PATTERN.matcher(s).replaceAll("");
        
        // 4. 去除重复的行政区划前缀
        //    策略：找到最后一个"XX区"或"XX县"或"XX市"（区级），保留从该区/县开始的内容
        //    例如："北京市北京市丰台区北京北京市丰台区石榴庄..." → 从"丰台区"开始
        Matcher districtMatcher = DISTRICT_PATTERN.matcher(s);
        String lastDistrict = null;
        int lastDistrictStart = -1;
        while (districtMatcher.find()) {
            lastDistrict = districtMatcher.group(1);
            lastDistrictStart = districtMatcher.start();
        }
        if (lastDistrict != null && lastDistrictStart > 0) {
            s = s.substring(lastDistrictStart);
        }

        // 5. 去除残余的"XX市XX市"前缀（如果开头有重复城市名）
        s = DUP_CITY_PREFIX_PATTERN.matcher(s).replaceAll("");

        // 6. 最终清理
        s = WS_PATTERN.matcher(s).replaceAll("").trim();
        return s;
    }

    /**
     * 清理人名中的零宽字符等
     */
    private static String cleanPersonName(String name) {
        if (name == null) return "";
        return PERSON_NAME_NOISE_PATTERN.matcher(name).replaceAll("").trim();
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
                if (DateUtil.isCellDateFormatted(cell)) {
                    java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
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
