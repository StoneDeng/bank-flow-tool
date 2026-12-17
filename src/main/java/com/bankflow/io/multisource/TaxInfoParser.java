package com.bankflow.io.multisource;

import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 国税（定向查询）解析器 — 个人所得税信息
 * 目录名关键字：国税
 * 文件名格式：姓名_身份证号_案件号_个人所得税.xlsx
 * 
 * Sheet1（个人所得税-基本信息）：姓名/证件/手机、家庭成员、任职受雇单位、银行卡
 * Sheet2（个人所得税-收入纳税明细）：月度收入、扣缴义务人等
 */
public class TaxInfoParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(TaxInfoParser.class);

    private static final String DIR_KEYWORD = "国税";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "国税";
    }

    @Override
    public boolean canParse(File directory) {
        return directory.isDirectory() && directory.getName().contains(DIR_KEYWORD);
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        return new ArrayList<>(parseBundle(directory).persons);
    }

    /**
     * 提取关系：家庭成员关系 + 任职受雇关系
     */
    public List<RelationshipInfo> parseAllRelationships(File directory) {
        return new ArrayList<>(parseBundle(directory).relationships);
    }

    @Override
    public List<RelationshipInfo> parseRelationships(File directory) {
        return parseAllRelationships(directory);
    }

    @Override
    public DataSourceParser.ParseResult parseAll(File directory) {
        ParseBundle bundle = parseBundle(directory);
        return new DataSourceParser.ParseResult(
                new ArrayList<>(bundle.persons), new ArrayList<>(bundle.relationships));
    }

    // ==================== 个税申报收入（收支缺口审计用） ====================

    /**
     * 解析"个人所得税-收入纳税明细"，提取每人每月的申报收入额。
     * 表头按关键词定位（不同导出模板列序不一致），金额列优先"收入额"，退而取"收入"。
     */
    public List<TaxIncomeRecord> parseIncomeRecords(File directory) {
        return new ArrayList<>(parseBundle(directory).incomeRecords);
    }

    /** 单次解析结果：同一批文件只打开一次，人物/关系/收入三个入口按需取用 */
    public static final class ParseBundle {
        public final List<PersonInfo> persons = new ArrayList<>();
        public final List<RelationshipInfo> relationships = new ArrayList<>();
        public final List<TaxIncomeRecord> incomeRecords = new ArrayList<>();
    }

    private static final class CachedBundle {
        private final String fingerprint;
        private final ParseBundle bundle;

        private CachedBundle(String fingerprint, ParseBundle bundle) {
            this.fingerprint = fingerprint;
            this.bundle = bundle;
        }
    }

    /** 目录级缓存：key = 绝对路径，value = 文件指纹 + 单次解析结果 */
    private static final int CACHE_MAX = 8;
    private static final Map<String, CachedBundle> CACHE =
            Collections.synchronizedMap(new LinkedHashMap<String, CachedBundle>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedBundle> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    /** 清空目录缓存：每轮分析开始时调用，避免跨轮次复用已被合并修改过的对象 */
    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /** 一次遍历、每个文件只打开一次，产出人物 / 关系 / 个税收入 */
    public ParseBundle parseBundle(File directory) {
        if (directory == null || !directory.isDirectory()) {
            return new ParseBundle();
        }
        File[] files = directory.listFiles((d, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) files = new File[0];

        String fingerprint = fingerprint(files);
        String key = directory.getAbsolutePath();
        synchronized (CACHE) {
            CachedBundle cached = CACHE.get(key);
            if (cached != null && cached.fingerprint.equals(fingerprint)) {
                return cached.bundle;
            }
        }

        ParseBundle computed = computeBundle(files);
        synchronized (CACHE) {
            CACHE.put(key, new CachedBundle(fingerprint, computed));
        }
        return computed;
    }

    private static String fingerprint(File[] files) {
        List<String> parts = new ArrayList<>(files.length);
        for (File f : files) {
            parts.add(f.getName() + ":" + f.length() + ":" + f.lastModified());
        }
        Collections.sort(parts);
        return String.join("|", parts);
    }

    private ParseBundle computeBundle(File[] files) {
        ParseBundle bundle = new ParseBundle();

        for (File file : files) {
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

            // 家庭关系 / 任职受雇 / 个税收入都只来自"个人所得税"文件，排除"登记信息"
            String fileNameLower = file.getName().toLowerCase();
            boolean incomeFile = fileNameLower.contains("个人所得税") && !fileNameLower.contains("登记信息");

            try (FileInputStream fis = new FileInputStream(file);
                 Workbook wb = WorkbookFactory.create(fis)) {

                // 原 parse()：主体人 + 家庭成员
                try {
                    if (!subjectName.isEmpty()) {
                        PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                        subject.addDataSource(getDataSourceName());
                        bundle.persons.add(subject);
                    }
                    if (incomeFile) {
                        List<PersonInfo> family = parseFamilyMembers(wb);
                        bundle.persons.addAll(family);
                        log.info("[国税] " + subjectName + " → 家庭成员 " + family.size()
                                + " 人 (来自: " + file.getName() + ")");
                    }
                } catch (Exception e) {
                    log.warning("[国税] 解析文件失败: " + file.getName() + " - " + e.getMessage());
                }

                // 原 parseAllRelationships()：家庭关系 + 任职受雇
                if (!subjectName.isEmpty() && incomeFile) {
                    try {
                        List<RelationshipInfo> familyRels = parseFamilyRelationships(wb, subjectName);
                        bundle.relationships.addAll(familyRels);
                        List<RelationshipInfo> employerRels = parseEmployerRelationships(wb, subjectName);
                        bundle.relationships.addAll(employerRels);
                        log.info("[国税] " + subjectName + " → 家庭关系 " + familyRels.size()
                                + " 条、任职关系 " + employerRels.size() + " 条 (来自: " + file.getName() + ")");
                    } catch (Exception e) {
                        log.warning("[国税] 关系提取失败: " + file.getName() + " - " + e.getMessage());
                    }
                }

                // 原 parseIncomeRecords()
                if (!subjectName.isEmpty() && incomeFile) {
                    try {
                        List<TaxIncomeRecord> fileRecords = parseIncomeFile(wb, subjectName, file.getName());
                        bundle.incomeRecords.addAll(fileRecords);
                        log.info("[国税] " + subjectName + " → 个税月度收入 " + fileRecords.size()
                                + " 条 (来自: " + file.getName() + ")");
                    } catch (Exception e) {
                        log.warning("[国税] 个税收入解析失败: " + file.getName() + " - " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                log.warning("[国税] 打开文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }
        return bundle;
    }

    private List<TaxIncomeRecord> parseIncomeFile(Workbook wb, String subjectName, String sourceFileName) throws Exception {
        List<TaxIncomeRecord> records = new ArrayList<>();

            Sheet sheet = findSheetByName(wb, "收入纳税明细");
            if (sheet == null) return records;

            // 表头可能在前 5 行内的任意一行
            int headerRowIdx = -1;
            Map<String, Integer> colIdx = null;
            for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 5); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, Integer> candidate = buildColIndex(row);
                if (findCol(candidate, "所得期间", "税款所属期", "所属期") >= 0
                        || findCol(candidate, "收入额", "收入", "所得额") >= 0) {
                    colIdx = candidate;
                    headerRowIdx = r;
                    if (findCol(colIdx, "所得期间", "税款所属期", "所属期") >= 0) break;
                }
            }
            if (colIdx == null || headerRowIdx < 0) return records;

            int periodCol = findCol(colIdx, "所得期间", "税款所属期", "所属期");
            int amountCol = findCol(colIdx, "收入额", "收入", "所得额");
            int employerCol = findCol(colIdx, "扣缴义务人名称", "扣缴义务人");
            if (amountCol < 0) return records;

            for (int r = headerRowIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                BigDecimal amount = getCellAmount(row.getCell(amountCol));
                if (amount == null || amount.compareTo(BigDecimal.ZERO) == 0) continue;

                String period = periodCol >= 0 ? getCellStr(row.getCell(periodCol)) : "";
                int year = 0, month = 0;
                java.util.regex.Matcher pm = Pattern.compile("([\\d]{4})[-/.年]?([\\d]{1,2})").matcher(period);
                if (pm.find()) {
                    year = Integer.parseInt(pm.group(1));
                    month = Integer.parseInt(pm.group(2));
                } else if (period.length() >= 4) {
                    year = Integer.parseInt(period.substring(0, 4));
                }
                if (year <= 0) continue;

                String employer = employerCol >= 0 ? getCellStr(row.getCell(employerCol)) : "";
                records.add(new TaxIncomeRecord(subjectName, year, month, amount, employer, sourceFileName));
            }
        return records;
    }

    private Sheet findSheetByName(Workbook wb, String keyword) {
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (wb.getSheetName(i).contains(keyword)) return wb.getSheetAt(i);
        }
        return null;
    }

    /** 在列索引里按多个候选表头名查找列号，找不到返回 -1 */
    private int findCol(Map<String, Integer> colIdx, String... names) {
        for (String name : names) {
            for (Map.Entry<String, Integer> e : colIdx.entrySet()) {
                if (e.getKey().contains(name)) return e.getValue();
            }
        }
        return -1;
    }

    private BigDecimal getCellAmount(Cell cell) {
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC) {
                return BigDecimal.valueOf(cell.getNumericCellValue());
            }
            String text = getCellStr(cell).replaceAll("[,\\s¥￥元]", "");
            if (text.isEmpty()) return null;
            return new BigDecimal(text);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== Sheet1 解析 ====================

    /**
     * 解析家庭成员 → PersonInfo
     */
    private List<PersonInfo> parseFamilyMembers(Workbook wb) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();

            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null) return persons;

            // 找到"家庭成员"标记行
            int familyStartRow = findSectionStart(sheet, "家庭成员");
            if (familyStartRow < 0) return persons;

            // 下一行是列头：姓名	证件类型	证件号码	出生日期	国籍	关系
            int headerRow = familyStartRow + 1;
            Row hRow = sheet.getRow(headerRow);
            if (hRow == null) return persons;
            Map<String, Integer> colIdx = buildColIndex(hRow);

            int nameCol = colIdx.getOrDefault("姓名", -1);
            int idCol = colIdx.getOrDefault("证件号码", -1);
            int relationCol = colIdx.getOrDefault("关系", -1);
            int birthCol = colIdx.getOrDefault("出生日期", -1);

            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                // 遇到空行或下一个section标记时停止
                if (name.isEmpty() || name.equals("银行卡") || name.equals("登录信息")) break;
                if (name.contains("银行卡") || name.contains("所属行") || name.contains("登录")) break;
                // 过滤占位文本（税务系统无家庭成员时可能返回这些）
                if (name.contains("暂无") || name.contains("无查询") || name.contains("无记录")) continue;

                String idCard = idCol >= 0 ? getCellStr(row.getCell(idCol)) : "";
                String relation = relationCol >= 0 ? getCellStr(row.getCell(relationCol)) : "";
                String birth = birthCol >= 0 ? getCellStr(row.getCell(birthCol)) : "";

                PersonInfo p = new PersonInfo(name, idCard);
                p.addDataSource(getDataSourceName());
                p.incrementRecordCount();
                if (!relation.isEmpty()) p.setAttribute("与主体关系", relation);
                if (!birth.isEmpty()) p.setAttribute("出生日期", birth.length() > 10 ? birth.substring(0, 10) : birth);
                persons.add(p);
            }
        return persons;
    }

    /**
     * 解析家庭关系 → RelationshipInfo
     */
    private List<RelationshipInfo> parseFamilyRelationships(Workbook wb, String targetName) throws Exception {
        List<RelationshipInfo> rels = new ArrayList<>();

            Sheet sheet = wb.getSheetAt(0);
            int familyStartRow = findSectionStart(sheet, "家庭成员");
            if (familyStartRow < 0) return rels;

            int headerRow = familyStartRow + 1;
            Row hRow = sheet.getRow(headerRow);
            if (hRow == null) return rels;
            Map<String, Integer> colIdx = buildColIndex(hRow);

            int nameCol = colIdx.getOrDefault("姓名", -1);
            int relationCol = colIdx.getOrDefault("关系", -1);
            int birthCol = colIdx.getOrDefault("出生日期", -1);

            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                // 遇到空行或下一个section标记时停止：
                // 「任职受雇单位」是家庭成员表之后的新 section，其标题/表头/单位行
                // 若继续按家庭成员解析，会把单位名误写成家庭关系，进而让工资被当成家庭往来
                if (name.isEmpty() || name.equals("银行卡") || name.equals("登录信息")
                        || name.equals("任职受雇单位") || name.equals("单位名称")) break;
                // 如果"姓名"列的值看起来不像人名（包含"行"、"卡"等），也停止
                if (name.contains("银行卡") || name.contains("所属行") || name.contains("登录")) break;
                // 过滤占位文本（税务系统无家庭成员时可能返回这些）
                if (name.contains("暂无") || name.contains("无查询") || name.contains("无记录")) continue;

                String relation = relationCol >= 0 ? getCellStr(row.getCell(relationCol)) : "";
                String birth = birthCol >= 0 ? getCellStr(row.getCell(birthCol)) : "";

                RelationshipInfo rel = new RelationshipInfo(targetName, name, "家庭关系");
                rel.addDataSource("国税");
                rel.setEvidenceCount(1);
                if (!relation.isEmpty()) rel.putDetail("关系", relation);
                if (!birth.isEmpty()) rel.putDetail("出生日期", birth.length() > 10 ? birth.substring(0, 10) : birth);
                rels.add(rel);
            }
        return rels;
    }

    /**
     * 解析任职受雇关系 → RelationshipInfo
     * 去重：同一单位可能有多条记录（不同任职期间），合并为一条
     */
    private List<RelationshipInfo> parseEmployerRelationships(Workbook wb, String targetName) throws Exception {
        List<RelationshipInfo> rels = new ArrayList<>();

            Sheet sheet = wb.getSheetAt(0);
            int empStartRow = findSectionStart(sheet, "任职受雇单位");
            if (empStartRow < 0) return rels;

            int headerRow = empStartRow + 1;
            Row hRow = sheet.getRow(headerRow);
            if (hRow == null) return rels;
            Map<String, Integer> colIdx = buildColIndex(hRow);

            int nameCol = colIdx.getOrDefault("单位名称", -1);
            int creditCol = colIdx.getOrDefault("统一社会信用代码", -1);
            int titleCol = colIdx.getOrDefault("职务", -1);
            int startCol = colIdx.getOrDefault("任职受雇日期", -1);
            int endCol = colIdx.getOrDefault("离职日期", -1);

            // 按单位名称去重，收集任职期间
            Map<String, RelationshipInfo> empMap = new LinkedHashMap<>();
            Map<String, StringBuilder> periodMap = new LinkedHashMap<>();

            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String empName = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                // 遇到空行或下一个section标记时停止
                if (empName.isEmpty() || empName.equals("家庭成员") || empName.equals("银行卡")) break;
                if (empName.contains("家庭成员") || empName.contains("银行卡")) break;

                RelationshipInfo rel = empMap.get(empName);
                if (rel == null) {
                    rel = new RelationshipInfo(targetName, empName, "任职受雇");
                    rel.addDataSource("国税");
                    empMap.put(empName, rel);
                    periodMap.put(empName, new StringBuilder());
                    // 职务
                    if (titleCol >= 0) {
                        String title = getCellStr(row.getCell(titleCol));
                        if (!title.isEmpty()) rel.putDetail("职务", title);
                    }
                    // 信用代码
                    if (creditCol >= 0) {
                        String credit = getCellStr(row.getCell(creditCol));
                        if (!credit.isEmpty()) rel.putDetail("统一社会信用代码", credit);
                    }
                }

                // 拼接任职期间
                String start = startCol >= 0 ? getCellStr(row.getCell(startCol)) : "";
                String end = endCol >= 0 ? getCellStr(row.getCell(endCol)) : "";
                if (!start.isEmpty()) {
                    StringBuilder sb = periodMap.get(empName);
                    if (sb.length() > 0) sb.append("; ");
                    String s = start.length() > 10 ? start.substring(0, 10) : start;
                    if (!end.isEmpty()) {
                        String e = end.length() > 10 ? end.substring(0, 10) : end;
                        sb.append(s).append("~").append(e);
                    } else {
                        sb.append(s).append("~至今");
                    }
                }
            }

            // 写入期间并统计证据（从Sheet2计算该单位的纳税月数）
            Map<String, Integer> employerMonths = countEmployerMonths(wb);
            for (Map.Entry<String, RelationshipInfo> e : empMap.entrySet()) {
                RelationshipInfo rel = e.getValue();
                StringBuilder sb = periodMap.get(e.getKey());
                if (sb != null && sb.length() > 0) {
                    rel.putDetail("任职期间", sb.toString());
                }
                // 证据数 = 该单位的纳税月数
                int months = employerMonths.getOrDefault(e.getKey(), 1);
                rel.setEvidenceCount(months);
                rels.add(rel);
            }
        return rels;
    }

    /**
     * 从Sheet2统计每月的扣缴义务人，用于计算任职关系的evidenceCount
     */
    private Map<String, Integer> countEmployerMonths(Workbook wb) throws Exception {
        Map<String, Integer> countMap = new LinkedHashMap<>();

            Sheet sheet = wb.getSheet("个人所得税-收入纳税明细");
            if (sheet == null) {
                for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                    if (wb.getSheetName(i).contains("收入纳税明细")) {
                        sheet = wb.getSheetAt(i);
                        break;
                    }
                }
            }
            if (sheet == null) return countMap;

            // 第3行为列头（前两行是标题），找"扣缴义务人名称"列
            Row headerRow = sheet.getRow(2);
            if (headerRow == null) return countMap;

            Map<String, Integer> colIdx = buildColIndex(headerRow);
            int employerCol = colIdx.getOrDefault("扣缴义务人名称", -1);
            if (employerCol < 0) return countMap;

            for (int r = 3; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String employer = getCellStr(row.getCell(employerCol));
                if (employer.isEmpty()) continue;
                countMap.merge(employer, 1, Integer::sum);
            }
        return countMap;
    }

    // ==================== 工具方法 ====================

    /**
     * 在Sheet中查找section起始行（包含keyword的行）
     */
    private int findSectionStart(Sheet sheet, String keyword) {
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 100); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String val = getCellStr(row.getCell(c));
                if (val.contains(keyword)) return r;
            }
        }
        return -1;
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
