package com.bankflow.io.multisource;

import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.TrafficViolationRecord;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.CellValueExtractor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公安部机动车违章信息（定向查询）解析器。
 * <p>目录名特征：含「违章」且含「公安部」或「机动车」，并排除「同车违章」目录。
 * <p>文件名格式：姓名_身份证号_案件号_公安部机动车违章信息_序号.xlsx
 * <p>Sheet：机动车违章信息；表头：当事人/驾驶证号/号牌种类/号牌号码/违法时间/违法地址/处理时间/处理机关/违法行为/照片。
 * 违法行为保留原始代码，不做中文映射。
 */
public class TrafficViolationParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(TrafficViolationParser.class);

    /** 文件名：姓名_身份证号_案件号_表名_序号.xlsx */
    private static final Pattern FILE_NAME_PATTERN =
            Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    /** 单文件解析缓存：同一批文件只物理读一次 */
    private static final Map<String, CachedFile> CACHE = new HashMap<>();

    @Override
    public String getDataSourceName() {
        return "机动车违章信息";
    }

    /**
     * 目录识别：含「违章」或「违法」，且含「机动车」或「公安部」，但不是「同车违章」目录。
     * 实际目录名可能是「公安部交通违法（定向查询）」，而文件内表名是「公安部机动车违章信息」，
     * 因此「违法」「违章」两种写法都要认。
     * 不能只判断「公安部机动车」，否则会与车辆登记目录/车辆解析器混淆。
     */
    static boolean matchesDirectory(String dirName) {
        if (dirName == null) return false;
        if (!dirName.contains("违章") && !dirName.contains("违法")) return false;
        if (dirName.contains("同车")) return false;
        return dirName.contains("机动车") || dirName.contains("公安部");
    }

    @Override
    public boolean canParse(File directory) {
        return directory != null && directory.isDirectory() && matchesDirectory(directory.getName());
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        List<PersonInfo> persons = new ArrayList<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return persons;
        for (File file : files) {
            String[] subject = parseSubjectFromFileName(file.getName());
            if (!subject[0].isEmpty()) {
                PersonInfo person = new PersonInfo(subject[0], subject[1]);
                person.addDataSource(getDataSourceName());
                persons.add(person);
            }
        }
        return persons;
    }

    @Override
    public List<RelationshipInfo> parseRelationships(File directory) {
        return Collections.emptyList();
    }

    @Override
    public DataSourceParser.ParseResult parseAll(File directory) {
        return new DataSourceParser.ParseResult(parse(directory), Collections.emptyList());
    }

    /** 从文件名提取 姓名、身份证号 */
    private static String[] parseSubjectFromFileName(String fileName) {
        String base = fileName.replaceAll("\\.(xlsx|xls)$", "");
        Matcher matcher = FILE_NAME_PATTERN.matcher(base);
        if (matcher.matches()) {
            return new String[]{matcher.group(1).trim(), matcher.group(2).trim()};
        }
        String[] parts = base.split("_", 3);
        String name = parts.length > 0 ? parts[0].trim() : "";
        String idCard = parts.length > 1 ? parts[1].trim() : "";
        return new String[]{name, idCard};
    }

    /** 解析线索根目录下所有违章目录的违法记录（供车牌碰撞使用） */
    public static List<TrafficViolationRecord> parseViolations(File caseRoot) {
        List<TrafficViolationRecord> records = new ArrayList<>();
        if (caseRoot == null || !caseRoot.isDirectory()) return records;
        File[] subDirs = caseRoot.listFiles(File::isDirectory);
        if (subDirs == null) return records;
        for (File subDir : subDirs) {
            if (!matchesDirectory(subDir.getName())) continue;
            records.addAll(parseViolationsInDirectory(subDir));
        }
        return records;
    }

    /** 解析单个违章目录 */
    public static List<TrafficViolationRecord> parseViolationsInDirectory(File directory) {
        List<TrafficViolationRecord> records = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) return records;
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return records;
        for (File file : files) {
            try {
                records.addAll(readViolationFile(file));
            } catch (Exception e) {
                log.warning("[机动车违章信息] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }
        return records;
    }

    /** 读取单个违章 Excel（带缓存，按路径+大小+修改时间校验） */
    private static synchronized List<TrafficViolationRecord> readViolationFile(File file) throws Exception {
        String key = file.getAbsolutePath();
        long stamp = file.lastModified() * 31 + file.length();
        CachedFile cached = CACHE.get(key);
        if (cached != null && cached.stamp == stamp) return cached.records;

        List<TrafficViolationRecord> records = parseViolationRows(file);
        CACHE.put(key, new CachedFile(stamp, records));
        return records;
    }

    private static List<TrafficViolationRecord> parseViolationRows(File file) throws Exception {
        List<TrafficViolationRecord> records = new ArrayList<>();
        CellValueExtractor extractor = new CellValueExtractor();
        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = WorkbookFactory.create(fis)) {

            Sheet sheet = pickSheet(workbook);
            if (sheet == null) return records;

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return records;
            Map<String, Integer> colIndex = buildColumnIndex(headerRow);

            int personIdx = firstExisting(colIndex, "当事人", "姓名", "当事人姓名");
            int licenseIdx = firstExisting(colIndex, "驾驶证号", "身份证号", "证件号码");
            int plateTypeIdx = firstExisting(colIndex, "号牌种类", "号牌类型");
            int plateIdx = firstExisting(colIndex, "号牌号码", "车号牌", "号牌");
            int timeIdx = firstExisting(colIndex, "违法时间", "违章时间");
            int addrIdx = firstExisting(colIndex, "违法地址", "违法地点", "违章地址", "违章地点");
            int processTimeIdx = firstExisting(colIndex, "处理时间");
            int processOrgIdx = firstExisting(colIndex, "处理机关", "处理单位");
            int codeIdx = firstExisting(colIndex, "违法行为", "违法行为代码");

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                TrafficViolationRecord record = new TrafficViolationRecord();
                record.setPersonName(getCellStr(extractor, row, personIdx));
                record.setLicenseNo(getCellStr(extractor, row, licenseIdx));
                record.setPlateType(getCellStr(extractor, row, plateTypeIdx));
                record.setPlateNumber(getCellStr(extractor, row, plateIdx));
                record.setViolationTime(getCellStr(extractor, row, timeIdx));
                record.setViolationAddress(getCellStr(extractor, row, addrIdx));
                record.setProcessTime(getCellStr(extractor, row, processTimeIdx));
                record.setProcessOrg(getCellStr(extractor, row, processOrgIdx));
                record.setViolationCode(getCellStr(extractor, row, codeIdx));
                record.setSourceFile(file.getName());

                if (record.getPersonName().isEmpty() && record.getPlateNumber().isEmpty()) continue;
                records.add(record);
            }
        }
        return records;
    }

    /** 优先取 Sheet 名含「违章」的表，否则取第一张 */
    private static Sheet pickSheet(Workbook workbook) {
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            if (workbook.getSheetName(i).contains("违章")) return workbook.getSheetAt(i);
        }
        return workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
    }

    private static Map<String, Integer> buildColumnIndex(Row headerRow) {
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int c = 0; c < headerRow.getLastCellNum(); c++) {
            Cell cell = headerRow.getCell(c);
            if (cell == null) continue;
            String header = new CellValueExtractor().getCleanValue(cell);
            if (!header.isEmpty()) index.putIfAbsent(header, c);
        }
        return index;
    }

    private static int firstExisting(Map<String, Integer> colIndex, String... names) {
        for (String name : names) {
            Integer idx = colIndex.get(name);
            if (idx != null) return idx;
        }
        return -1;
    }

    private static String getCellStr(CellValueExtractor extractor, Row row, int idx) {
        if (idx < 0) return "";
        return extractor.getCleanValue(row.getCell(idx));
    }

    private static final class CachedFile {
        final long stamp;
        final List<TrafficViolationRecord> records;

        CachedFile(long stamp, List<TrafficViolationRecord> records) {
            this.stamp = stamp;
            this.records = records;
        }
    }
}
