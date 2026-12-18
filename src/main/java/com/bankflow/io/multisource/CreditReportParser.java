package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 征信（定向查询）解析器
 * 目录名关键字：征信
 * 文件名格式：姓名_身份证号_案件号_征信中心征信.xlsx
 * 
 * 提取内容：
 * - 身份信息：姓名、身份证、出生日期、手机、邮箱、地址 → PersonInfo属性
 * - 婚姻信息：配偶姓名、身份证、电话 → RelationshipInfo（配偶关系）+ 家庭成员补全
 * - 职业信息：工作单位、职务、入职年份 → PersonInfo属性 + RelationshipInfo（任职关系）
 */
public class CreditReportParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(CreditReportParser.class);

    static {
        // 征信报告xlsx的styles.xml压缩比极高，会触发POI的zip bomb检测
        // 设为0表示不限制压缩比
        ZipSecureFile.setMinInflateRatio(0);
    }

    private static final String DIR_KEYWORD = "征信";
    private static final Pattern FILE_NAME_PATTERN =
            Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");
    // 预编译正则（循环内频繁调用，避免每次重新编译）
    private static final Pattern FILE_EXT_PATTERN = Pattern.compile("\\.(xlsx|xls)$");
    private static final Pattern COMMA_WS_PATTERN = Pattern.compile("[,\\s]");

    @Override
    public DataSourceKey getKey() {
        return DataSourceKey.CREDIT;
    }

    @Override
    public String getDataSourceName() {
        return "征信";
    }

    @Override
    public boolean canParse(File directory) {
        return directory.isDirectory() && directory.getName().contains(DIR_KEYWORD);
    }

    @Override
    public List<PersonInfo> parse(File directory) {
        return new ArrayList<>(parseAll(directory).getPersons());
    }

    /**
     * 提取关系：配偶关系 + 任职关系
     */
    public List<RelationshipInfo> parseAllRelationships(File directory) {
        return new ArrayList<>(parseAll(directory).getRelationships());
    }

    @Override
    public List<RelationshipInfo> parseRelationships(File directory) {
        return parseAllRelationships(directory);
    }

    @Override
    public DataSourceParser.ParseResult parseAll(File directory) {
        List<PersonInfo> persons = new ArrayList<>();
        List<RelationshipInfo> relationships = new ArrayList<>();
        File[] files = directory.listFiles((d, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return new DataSourceParser.ParseResult(persons, relationships);

        for (File file : files) {
            try {
                String fileName = FILE_EXT_PATTERN.matcher(file.getName()).replaceAll("");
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

                // 每个文件只打开一次：人物属性与关系一起产出
                try (FileInputStream fis = new FileInputStream(file);
                     Workbook wb = WorkbookFactory.create(fis)) {
                    if (!subjectName.isEmpty()) {
                        try {
                            PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                            subject.addDataSource(getDataSourceName());
                            // 解析征信Excel，补充身份、配偶、职业信息
                            parseCreditReport(wb, subject, subjectName);
                            persons.add(subject);
                        } catch (Exception e) {
                            log.warning("[征信] 解析文件失败: " + file.getName() + " - " + e.getMessage());
                        }

                        try {
                            List<RelationshipInfo> rels = parseRelationshipsFromReport(wb, subjectName);
                            relationships.addAll(rels);
                            log.info("[征信] " + subjectName + " → 提取 " + rels.size()
                                    + " 条关系 (来自: " + file.getName() + ")");
                        } catch (Exception e) {
                            log.warning("[征信] 关系提取失败: " + file.getName() + " - " + e.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warning("[征信] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return new DataSourceParser.ParseResult(persons, relationships);
    }

    // ==================== 征信报告解析 ====================

    /**
     * 解析报告头Sheet
     * 提取：被查询者姓名、被查询者证件号码
     */
    private void parseReportHeader(Workbook wb, PersonInfo person) {
        Sheet sheet = findSheet(wb, "报告头");
        if (sheet == null) return;

        // 查找"被查询者姓名"和"被查询者证件号码"字段
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 20); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String key = getCellStr(row.getCell(c));
                // 取下一列的值
                String val = (c + 1 < row.getLastCellNum()) ? getCellStr(row.getCell(c + 1)) : "";
                switch (key) {
                    case "被查询者姓名":
                        // 姓名已在文件名中提取，这里作为校验
                        break;
                    case "被查询者证件号码":
                        if (!val.isEmpty() && (person.getIdCard() == null || person.getIdCard().isEmpty())) {
                            person.setIdCard(val);
                        }
                        break;
                }
            }
        }
    }

    /**
     * 解析征信报告，补充PersonInfo的身份/配偶/职业属性
     */
    private void parseCreditReport(Workbook wb, PersonInfo subject, String subjectName) throws Exception {
            // 0. 报告头（提取姓名、身份证号作为兜底）
            parseReportHeader(wb, subject);

            // 1. 身份信息（两种格式：多列横向 + 两列纵向）
            parseIdentitySheet(wb, subject);

            // 2. 婚姻信息 → 配偶作为PersonInfo属性存储（配偶关系通过parseAllRelationships提取）
            parseMarriageSheet(wb, subject, subjectName);

            // 3. 职业信息
            parseOccupationSheet(wb, subject);

            // 4. 信贷概要（贷款/信用卡/担保/逾期/大额贷款）
            parseCreditSummary(wb, subject);
    }

    /**
     * 解析身份信息Sheet
     * 两种格式：
     * 1. 多列横向（基本概况信息段）：第一行列头，第二行数据
     * 2. 两列纵向（手机号码信息段等）：第一列字段名，第二列值
     */
    private void parseIdentitySheet(Workbook wb, PersonInfo person) {
        Sheet sheet = findSheet(wb, "身份信息");
        if (sheet == null) return;

        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String firstCell = getCellStr(row.getCell(0));

            // 检测"基本概况信息段"→ 下一行是列头，再下一行是数据
            if (firstCell.contains("基本概况信息段")) {
                Row headerRow = sheet.getRow(r + 1);
                Row dataRow = sheet.getRow(r + 2);
                if (headerRow != null && dataRow != null) {
                    Map<String, Integer> colIdx = new HashMap<>();
                    for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                        String h = getCellStr(headerRow.getCell(c));
                        if (!h.isEmpty()) colIdx.put(h, c);
                    }
                    applyIdentityColumn(person, colIdx, dataRow);
                }
                continue;
            }

            // 两列纵向格式：字段名 + 值
            String key = firstCell;
            String val = getCellStr(row.getCell(1));
            if (key.isEmpty()) continue;

            switch (key) {
                case "姓名":
                    break; // 姓名已在文件名中提取
                case "证件号码":
                    if (!val.isEmpty() && (person.getIdCard() == null || person.getIdCard().isEmpty())) {
                        person.setIdCard(val);
                    }
                    break;
                case "出生日期":
                    if (!val.isEmpty()) person.setAttribute("出生日期", val);
                    break;
                case "手机号码":
                    if (!val.isEmpty()) person.setPhone(val);
                    break;
                case "电子邮箱":
                    if (!val.isEmpty()) person.setAttribute("电子邮箱", val);
                    break;
                case "通讯地址":
                    if (!val.isEmpty()) person.setAttribute("通讯地址", val);
                    break;
                case "户籍地址":
                    if (!val.isEmpty()) person.setAttribute("户籍地址", val);
                    break;
                case "性别":
                    if (!val.isEmpty()) {
                        String gender = "1".equals(val) ? "男" : "2".equals(val) ? "女" : val;
                        person.setAttribute("性别", gender);
                    }
                    break;
            }
        }
    }

    /**
     * 从多列横向格式中提取身份信息
     */
    private void applyIdentityColumn(PersonInfo person, Map<String, Integer> colIdx, Row dataRow) {
        // 性别
        Integer genderCol = colIdx.get("性别");
        if (genderCol != null) {
            String v = getCellStr(dataRow.getCell(genderCol));
            if (!v.isEmpty()) {
                String gender = "1".equals(v) ? "男" : "2".equals(v) ? "女" : v;
                person.setAttribute("性别", gender);
            }
        }
        // 出生日期
        Integer birthCol = colIdx.get("出生日期");
        if (birthCol != null) {
            String v = getCellStr(dataRow.getCell(birthCol));
            if (!v.isEmpty()) person.setAttribute("出生日期", v);
        }
        // 电子邮箱
        Integer emailCol = colIdx.get("电子邮箱");
        if (emailCol != null) {
            String v = getCellStr(dataRow.getCell(emailCol));
            if (!v.isEmpty()) person.setAttribute("电子邮箱", v);
        }
        // 通讯地址
        Integer addrCol = colIdx.get("通讯地址");
        if (addrCol != null) {
            String v = getCellStr(dataRow.getCell(addrCol));
            if (!v.isEmpty()) person.setAttribute("通讯地址", v);
        }
        // 户籍地址
        Integer regAddrCol = colIdx.get("户籍地址");
        if (regAddrCol != null) {
            String v = getCellStr(dataRow.getCell(regAddrCol));
            if (!v.isEmpty()) person.setAttribute("户籍地址", v);
        }
    }

    /**
     * 解析婚姻信息Sheet
     * 格式：表头行（婚姻状况、配偶姓名、配偶证件类型、配偶证件号码、配偶工作单位、配偶联系电话）
     *       数据行
     * 配偶信息存储到PersonInfo属性，同时配偶关系通过parseAllRelationships提取
     */
    private void parseMarriageSheet(Workbook wb, PersonInfo person, String subjectName) {
        Sheet sheet = findSheet(wb, "婚姻信息");
        if (sheet == null) return;

        // 查找表头行
        int headerRow = -1;
        Map<String, Integer> colIdx = new HashMap<>();
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            // 检查是否包含"配偶姓名"列
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("配偶姓名".equals(h)) {
                    headerRow = r;
                    // 构建列索引
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) colIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (headerRow >= 0) break;
        }

        if (headerRow < 0) return;

        // 读取数据行
        Row dataRow = sheet.getRow(headerRow + 1);
        if (dataRow == null) return;

        int spouseNameCol = colIdx.getOrDefault("配偶姓名", -1);
        int spouseIdCol = colIdx.getOrDefault("配偶证件号码", -1);
        int spousePhoneCol = colIdx.getOrDefault("配偶联系电话", -1);
        int marriageStatusCol = colIdx.getOrDefault("婚姻状况", -1);

        String spouseName = spouseNameCol >= 0 ? getCellStr(dataRow.getCell(spouseNameCol)) : "";
        String spouseId = spouseIdCol >= 0 ? getCellStr(dataRow.getCell(spouseIdCol)) : "";
        String spousePhone = spousePhoneCol >= 0 ? getCellStr(dataRow.getCell(spousePhoneCol)) : "";
        String marriageStatus = marriageStatusCol >= 0 ? getCellStr(dataRow.getCell(marriageStatusCol)) : "";

        if (!spouseName.isEmpty()) {
            person.setAttribute("配偶姓名", spouseName);
            if (!spouseId.isEmpty()) person.setAttribute("配偶证件号码", spouseId);
            if (!spousePhone.isEmpty()) person.setAttribute("配偶电话", spousePhone);
            // 婚姻状况代码：10=未婚, 20=已婚, 30=丧偶, 40=离婚, 90=其他
            if (!marriageStatus.isEmpty()) {
                String statusText = decodeMarriageStatus(marriageStatus);
                person.setAttribute("婚姻状况", statusText);
            }
            log.info("[征信] " + subjectName + " 配偶: " + spouseName + (spouseId.isEmpty() ? "" : " (" + spouseId + ")"));
        }
    }

    /**
     * 解析职业信息Sheet
     * 格式：表头行（就业状况、工作单位、单位性质、行业、单位地址、单位电话、职业、职务、职称、进入本单位年份、信息更新日期）
     *       多条数据行（不同时期的任职记录）
     */
    private void parseOccupationSheet(Workbook wb, PersonInfo person) {
        Sheet sheet = findSheet(wb, "职业信息");
        if (sheet == null) return;

        // 查找表头行
        int headerRow = -1;
        Map<String, Integer> colIdx = new HashMap<>();
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("工作单位".equals(h)) {
                    headerRow = r;
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) colIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (headerRow >= 0) break;
        }

        if (headerRow < 0) return;

        int employerCol = colIdx.getOrDefault("工作单位", -1);
        int titleCol = colIdx.getOrDefault("职务", -1);
        int startYearCol = colIdx.getOrDefault("进入本单位年份", -1);
        int industryCol = colIdx.getOrDefault("行业", -1);
        int updateCol = colIdx.getOrDefault("信息更新日期", -1);

        // 读取所有任职记录，取最新一条（按信息更新日期）
        String latestEmployer = "";
        String latestTitle = "";
        String latestStartYear = "";
        String latestUpdate = "";
        List<String> allEmployers = new ArrayList<>();

        for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String employer = employerCol >= 0 ? getCellStr(row.getCell(employerCol)) : "";
            if (employer.isEmpty()) continue;

            allEmployers.add(employer);
            String update = updateCol >= 0 ? getCellStr(row.getCell(updateCol)) : "";

            // 取最新记录
            if (update.isEmpty() || latestUpdate.isEmpty() || update.compareTo(latestUpdate) > 0) {
                latestEmployer = employer;
                latestTitle = titleCol >= 0 ? getCellStr(row.getCell(titleCol)) : "";
                latestStartYear = startYearCol >= 0 ? getCellStr(row.getCell(startYearCol)) : "";
                latestUpdate = update;
            }
        }

        if (!latestEmployer.isEmpty()) {
            person.setAttribute("工作单位", latestEmployer);
            if (!latestTitle.isEmpty()) person.setAttribute("职务", decodeJobTitle(latestTitle));
            if (!latestStartYear.isEmpty()) person.setAttribute("入职年份", latestStartYear);
            if (allEmployers.size() > 1) {
                person.setAttribute("曾任职单位", String.join("、", allEmployers));
            }
            log.info("[征信] 职业信息: " + latestEmployer + (latestTitle.isEmpty() ? "" : " / " + latestTitle));
        }
    }

    /**
     * 解析信贷概要：贷款笔数/总额、信用卡张数/额度、担保情况、逾期、大额贷款
     */
    private void parseCreditSummary(Workbook wb, PersonInfo person) {
        Sheet sheet = findSheet(wb, "信贷交易信息概要");
        if (sheet == null) return;

        // 1. 贷款账户数合计
        int totalAccounts = 0;
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 30); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String key = getCellStr(row.getCell(0));
            if ("账户数合计".equals(key)) {
                String val = getCellStr(row.getCell(1));
                if (!val.isEmpty()) {
                    try { totalAccounts = Integer.parseInt(val.trim()); } catch (NumberFormatException ignored) {}
                }
                break;
            }
        }

        // 2. 贷记卡信息
        int cardCount = 0;
        String totalCreditLimit = "";
        String usedAmount = "";
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String cell = getCellStr(row.getCell(c));
                if (cell.contains("贷记卡账户汇总信息段")) {
                    Row headerRow = sheet.getRow(r + 1);
                    Row dataRow = sheet.getRow(r + 2);
                    if (headerRow != null && dataRow != null) {
                        Map<String, Integer> colIdx = new HashMap<>();
                        for (int cc = 0; cc < headerRow.getLastCellNum(); cc++) {
                            String h = getCellStr(headerRow.getCell(cc));
                            if (!h.isEmpty()) colIdx.put(h, cc);
                        }
                        Integer cntCol = colIdx.get("账户数");
                        Integer limitCol = colIdx.get("授信总额");
                        Integer usedCol = colIdx.get("已用额度");
                        if (cntCol != null) {
                            String v = getCellStr(dataRow.getCell(cntCol));
                            if (!v.isEmpty()) { try { cardCount = Integer.parseInt(v.trim()); } catch (NumberFormatException ignored) {} }
                        }
                        if (limitCol != null) {
                            String v = getCellStr(dataRow.getCell(limitCol));
                            if (!v.isEmpty()) totalCreditLimit = formatAmount(v.trim());
                        }
                        if (usedCol != null) {
                            String v = getCellStr(dataRow.getCell(usedCol));
                            if (!v.isEmpty()) usedAmount = formatAmount(v.trim());
                        }
                    }
                    break;
                }
            }
        }

        // 3. 非循环贷汇总（余额+月供）—— 先存原始值
        String nonRevolvingBalRaw = "";
        String nonRevolvingPayRaw = "";
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String cell = getCellStr(row.getCell(c));
                if (cell.contains("非循环贷账户汇总信息段")) {
                    Row headerRow = sheet.getRow(r + 1);
                    Row dataRow = sheet.getRow(r + 2);
                    if (headerRow != null && dataRow != null) {
                        Map<String, Integer> colIdx = new HashMap<>();
                        for (int cc = 0; cc < headerRow.getLastCellNum(); cc++) {
                            String h = getCellStr(headerRow.getCell(cc));
                            if (!h.isEmpty()) colIdx.put(h, cc);
                        }
                        Integer balCol = colIdx.get("余额");
                        Integer payCol = colIdx.get("最近6个月平均应还款");
                        if (balCol != null) {
                            String v = getCellStr(dataRow.getCell(balCol));
                            if (!v.isEmpty() && !"/".equals(v.trim())) nonRevolvingBalRaw = v.trim();
                        }
                        if (payCol != null) {
                            String v = getCellStr(dataRow.getCell(payCol));
                            if (!v.isEmpty() && !"/".equals(v.trim())) nonRevolvingPayRaw = v.trim();
                        }
                    }
                    break;
                }
            }
        }

        // 4. 循环贷汇总（余额+月供）—— 先存原始值
        String revolvingBalRaw = "";
        String revolvingPayRaw = "";
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String cell = getCellStr(row.getCell(c));
                if (cell.contains("循环贷账户汇总信息段")) {
                    Row headerRow = sheet.getRow(r + 1);
                    Row dataRow = sheet.getRow(r + 2);
                    if (headerRow != null && dataRow != null) {
                        Map<String, Integer> colIdx = new HashMap<>();
                        for (int cc = 0; cc < headerRow.getLastCellNum(); cc++) {
                            String h = getCellStr(headerRow.getCell(cc));
                            if (!h.isEmpty()) colIdx.put(h, cc);
                        }
                        Integer balCol = colIdx.get("余额");
                        Integer payCol = colIdx.get("最近6个月平均应还款");
                        if (balCol != null) {
                            String v = getCellStr(dataRow.getCell(balCol));
                            if (!v.isEmpty() && !"/".equals(v.trim())) revolvingBalRaw = v.trim();
                        }
                        if (payCol != null) {
                            String v = getCellStr(dataRow.getCell(payCol));
                            if (!v.isEmpty() && !"/".equals(v.trim())) revolvingPayRaw = v.trim();
                        }
                    }
                    break;
                }
            }
        }

        // 合并非循环贷和循环贷原始值，再统一格式化
        String loanBalance = "";
        String monthlyPayment = "";
        try {
            long totalBal = 0;
            if (!nonRevolvingBalRaw.isEmpty()) totalBal += Long.parseLong(COMMA_WS_PATTERN.matcher(nonRevolvingBalRaw).replaceAll(""));
            if (!revolvingBalRaw.isEmpty()) totalBal += Long.parseLong(COMMA_WS_PATTERN.matcher(revolvingBalRaw).replaceAll(""));
            if (totalBal > 0) loanBalance = formatAmount(String.valueOf(totalBal));
        } catch (NumberFormatException e) {
            if (!nonRevolvingBalRaw.isEmpty()) loanBalance = formatAmount(nonRevolvingBalRaw);
        }
        try {
            long totalPay = 0;
            if (!nonRevolvingPayRaw.isEmpty()) totalPay += Long.parseLong(COMMA_WS_PATTERN.matcher(nonRevolvingPayRaw).replaceAll(""));
            if (!revolvingPayRaw.isEmpty()) totalPay += Long.parseLong(COMMA_WS_PATTERN.matcher(revolvingPayRaw).replaceAll(""));
            if (totalPay > 0) monthlyPayment = formatAmount(String.valueOf(totalPay));
        } catch (NumberFormatException e) {
            if (!nonRevolvingPayRaw.isEmpty()) monthlyPayment = formatAmount(nonRevolvingPayRaw);
        }

        // 5. 担保情况
        String guaranteeInfo = "";
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String cell = getCellStr(row.getCell(c));
                if (cell.contains("相关还款责任汇总信息段")) {
                    Row dataRow = sheet.getRow(r + 1);
                    if (dataRow != null) {
                        String firstVal = getCellStr(dataRow.getCell(0));
                        if (!firstVal.isEmpty() && !"/".equals(firstVal.trim())) {
                            Row headerRow = sheet.getRow(r + 1);
                            Row valRow = sheet.getRow(r + 2);
                            if (headerRow != null && valRow != null) {
                                Map<String, Integer> colIdx = new HashMap<>();
                                for (int cc = 0; cc < headerRow.getLastCellNum(); cc++) {
                                    String h = getCellStr(headerRow.getCell(cc));
                                    if (!h.isEmpty()) colIdx.put(h, cc);
                                }
                                Integer cntCol = colIdx.get("合同数");
                                if (cntCol == null) cntCol = colIdx.get("账户数");
                                Integer amtCol = colIdx.get("合同总额");
                                if (amtCol == null) amtCol = colIdx.get("余额");
                                if (cntCol != null) {
                                    String v = getCellStr(valRow.getCell(cntCol));
                                    if (!v.isEmpty() && !"/".equals(v.trim())) guaranteeInfo = v.trim() + "笔";
                                }
                                if (amtCol != null) {
                                    String v = getCellStr(valRow.getCell(amtCol));
                                    if (!v.isEmpty() && !"/".equals(v.trim())) guaranteeInfo += " / " + formatAmount(v.trim());
                                }
                            }
                        } else {
                            guaranteeInfo = "无";
                        }
                    } else {
                        guaranteeInfo = "无";
                    }
                    break;
                }
            }
        }

        // 6. 逾期情况
        String overdueInfo = "";
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 50); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String cell = getCellStr(row.getCell(c));
                if (cell.contains("逾期（透支）汇总信息段") || cell.contains("逾期汇总信息段")) {
                    Row dataRow = sheet.getRow(r + 1);
                    if (dataRow != null) {
                        String firstVal = getCellStr(dataRow.getCell(0));
                        if (firstVal.isEmpty() || "/".equals(firstVal.trim())) {
                            overdueInfo = "无";
                        } else {
                            Row headerRow = sheet.getRow(r + 1);
                            Row valRow = sheet.getRow(r + 2);
                            if (headerRow != null && valRow != null) {
                                Map<String, Integer> colIdx = new HashMap<>();
                                for (int cc = 0; cc < headerRow.getLastCellNum(); cc++) {
                                    String h = getCellStr(headerRow.getCell(cc));
                                    if (!h.isEmpty()) colIdx.put(h, cc);
                                }
                                Integer overdueCntCol = colIdx.get("逾期账户数");
                                if (overdueCntCol != null) {
                                    String v = getCellStr(valRow.getCell(overdueCntCol));
                                    if (!v.isEmpty() && !"/".equals(v.trim())) overdueInfo = "逾期" + v.trim() + "个账户";
                                } else {
                                    overdueInfo = "有逾期记录";
                                }
                            }
                        }
                    } else {
                        overdueInfo = "无";
                    }
                    break;
                }
            }
        }

        // 7. 大额贷款（从借贷账户信息Sheet提取）
        List<String> largeLoans = parseLargeLoans(wb);

        // 存储到PersonInfo属性
        if (totalAccounts > 0) person.setAttribute("征信_账户总数", totalAccounts);
        if (cardCount > 0) {
            StringBuilder sb = new StringBuilder();
            sb.append(cardCount).append("张");
            if (!totalCreditLimit.isEmpty()) sb.append(" / 授信").append(totalCreditLimit);
            if (!usedAmount.isEmpty() && !"0".equals(usedAmount)) sb.append(" / 已用").append(usedAmount);
            person.setAttribute("征信_贷记卡", sb.toString());
        }
        // 贷款概要：余额+月供
        int loanCount = totalAccounts - cardCount;
        if (!loanBalance.isEmpty() || !monthlyPayment.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            if (!loanBalance.isEmpty()) sb.append("余额").append(loanBalance);
            if (!monthlyPayment.isEmpty()) sb.append(" / 月供").append(monthlyPayment);
            person.setAttribute("征信_贷款", sb.toString());
        } else {
            if (loanCount > 0) person.setAttribute("征信_贷款", loanCount + "笔（均已结清）");
        }
        if (!guaranteeInfo.isEmpty()) person.setAttribute("征信_担保", guaranteeInfo);
        if (!overdueInfo.isEmpty()) person.setAttribute("征信_逾期", overdueInfo);
        if (!largeLoans.isEmpty()) person.setAttribute("征信_大额贷款", String.join("；", largeLoans));

        log.info("[征信] 信贷概要: 账户" + totalAccounts + "个, 贷款" + loanCount + "笔, 贷记卡" + cardCount + "张" +
                (guaranteeInfo.isEmpty() ? "" : ", 担保" + guaranteeInfo) +
                (overdueInfo.isEmpty() ? "" : ", " + overdueInfo));
    }

    /**
     * 解析借贷账户，提取大额贷款（借款金额>50万）
     * 同时从"借贷账户最近一次月度表现信息段"获取期数和月供
     */
    private List<String> parseLargeLoans(Workbook wb) {
        List<String> largeLoans = new ArrayList<>();
        Sheet sheet = findSheet(wb, "借贷账户信息");
        if (sheet == null) return largeLoans;
    
        // 1. 解析基本信息段：找到所有D1账户及其位置
        int basicHeaderRow = -1;
        Map<String, Integer> basicColIdx = new HashMap<>();
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 20); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("借款金额".equals(h)) {
                    basicHeaderRow = r;
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) basicColIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (basicHeaderRow >= 0) break;
        }
        if (basicHeaderRow < 0) return largeLoans;
    
        // 收集所有D1账户信息（按顺序）
        List<int[]> d1Positions = new ArrayList<>(); // [row, amount]
        List<String> d1AcctIds = new ArrayList<>();
        List<String> d1OpenDates = new ArrayList<>();
    
        int acctCol = basicColIdx.getOrDefault("账户编号", -1);
        int typeCol = basicColIdx.getOrDefault("账户类型", -1);
        int amountCol = basicColIdx.getOrDefault("借款金额", -1);
        int openDateCol = basicColIdx.getOrDefault("开立日期", -1);
    
        for (int r = basicHeaderRow + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String acctType = typeCol >= 0 ? getCellStr(row.getCell(typeCol)) : "";
            if (!"D1".equals(acctType)) continue;
            String amountStr = amountCol >= 0 ? getCellStr(row.getCell(amountCol)) : "";
            if (amountStr.isEmpty()) continue;
            try {
                long amount = Long.parseLong(COMMA_WS_PATTERN.matcher(amountStr).replaceAll(""));
                if (amount >= 500000) {
                    d1Positions.add(new int[]{r, (int) amount});
                    d1AcctIds.add(acctCol >= 0 ? getCellStr(row.getCell(acctCol)) : "");
                    d1OpenDates.add(openDateCol >= 0 ? getCellStr(row.getCell(openDateCol)) : "");
                }
            } catch (NumberFormatException ignored) {}
        }
    
        // 收集基本信息段所有账户编号，按账户编号数值排序（表现信息段按账户编号排序）
        List<String> allAcctIds = new ArrayList<>();
        for (int r = basicHeaderRow + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String acctType = typeCol >= 0 ? getCellStr(row.getCell(typeCol)) : "";
            if (acctType.isEmpty()) continue;
            String acctId = acctCol >= 0 ? getCellStr(row.getCell(acctCol)) : "";
            if (acctId.isEmpty()) continue;
            allAcctIds.add(acctId);
        }
        // 表现信息段和月度表现段按账户编号数值升序排列，需排序后匹配
        // 统一比较器：先按"是否纯数字"分组（数字在前），组内再按各自规则比较，
        // 避免 Integer.compare 与 String.compareTo 混用导致传递性违反（Comparison method violates its general contract）
        allAcctIds.sort((a, b) -> {
            if (a == b) return 0;
            if (a == null) return -1;
            if (b == null) return 1;
            boolean aNum = a.matches("\\d+");
            boolean bNum = b.matches("\\d+");
            if (aNum && bNum) {
                // 都是纯数字：用 Long 避免溢出，位数不同时先按位数比
                if (a.length() != b.length()) return Integer.compare(a.length(), b.length());
                return a.compareTo(b); // 位数相同，字典序=数值序
            }
            if (aNum) return -1;  // 数字在前
            if (bNum) return 1;   // 非数字在后
            return a.compareTo(b); // 都是非数字：字典序
        });

        // 2. 解析月度表现段：找到"剩余还款期数"和"本月应还款"列
        int monthlyHeaderRow = -1;
        Map<String, Integer> monthlyColIdx = new HashMap<>();
        for (int r = basicHeaderRow + 1; r <= Math.min(sheet.getLastRowNum(), sheet.getLastRowNum()); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("剩余还款期数".equals(h)) {
                    monthlyHeaderRow = r;
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) monthlyColIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (monthlyHeaderRow >= 0) break;
        }
    
        // 3. 读取月度表现数据，按账户编号建立映射
        Map<String, String[]> acctMonthlyMap = new LinkedHashMap<>(); // acctId → [term, payment]
        if (monthlyHeaderRow >= 0) {
            int termCol = monthlyColIdx.getOrDefault("剩余还款期数", -1);
            int payCol = monthlyColIdx.getOrDefault("本月应还款", -1);
            for (int i = 0; i < allAcctIds.size(); i++) {
                Row row = sheet.getRow(monthlyHeaderRow + 1 + i);
                if (row == null) break;
                String firstCell = getCellStr(row.getCell(0));
                if (firstCell.contains("特殊") || firstCell.contains("标注")) break;
                String term = termCol >= 0 ? getCellStr(row.getCell(termCol)) : "";
                String payment = payCol >= 0 ? getCellStr(row.getCell(payCol)) : "";
                acctMonthlyMap.put(allAcctIds.get(i), new String[]{term, payment});
            }
        }
    
        // 4. 解析"借贷账户最新表现信息段"获取每个账户的状态
        Map<String, String> acctStatusMap = new LinkedHashMap<>();
        {
            int perfHeaderRow = -1;
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                if (getCellStr(row.getCell(0)).contains("借贷账户最新表现信息段")) {
                    perfHeaderRow = r;
                    break;
                }
            }
            if (perfHeaderRow >= 0) {
                for (int i = 0; i < allAcctIds.size(); i++) {
                    Row statusRow = sheet.getRow(perfHeaderRow + 2 + i);
                    if (statusRow == null) break;
                    String status = getCellStr(statusRow.getCell(0));
                    if (status.isEmpty() || status.contains("特殊") || status.contains("标注")) break;
                    acctStatusMap.put(allAcctIds.get(i), status);
                }
            }
        }

        // 4. 组装大额贷款信息
        for (int i = 0; i < d1Positions.size(); i++) {
            String acctId = d1AcctIds.get(i);
            String openDate = d1OpenDates.get(i);
            String status = acctStatusMap.getOrDefault(acctId, "");
            int amount = d1Positions.get(i)[1];
    
            StringBuilder sb = new StringBuilder();
            sb.append("账户").append(acctId.isEmpty() ? "?" : acctId);
            sb.append(" 借款").append(formatAmount(String.valueOf(amount)));
            if (!openDate.isEmpty()) sb.append(" ").append(openDate.length() > 10 ? openDate.substring(0, 10) : openDate);
    
            // 添加期数和月供（仅未结清的贷款）
            if (!"3".equals(status)) {
                String[] monthly = acctMonthlyMap.get(acctId);
                if (monthly != null) {
                    String term = monthly[0];
                    String payment = monthly[1];
                    if (!term.isEmpty() && !"0".equals(term)) sb.append(" ").append(term).append("期");
                    if (!payment.isEmpty() && !"0".equals(payment)) sb.append(" 月供").append(formatAmount(payment));
                }
            }
    
            if ("3".equals(status)) sb.append(" [已结清]");
            else if ("2".equals(status)) sb.append(" [逾期]");
            else if ("5".equals(status)) sb.append(" [呆账]");
            else if (!status.isEmpty()) sb.append(" [").append(status).append("]");
            largeLoans.add(sb.toString());
        }
    
        return largeLoans;
    }

    /**
     * 格式化金额（元→万元）
     */
    private String formatAmount(String amountStr) {
        if (amountStr == null || amountStr.isEmpty()) return "";
        try {
            long val = Long.parseLong(COMMA_WS_PATTERN.matcher(amountStr).replaceAll(""));
            if (val >= 10000) {
                double wan = val / 10000.0;
                String s = String.format("%.1f", wan);
                if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
                return s + "万";
            }
            return val + "元";
        } catch (NumberFormatException e) {
            return amountStr;
        }
    }

    /**
     * 从征信报告提取关系（配偶关系 + 任职关系）
     */
    private List<RelationshipInfo> parseRelationshipsFromReport(Workbook wb, String subjectName) throws Exception {
        List<RelationshipInfo> rels = new ArrayList<>();

            // 1. 配偶关系
            Sheet marriageSheet = findSheet(wb, "婚姻信息");
            if (marriageSheet != null) {
                RelationshipInfo spouseRel = parseSpouseRelationship(marriageSheet, subjectName);
                if (spouseRel != null) rels.add(spouseRel);
            }

            // 2. 任职关系
            Sheet occupationSheet = findSheet(wb, "职业信息");
            if (occupationSheet != null) {
                List<RelationshipInfo> employerRels = parseEmployerRelationships(occupationSheet, subjectName);
                rels.addAll(employerRels);
            }

        return rels;
    }

    /**
     * 解析配偶关系
     */
    private RelationshipInfo parseSpouseRelationship(Sheet sheet, String subjectName) {
        // 查找表头行
        int headerRow = -1;
        Map<String, Integer> colIdx = new HashMap<>();
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("配偶姓名".equals(h)) {
                    headerRow = r;
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) colIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (headerRow >= 0) break;
        }
        if (headerRow < 0) return null;

        Row dataRow = sheet.getRow(headerRow + 1);
        if (dataRow == null) return null;

        String spouseName = getCellStr(dataRow.getCell(colIdx.getOrDefault("配偶姓名", -1)));
        String spouseId = getCellStr(dataRow.getCell(colIdx.getOrDefault("配偶证件号码", -1)));
        String spousePhone = getCellStr(dataRow.getCell(colIdx.getOrDefault("配偶联系电话", -1)));
        String marriageStatus = getCellStr(dataRow.getCell(colIdx.getOrDefault("婚姻状况", -1)));

        if (spouseName.isEmpty()) return null;

        RelationshipInfo rel = new RelationshipInfo(subjectName, spouseName, "家庭关系");
        rel.addDataSource("征信");
        rel.setEvidenceCount(1);
        rel.putDetail("关系", "配偶"); // 具体关系类型
        if (!spouseId.isEmpty()) {
            rel.setIdCard(spouseId);
        }

        log.info("[征信] " + subjectName + " → 配偶: " + spouseName);
        return rel;
    }

    /**
     * 解析任职关系（去重：同一单位合并）
     */
    private List<RelationshipInfo> parseEmployerRelationships(Sheet sheet, String subjectName) {
        List<RelationshipInfo> rels = new ArrayList<>();

        // 查找表头行
        int headerRow = -1;
        Map<String, Integer> colIdx = new HashMap<>();
        for (int r = 0; r <= Math.min(sheet.getLastRowNum(), 10); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String h = getCellStr(row.getCell(c));
                if ("工作单位".equals(h)) {
                    headerRow = r;
                    for (int cc = 0; cc < row.getLastCellNum(); cc++) {
                        String hh = getCellStr(row.getCell(cc));
                        if (!hh.isEmpty()) colIdx.put(hh, cc);
                    }
                    break;
                }
            }
            if (headerRow >= 0) break;
        }
        if (headerRow < 0) return rels;

        int employerCol = colIdx.getOrDefault("工作单位", -1);
        int titleCol = colIdx.getOrDefault("职务", -1);
        int startYearCol = colIdx.getOrDefault("进入本单位年份", -1);
        int updateCol = colIdx.getOrDefault("信息更新日期", -1);

        // 按单位去重
        Map<String, RelationshipInfo> empMap = new LinkedHashMap<>();
        for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String employer = employerCol >= 0 ? getCellStr(row.getCell(employerCol)) : "";
            if (employer.isEmpty()) continue;

            RelationshipInfo rel = empMap.get(employer);
            if (rel == null) {
                rel = new RelationshipInfo(subjectName, employer, "任职受雇");
                rel.addDataSource("征信");
                empMap.put(employer, rel);

                String title = titleCol >= 0 ? getCellStr(row.getCell(titleCol)) : "";
                if (!title.isEmpty()) rel.putDetail("职务", decodeJobTitle(title));
            }

            String startYear = startYearCol >= 0 ? getCellStr(row.getCell(startYearCol)) : "";
            if (!startYear.isEmpty() && !rel.getDetails().containsKey("入职年份")) {
                rel.putDetail("入职年份", startYear);
            }
        }

        rels.addAll(empMap.values());
        return rels;
    }

    // ==================== 工具方法 ====================

    /**
     * 按名称查找Sheet（模糊匹配）
     */
    private Sheet findSheet(Workbook wb, String keyword) {
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (wb.getSheetName(i).contains(keyword)) {
                return wb.getSheetAt(i);
            }
        }
        return null;
    }

    /**
     * 婚姻状况代码转文字
     * 10=未婚, 20=已婚, 30=丧偶, 40=离婚, 90=其他
     */
    private String decodeMarriageStatus(String code) {
        if (code == null || code.isEmpty()) return "";
        switch (code.trim()) {
            case "10": return "未婚";
            case "20": return "已婚";
            case "30": return "丧偶";
            case "40": return "离婚";
            case "90": return "其他";
            default: return code;
        }
    }

    /**
     * 职务代码转文字（常见代码）
     */
    private String decodeJobTitle(String code) {
        if (code == null || code.isEmpty()) return "";
        // 保留原始值，如果是纯数字代码则尝试转换
        switch (code.trim()) {
            case "1": return "高级管理人员";
            case "2": return "中层管理人员";
            case "3": return "一般员工";
            case "Z": return "其他";
            default: return code; // 非代码直接返回
        }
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
