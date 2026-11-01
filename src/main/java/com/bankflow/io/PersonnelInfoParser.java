package com.bankflow.io;

import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.Education;
import com.bankflow.model.PersonnelRecord.FamilyMember;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;

import java.io.File;
import java.io.FileInputStream;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 人事档案表解析器（"人员基本信息_Xxx.xls"这类干部人事档案表）。
 * <p>
 * 表为网格 label:value 布局，位置不固定，故按"标签文本"扫描定位，不用固定列号。
 * 简历为大块自由文本，用日期区间正则全局切分为履历条目，拆不动的整段兜底。
 * 仅兼容当前这一版人事表格式（决策①）。
 */
public final class PersonnelInfoParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(PersonnelInfoParser.class);

    /**
     * 简历中"起止年月"区间：
     * 2009.09-2013.07 / 2025.07-今 / 2025.07至今 / 2013年7月1日—2015年8月31日
     * 允许的分隔符：- — ~ ～ － 至；结束可省略月份后的日。
     */
    private static final Pattern PERIOD_PATTERN = Pattern.compile(
            "(\\d{4})\\s*[.\\-/年]\\s*(\\d{1,2})(?:\\s*[.\\-/月]\\s*\\d{1,2}\\s*日?)?"
                    + "\\s*[-—~～－至]+\\s*"
                    + "(?:(\\d{4})\\s*[.\\-/年]\\s*(\\d{1,2})(?:\\s*[.\\-/月]\\s*\\d{1,2}\\s*日?)?|(至今|今))");

    private PersonnelInfoParser() {}

    /** 解析出的起止年月（供缓存重建、手工编辑校验复用） */
    public static class Period {
        public YearMonth start;
        public YearMonth end;
        public boolean ongoing;
        public String periodText = "";
    }

    /**
     * 解析"起止年月"文本，如 2009.09-2013.07 / 2025.07-今 / 2013年7月1日—2015年8月31日。
     *
     * @return 无法识别时返回 null
     */
    public static Period parsePeriod(String periodText) {
        if (periodText == null || periodText.trim().isEmpty()) return null;
        Matcher m = PERIOD_PATTERN.matcher(periodText.replaceAll("\\s+", ""));
        if (!m.find()) return null;
        Period p = new Period();
        p.start = toYearMonth(m.group(1), m.group(2));
        if (m.group(5) != null && !m.group(5).isEmpty()) {
            p.ongoing = true;
        } else {
            p.end = toYearMonth(m.group(3), m.group(4));
        }
        p.periodText = m.group().replaceAll("\\s+", "");
        return p;
    }

    /** 解析进度回调（各阶段完成时触发，回调运行在调用 parse 的线程上） */
    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(int percent, String message);
    }

    /**
     * 解析人事档案表。任何异常都兜底为已解析部分，不抛断。
     */
    public static PersonnelRecord parse(File file) {
        return parse(file, null);
    }

    /**
     * 带进度的解析入口。
     *
     * @param listener 进度回调，可为 null
     */
    public static PersonnelRecord parse(File file, ProgressListener listener) {
        PersonnelRecord record = new PersonnelRecord();
        if (file == null || !file.exists()) return record;

        report(listener, 5, "正在打开文件…");
        try (FileInputStream fis = new FileInputStream(file);
             Workbook wb = WorkbookFactory.create(fis)) {

            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null) return record;

            report(listener, 20, "正在读取工作表内容…");
            String[][] grid = buildGrid(sheet);

            report(listener, 45, "正在解析基本信息…");
            parseBasicInfo(grid, record);

            report(listener, 60, "正在解析教育经历…");
            parseEducations(grid, record);

            report(listener, 70, "正在解析履历…");
            parseResume(grid, record);

            report(listener, 90, "正在解析家庭成员…");
            parseFamilyMembers(grid, record);

        } catch (Exception e) {
            log.warning("[人事档案] 解析失败: " + file.getName() + " - " + e.getMessage());
        }
        report(listener, 100, "解析完成");
        return record;
    }

    private static void report(ProgressListener listener, int percent, String message) {
        if (listener != null) listener.onProgress(percent, message);
    }

    // ==================== 网格构建 ====================

    private static String[][] buildGrid(Sheet sheet) {
        int rows = sheet.getLastRowNum() + 1;
        int cols = 0;
        for (int r = 0; r < rows; r++) {
            Row row = sheet.getRow(r);
            if (row != null) cols = Math.max(cols, row.getLastCellNum());
        }
        if (cols < 0) cols = 0;
        String[][] grid = new String[rows][cols];
        for (int r = 0; r < rows; r++) {
            Row row = sheet.getRow(r);
            for (int c = 0; c < cols; c++) {
                grid[r][c] = row == null ? "" : getCellString(row.getCell(c));
            }
        }
        return grid;
    }

    private static String getCellString(Cell cell) {
        if (cell == null) return "";
        try {
            switch (cell.getCellType()) {
                case STRING:
                    return cell.getStringCellValue().trim();
                case NUMERIC:
                    if (DateUtil.isCellDateFormatted(cell)) {
                        return new java.text.SimpleDateFormat("yyyy-MM-dd").format(cell.getDateCellValue());
                    }
                    double d = cell.getNumericCellValue();
                    return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
                case BOOLEAN:
                    return String.valueOf(cell.getBooleanCellValue());
                case FORMULA:
                    try {
                        return cell.getStringCellValue().trim();
                    } catch (Exception e) {
                        return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                    }
                default:
                    return "";
            }
        } catch (Exception e) {
            return "";
        }
    }

    // ==================== 基本信息 ====================

    private static void parseBasicInfo(String[][] grid, PersonnelRecord rec) {
        rec.setEmployeeNo(valueForLabel(grid, "员工编号"));
        rec.setReportDate(valueForLabel(grid, "制表日期"));
        rec.setName(valueForLabel(grid, "姓名"));
        rec.setGender(valueForLabel(grid, "性别"));
        rec.setBirthDate(valueForLabel(grid, "出生日期"));
        rec.setEthnicity(valueForLabel(grid, "民族"));
        rec.setNativePlace(valueForLabel(grid, "籍贯"));
        rec.setBirthPlace(valueForLabel(grid, "出生地"));
        rec.setPoliticalStatus(valueForLabel(grid, "政治面貌"));
        rec.setWorkStartDate(valueForLabel(grid, "参加工作"));
        rec.setJoinBankDate(valueForLabel(grid, "来建行"));
        rec.setCurrentUnit(valueForLabel(grid, "工作单位"));
        rec.setCurrentPosition(valueForLabel(grid, "现任职务"));
        rec.setPositionLevel(valueForLabel(grid, "职务等级"));
        rec.setProfessionalTitle(valueForLabel(grid, "专业技术"));
        rec.setIdCard(valueForLabel(grid, "身份证号"));
        rec.setHomeAddress(valueForLabel(grid, "家庭住址"));
    }

    // ==================== 教育经历 ====================

    private static void parseEducations(String[][] grid, PersonnelRecord rec) {
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < grid[r].length; c++) {
                String nc = norm(grid[r][c]);
                if (nc.isEmpty()) continue;
                boolean full = nc.contains("全日制");
                boolean part = nc.contains("在职") && nc.contains("教育");
                if (!full && !part) continue;

                Education edu = new Education();
                edu.level = full ? "全日制教育" : "在职教育";
                // 学历学位：右侧第一个非空、且不是"毕业院校"标签的单元格
                for (int cc = c + 1; cc < grid[r].length; cc++) {
                    String v = grid[r][cc];
                    if (v == null || v.trim().isEmpty()) continue;
                    String nv = norm(v);
                    if (nv.startsWith("毕业院校") || nv.contains("教育")) continue;
                    edu.degree = v.trim();
                    break;
                }
                edu.school = valueForLabelInRow(grid, r, "毕业院校");
                if (!edu.degree.isEmpty() || !edu.school.isEmpty()) {
                    rec.getEducations().add(edu);
                }
            }
        }
    }

    // ==================== 简历履历 ====================

    private static void parseResume(String[][] grid, PersonnelRecord rec) {
        String resumeText = valueForLabel(grid, "简历");
        if (resumeText == null || resumeText.trim().isEmpty()) return;

        Matcher m = PERIOD_PATTERN.matcher(resumeText);
        List<int[]> ranges = new ArrayList<>();   // 每个区间 [start, end] 在原文中的位置
        List<String> periodTexts = new ArrayList<>();
        List<String[]> ymList = new ArrayList<>(); // [startY,startM,endY,endM,ongoing]
        while (m.find()) {
            ranges.add(new int[]{m.start(), m.end()});
            periodTexts.add(m.group().replaceAll("\\s+", ""));
            ymList.add(new String[]{m.group(1), m.group(2), m.group(3), m.group(4), m.group(5)});
        }

        // 没有任何日期区间：整段作为一个兜底节点
        if (ranges.isEmpty()) {
            String cleaned = cleanText(resumeText);
            if (!cleaned.isEmpty()) {
                ResumeEntry e = new ResumeEntry();
                e.rawText = cleaned;
                e.periodText = "";
                splitUnitPosition(cleaned, e);
                rec.getResumeEntries().add(e);
            }
            return;
        }

        for (int i = 0; i < ranges.size(); i++) {
            int contentStart = ranges.get(i)[1];
            int contentEnd = (i + 1 < ranges.size()) ? ranges.get(i + 1)[0] : resumeText.length();
            String content = cleanText(resumeText.substring(contentStart, contentEnd));

            ResumeEntry e = new ResumeEntry();
            e.periodText = periodTexts.get(i);
            String[] ym = ymList.get(i);
            e.start = toYearMonth(ym[0], ym[1]);
            if (ym[4] != null && !ym[4].isEmpty()) {
                e.ongoing = true;
                e.end = null;
            } else {
                e.end = toYearMonth(ym[2], ym[3]);
            }
            e.rawText = (e.periodText + " " + content).trim();
            splitUnitPosition(content, e);
            rec.getResumeEntries().add(e);
        }
    }

    /** 把"单位 职务"按最后一个空格拆分；拆不出职务时全归单位 */
    private static void splitUnitPosition(String content, ResumeEntry e) {
        if (content == null || content.isEmpty()) return;
        String[] tokens = content.split("\\s+");
        if (tokens.length >= 2) {
            e.position = tokens[tokens.length - 1];
            StringBuilder unit = new StringBuilder();
            for (int i = 0; i < tokens.length - 1; i++) {
                if (unit.length() > 0) unit.append(" ");
                unit.append(tokens[i]);
            }
            e.unit = unit.toString();
        } else {
            e.unit = content;
            e.position = "";
        }
    }

    // ==================== 家庭成员 ====================

    private static void parseFamilyMembers(String[][] grid, PersonnelRecord rec) {
        int headerRow = -1;
        Map<String, Integer> colMap = new HashMap<>();
        for (int r = 0; r < grid.length; r++) {
            boolean hasRelation = false, hasName = false;
            for (int c = 0; c < grid[r].length; c++) {
                String nc = norm(grid[r][c]);
                if (nc.equals("称谓")) hasRelation = true;
                if (nc.equals("姓名")) hasName = true;
            }
            if (hasRelation && hasName) {
                headerRow = r;
                for (int c = 0; c < grid[r].length; c++) {
                    String nc = norm(grid[r][c]);
                    if (!nc.isEmpty()) colMap.put(nc, c);
                }
                break;
            }
        }
        if (headerRow < 0) return;

        int cRel = colMap.getOrDefault("称谓", -1);
        int cName = colMap.getOrDefault("姓名", -1);
        int cGender = colMap.getOrDefault("性别", -1);
        int cBirth = colMap.getOrDefault("出生年月", -1);
        int cPol = colMap.getOrDefault("政治面貌", -1);
        int cUnit = colMap.getOrDefault("工作单位及职务", -1);

        for (int r = headerRow + 1; r < grid.length; r++) {
            String c0 = norm(cell(grid, r, 0));
            if (c0.contains("其他")) break; // 到达"其他"段（身份证号/家庭住址），家庭成员结束
            String name = cell(grid, r, cName);
            if (name.isEmpty()) break;

            FamilyMember fm = new FamilyMember();
            fm.relation = cell(grid, r, cRel);
            fm.name = name;
            fm.gender = cell(grid, r, cGender);
            fm.birth = cell(grid, r, cBirth);
            fm.politicalStatus = cell(grid, r, cPol);
            fm.unitAndPosition = cell(grid, r, cUnit);
            rec.getFamilyMembers().add(fm);
        }
    }

    // ==================== 工具方法 ====================

    /** 归一化：去除所有空白与全角空格，用于标签匹配 */
    private static String norm(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u3000]+", "");
    }

    /** 清洗文本：删除换行及其前后空白（词条内换行均为 Excel 折行，直接拼接），剩余空格折叠，trim */
    private static String cleanText(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\s\\u3000]*[\\r\\n]+[\\s\\u3000]*", "")
                .replaceAll("[ \\t\\u3000]+", " ").trim();
    }

    private static String cell(String[][] grid, int r, int c) {
        if (r < 0 || c < 0 || r >= grid.length) return "";
        if (c >= grid[r].length) return "";
        String v = grid[r][c];
        return v == null ? "" : v.trim();
    }

    private static YearMonth toYearMonth(String y, String mo) {
        if (y == null || y.isEmpty() || mo == null || mo.isEmpty()) return null;
        try {
            int year = Integer.parseInt(y);
            int month = Integer.parseInt(mo);
            if (month < 1 || month > 12) return null;
            return YearMonth.of(year, month);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 全表扫描：找到 norm 以 labelKey 开头的第一个单元格，返回其值。
     * 值来源优先级：同单元格冒号后内容 > 同行右侧第一个非空单元格。
     */
    private static String valueForLabel(String[][] grid, String labelKey) {
        String nk = norm(labelKey);
        if (nk.isEmpty()) return "";
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < grid[r].length; c++) {
                String cv = grid[r][c];
                if (cv == null || cv.trim().isEmpty()) continue;
                if (!norm(cv).startsWith(nk)) continue;
                String fromColon = afterColon(cv);
                if (fromColon != null) return fromColon;
                String right = firstNonEmptyRight(grid, r, c);
                if (!right.isEmpty()) return right;
            }
        }
        return "";
    }

    /** 行内版：在指定行找标签并取右侧值 */
    private static String valueForLabelInRow(String[][] grid, int r, String labelKey) {
        String nk = norm(labelKey);
        if (r < 0 || r >= grid.length) return "";
        for (int c = 0; c < grid[r].length; c++) {
            String cv = grid[r][c];
            if (cv == null || cv.trim().isEmpty()) continue;
            if (!norm(cv).startsWith(nk)) continue;
            String fromColon = afterColon(cv);
            if (fromColon != null) return fromColon;
            return firstNonEmptyRight(grid, r, c);
        }
        return "";
    }

    /** 若单元格内含冒号（半角/全角），返回冒号后非空内容；否则 null */
    private static String afterColon(String cv) {
        int idx = -1;
        for (int i = 0; i < cv.length(); i++) {
            char ch = cv.charAt(i);
            if (ch == ':' || ch == '：') { idx = i; break; }
        }
        if (idx < 0) return null;
        String after = cv.substring(idx + 1).trim();
        return after.isEmpty() ? null : after;
    }

    private static String firstNonEmptyRight(String[][] grid, int r, int c) {
        for (int cc = c + 1; cc < grid[r].length; cc++) {
            String v = grid[r][cc];
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }
}
