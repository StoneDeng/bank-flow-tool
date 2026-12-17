package com.bankflow.io.multisource;

import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.CompanyRegistration;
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
 * 市场监管总局企业登记信息（定向查询）解析器
 * 目录名关键字：市场监管
 * 文件名格式：姓名_身份证号_案件号_企业登记信息.xlsx
 * 
 * 核心Sheet：
 * - 企业基本信息：企业名称、法定代表人、注册资本等
 * - 自然人出资信息：股东姓名、证件号码、认缴出资额、出资比例
 * - 主要人员：高管姓名、职务、证件号码
 */
public class BusinessRegistrationParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(BusinessRegistrationParser.class);

    private static final String DIR_KEYWORD = "市场监管";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "市场监管";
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
     * 提取关系：企业任职关系 + 共同投资关系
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

    /**
     * 单次解析结果：同一批文件只打开一次，各入口按需取用。
     * 各列表的产出顺序与原方法逐个调用时一致。
     */
    public static final class ParseBundle {
        public final List<PersonInfo> persons = new ArrayList<>();
        public final List<RelationshipInfo> relationships = new ArrayList<>();
        public final List<CompanyAffiliation> affiliations = new ArrayList<>();
        public final List<CompanyAffiliation> corporateShareholders = new ArrayList<>();
        public final Map<String, CompanyRegistration> registrations = new LinkedHashMap<>();
    }

    private static final class CachedBundle {
        private final String fingerprint;
        private final ParseBundle bundle;

        private CachedBundle(String fingerprint, ParseBundle bundle) {
            this.fingerprint = fingerprint;
            this.bundle = bundle;
        }
    }

    /**
     * 目录级缓存：key = 绝对路径，value = 文件指纹 + 单次解析结果。
     * 文件指纹（名称/大小/修改时间）变化时重新解析，避免拿到过期数据。
     */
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

    /**
     * 一次遍历、每个文件只打开一次，按 Sheet 判断分别产出人物 / 关系 / 人企任职 / 法人股东 / 企业登记。
     */
    public ParseBundle parseBundle(File directory) {
        if (directory == null || !directory.isDirectory()) {
            return new ParseBundle();
        }
        File[] files = listDataFiles(directory);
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

    private static File[] listDataFiles(File directory) {
        File[] files = directory.listFiles((d, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        return files != null ? files : new File[0];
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
        Map<String, CompanyAffiliation> affDedup = new LinkedHashMap<>();
        Map<String, CompanyAffiliation> corpDedup = new LinkedHashMap<>();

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

            // 与原 parseAffiliations / parseCompanyShareholders 的文件过滤保持一致：
            // 仅 .xlsx 且排除 ~$ 临时文件
            boolean affiliationFile = file.isFile()
                    && file.getName().toLowerCase().endsWith(".xlsx")
                    && !file.getName().startsWith("~$");

            try (FileInputStream fis = new FileInputStream(file);
                 Workbook workbook = WorkbookFactory.create(fis)) {

                // 原 parse()：主体人 + 关联人员
                try {
                    if (!subjectName.isEmpty()) {
                        PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                        subject.addDataSource(getDataSourceName());
                        // 从"企业基本信息"Sheet提取企业住所
                        extractEnterpriseAddresses(workbook, subject, subjectName);
                        bundle.persons.add(subject);
                    }
                    List<PersonInfo> relatedPersons = parseRelatedPersons(workbook, subjectName);
                    bundle.persons.addAll(relatedPersons);
                    log.info("[市场监管] " + subjectName + " → 关联人员 " + relatedPersons.size()
                            + " 人 (来自: " + file.getName() + ")");
                } catch (Exception e) {
                    log.warning("[市场监管] 解析文件失败: " + file.getName() + " - " + e.getMessage());
                }

                // 原 parseAllRelationships()：主体名为空则整个文件跳过
                if (!subjectName.isEmpty()) {
                    try {
                        // 企业任职关系（从主要人员Sheet）
                        List<RelationshipInfo> dutyRels = parseDutyRelationships(workbook, subjectName);
                        bundle.relationships.addAll(dutyRels);
                        // 共同投资关系（从自然人出资信息Sheet）
                        List<RelationshipInfo> investRels = parseInvestmentRelationships(workbook, subjectName);
                        bundle.relationships.addAll(investRels);
                        log.info("[市场监管] " + subjectName + " → 企业任职关系 " + dutyRels.size()
                                + " 条、共同投资关系 " + investRels.size() + " 条");
                    } catch (Exception e) {
                        log.warning("[市场监管] 关系提取失败: " + file.getName() + " - " + e.getMessage());
                    }
                }

                if (affiliationFile) {
                    try {
                        collectDutyAffiliations(workbook, affDedup);
                        collectShareholderAffiliations(workbook, affDedup);
                    } catch (Exception e) {
                        log.warning("[市场监管] 解析人企任职关系失败: " + file.getName() + " - " + e.getMessage());
                    }
                    try {
                        collectCorporateShareholderAffiliations(workbook, corpDedup);
                    } catch (Exception e) {
                        log.warning("[市场监管] 解析法人股东关系失败: " + file.getName() + " - " + e.getMessage());
                    }
                }

                // 原 parseCompanyRegistrations()：所有 .xlsx/.xls
                try {
                    collectCompanyRegistrations(workbook, bundle.registrations);
                } catch (Exception e) {
                    log.warning("[市场监管] 解析统一社会信用代码文件失败: " + file.getName() + " - " + e.getMessage());
                }
            } catch (Exception e) {
                log.warning("[市场监管] 打开文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        bundle.affiliations.addAll(affDedup.values());
        bundle.corporateShareholders.addAll(corpDedup.values());
        if (!bundle.registrations.isEmpty()) {
            log.info("[市场监管] 企业登记信息（信用代码）：" + bundle.registrations.size() + " 家");
        }
        return bundle;
    }

    // ==================== 人企任职关系（按行精确解析） ====================

    /**
     * 按行解析人企任职关系，用于「人员→关联企业」「企业→关联自然人」双向索引。
     * 与 parseAllRelationships 的区别：后者把同一人的多家企业合并成一条人-人关系，
     * 无法还原「哪个职务属于哪家企业」；本方法对每一行独立产出。
     * 另外文件主体可能是企业也可能是人（定向查询按人查时主体为人名），
     * 因此企业名一律取自表内「企业（机构）名称」列，不依赖文件名。
     */
    public List<CompanyAffiliation> parseAffiliations(File directory) {
        return new ArrayList<>(parseBundle(directory).affiliations);
    }

    /** 「主要人员」Sheet：高管与法定代表人 */
    private void collectDutyAffiliations(Workbook workbook, Map<String, CompanyAffiliation> dedup) {
        Sheet sheet = findSheetByName(workbook, "主要人员");
        if (sheet == null || sheet.getRow(0) == null) return;
        Map<String, Integer> colIdx = buildColIndex(sheet.getRow(0));

        int nameCol = colIdx.getOrDefault("主要人员姓名", -1);
        int companyCol = colIdx.getOrDefault("企业（机构）名称", -1);
        int titleCol = colIdx.getOrDefault("职务", -1);
        int idCardCol = colIdx.getOrDefault("证件号码/代表证编号", -1);
        int legalFlagCol = colIdx.getOrDefault("法定代表人标志/首席代表标志/负责人标识", -1);
        if (nameCol < 0 || companyCol < 0) return;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String person = getCellStr(row.getCell(nameCol));
            String company = getCellStr(row.getCell(companyCol));
            if (person.isEmpty() || company.isEmpty()) continue;

            String title = titleCol >= 0 ? getCellStr(row.getCell(titleCol)) : "";
            String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";
            String legalFlag = legalFlagCol >= 0 ? getCellStr(row.getCell(legalFlagCol)) : "";

            List<String> titles = new ArrayList<>();
            if (!title.isEmpty()) {
                for (String t : title.split("[、,，/;；]")) {
                    String one = t.trim();
                    if (!one.isEmpty() && !titles.contains(one)) titles.add(one);
                }
            }
            // 职务为空但法定代表人标志为"是"时，仍应记为法定代表人
            if ("是".equals(legalFlag.trim()) && !titles.contains("法定代表人")) {
                titles.add("法定代表人");
            }
            if (titles.isEmpty()) titles.add("");

            for (String one : titles) {
                String role = one.contains("法定代表人")
                        ? CompanyAffiliation.ROLE_LEGAL_REP
                        : CompanyAffiliation.ROLE_EXECUTIVE;
                putAffiliation(dedup, company, person, role, one, idCard);
            }
        }
    }

    /** 「自然人出资信息」Sheet：自然人股东 */
    private void collectShareholderAffiliations(Workbook workbook, Map<String, CompanyAffiliation> dedup) {
        Sheet sheet = findSheetByName(workbook, "自然人出资信息");
        if (sheet == null || sheet.getRow(0) == null) return;
        Map<String, Integer> colIdx = buildColIndex(sheet.getRow(0));

        int nameCol = colIdx.getOrDefault("自然人姓名", -1);
        int companyCol = colIdx.getOrDefault("企业（机构）名称", -1);
        int idCardCol = colIdx.getOrDefault("自然人证件号码", -1);
        int amountCol = colIdx.getOrDefault("认缴出资额（万元）", -1);
        int ratioCol = colIdx.getOrDefault("认缴出资比例", -1);
        if (nameCol < 0 || companyCol < 0) return;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String person = getCellStr(row.getCell(nameCol));
            String company = getCellStr(row.getCell(companyCol));
            if (person.isEmpty() || company.isEmpty()) continue;

            String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";
            String amount = amountCol >= 0 ? trimZeros(getCellStr(row.getCell(amountCol))) : "";
            String ratio = ratioCol >= 0 ? getCellStr(row.getCell(ratioCol)) : "";

            StringBuilder detail = new StringBuilder();
            if (!amount.isEmpty()) detail.append("认缴 ").append(amount).append("万元");
            String pct = formatRatio(ratio);
            if (!pct.isEmpty()) {
                if (detail.length() > 0) detail.append("，");
                detail.append(pct).append("%");
            }
            putAffiliation(dedup, company, person, CompanyAffiliation.ROLE_SHAREHOLDER,
                    detail.toString(), idCard);
        }
    }

    /**
     * 按行解析法人股东关系（「非自然人出资信息」Sheet）。
     * 返回的 CompanyAffiliation 中：companyName = 投资企业，personName = 被投资企业，
     * role 固定为股东，detail 为认缴出资额与比例。用于企业↔企业股权关联识别。
     */
    public List<CompanyAffiliation> parseCompanyShareholders(File directory) {
        return new ArrayList<>(parseBundle(directory).corporateShareholders);
    }

    /** 「非自然人出资信息」Sheet：法人股东（企业持股企业） */
    private void collectCorporateShareholderAffiliations(Workbook workbook, Map<String, CompanyAffiliation> dedup) {
        Sheet sheet = findSheetByName(workbook, "非自然人出资信息");
        if (sheet == null || sheet.getRow(0) == null) return;
        Map<String, Integer> colIdx = buildColIndex(sheet.getRow(0));

        int investorCol = colIdx.getOrDefault("投资人/主管部门名称", -1);
        int companyCol = colIdx.getOrDefault("企业（机构）名称", -1);
        int amountCol = colIdx.getOrDefault("认缴出资额", -1);
        int ratioCol = colIdx.getOrDefault("认缴出资比例", -1);
        if (investorCol < 0 || companyCol < 0) return;

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String investor = getCellStr(row.getCell(investorCol));
            String company = getCellStr(row.getCell(companyCol));
            if (investor.isEmpty() || company.isEmpty() || investor.equals(company)) continue;

            String amount = amountCol >= 0 ? trimZeros(getCellStr(row.getCell(amountCol))) : "";
            String ratio = ratioCol >= 0 ? getCellStr(row.getCell(ratioCol)) : "";

            StringBuilder detail = new StringBuilder();
            if (!amount.isEmpty()) detail.append("认缴 ").append(amount).append("万元");
            String pct = formatRatio(ratio);
            if (!pct.isEmpty()) {
                if (detail.length() > 0) detail.append("，");
                detail.append(pct).append("%");
            }
            // companyName = 投资企业（展示名），personName = 被投资企业（索引键）
            putAffiliation(dedup, investor, company, CompanyAffiliation.ROLE_SHAREHOLDER,
                    detail.toString(), null);
        }
    }

    private void putAffiliation(Map<String, CompanyAffiliation> dedup, String company, String person,
                                String role, String detail, String idCard) {
        String key = company.trim() + "|" + person.trim() + "|" + role + "|" + (detail == null ? "" : detail.trim());
        dedup.putIfAbsent(key, new CompanyAffiliation(company.trim(), person.trim(), role, detail, idCard));
    }

    /** 去除数字尾部的零：200.000000 → 200 */
    private static String trimZeros(String value) {
        if (value.isEmpty()) return value;
        if (!value.contains(".")) return value;
        String s = value;
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** 认缴出资比例：≤1 视为小数比例（0.18 → 18%），&gt;1 视为已是百分数 */
    private static String formatRatio(String value) {
        if (value.isEmpty()) return "";
        try {
            double v = Double.parseDouble(value);
            if (Double.isNaN(v) || v <= 0) return "";
            double pct = v <= 1.0 ? v * 100 : v;
            if (Math.abs(pct - Math.round(pct)) < 0.01) return String.valueOf(Math.round(pct));
            return String.format("%.2f", pct);
        } catch (NumberFormatException e) {
            return "";
        }
    }

    // ==================== 关系提取 ====================
    /**
     * 解析企业任职关系（从"主要人员"Sheet）
     * 对每个非主体人，生成一条 RelationshipInfo
     */
    private List<RelationshipInfo> parseDutyRelationships(Workbook wb, String subjectName) throws Exception {
        List<RelationshipInfo> rels = new ArrayList<>();

            Sheet sheet = findSheetByName(wb, "主要人员");
            if (sheet == null) return rels;

            // 第0行为表头
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return rels;
            Map<String, Integer> colIdx = buildColIndex(headerRow);

            int nameCol = colIdx.getOrDefault("主要人员姓名", -1);
            int companyNameCol = colIdx.getOrDefault("企业（机构）名称", -1);
            int titleCol = colIdx.getOrDefault("职务", -1);
            int idCardCol = colIdx.getOrDefault("证件号码/代表证编号", -1);
            // 法定代表人标志：部分记录职务为空但标志为“是”（如仅登记为法定代表人），需据此判定角色
            int legalFlagCol = colIdx.getOrDefault("法定代表人标志/首席代表标志/负责人标识", -1);

            if (nameCol < 0 || companyNameCol < 0) return rels;

            // 按人员姓名聚合（同一人可能身兼多职）
            // key: 人员姓名, value: RelationshipInfo
            Map<String, RelationshipInfo> personRelMap = new LinkedHashMap<>();
            Map<String, List<String>> personTitlesMap = new LinkedHashMap<>();
            Map<String, List<String>> personCompaniesMap = new LinkedHashMap<>();

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String personName = getCellStr(row.getCell(nameCol));
                String companyName = getCellStr(row.getCell(companyNameCol));
                String title = titleCol >= 0 ? getCellStr(row.getCell(titleCol)) : "";
                String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";
                String legalFlag = legalFlagCol >= 0 ? getCellStr(row.getCell(legalFlagCol)) : "";

                if (personName.isEmpty() || companyName.isEmpty()) continue;
                // 跳过主体人自己
                if (personName.equals(subjectName)) continue;

                RelationshipInfo rel = personRelMap.get(personName);
                if (rel == null) {
                    rel = new RelationshipInfo(subjectName, personName, "企业任职");
                    rel.addDataSource("市场监管");
                    rel.setStrength(50);
                    if (!idCard.isEmpty()) {
                        rel.setIdCard(idCard);
                    }
                    personRelMap.put(personName, rel);
                    personTitlesMap.put(personName, new ArrayList<>());
                    personCompaniesMap.put(personName, new ArrayList<>());
                }

                // 追加职务和企业名
                List<String> titles = personTitlesMap.get(personName);
                if (!title.isEmpty() && !titles.contains(title)) {
                    titles.add(title);
                }
                // 法定代表人标志为“是”但职务为空时，补记角色，避免法人身份丢失
                if ("是".equals(legalFlag.trim()) && !titles.contains("法定代表人")) {
                    titles.add("法定代表人");
                }
                List<String> companies = personCompaniesMap.get(personName);
                if (!companies.contains(companyName)) {
                    companies.add(companyName);
                }
            }

            // 汇总到 RelationshipInfo
            for (Map.Entry<String, RelationshipInfo> entry : personRelMap.entrySet()) {
                RelationshipInfo rel = entry.getValue();
                String personName = entry.getKey();
                List<String> titles = personTitlesMap.get(personName);
                List<String> companies = personCompaniesMap.get(personName);

                rel.putDetail("企业名称", String.join("、", companies));
                if (!titles.isEmpty()) {
                    rel.putDetail("职务", String.join("、", new LinkedHashSet<>(titles)));
                }
                rel.setEvidenceCount(companies.size());
                rels.add(rel);
            }
        return rels;
    }

    /**
     * 解析共同投资关系（从"自然人出资信息"Sheet）
     * 对每个非主体人股东，生成一条 RelationshipInfo
     */
    private List<RelationshipInfo> parseInvestmentRelationships(Workbook wb, String subjectName) throws Exception {
        List<RelationshipInfo> rels = new ArrayList<>();

            Sheet sheet = findSheetByName(wb, "自然人出资信息");
            if (sheet == null) return rels;

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return rels;
            Map<String, Integer> colIdx = buildColIndex(headerRow);

            int nameCol = colIdx.getOrDefault("自然人姓名", -1);
            int companyNameCol = colIdx.getOrDefault("企业（机构）名称", -1);
            int idCardCol = colIdx.getOrDefault("自然人证件号码", -1);
            int subscribedAmountCol = colIdx.getOrDefault("认缴出资额（万元）", -1);
            int subscribedRatioCol = colIdx.getOrDefault("认缴出资比例", -1);

            if (nameCol < 0 || companyNameCol < 0) return rels;

            // 按人员姓名聚合（同一人可能在多个公司投资）
            Map<String, RelationshipInfo> personRelMap = new LinkedHashMap<>();
            Map<String, List<String>> personCompaniesMap = new LinkedHashMap<>();
            Map<String, List<String>> personAmountsMap = new LinkedHashMap<>();

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String personName = getCellStr(row.getCell(nameCol));
                String companyName = getCellStr(row.getCell(companyNameCol));
                String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";

                if (personName.isEmpty() || companyName.isEmpty()) continue;
                // 跳过主体人自己
                if (personName.equals(subjectName)) continue;

                RelationshipInfo rel = personRelMap.get(personName);
                if (rel == null) {
                    rel = new RelationshipInfo(subjectName, personName, "共同投资");
                    rel.addDataSource("市场监管");
                    rel.setStrength(60);
                    if (!idCard.isEmpty()) {
                        rel.setIdCard(idCard);
                    }
                    personRelMap.put(personName, rel);
                    personCompaniesMap.put(personName, new ArrayList<>());
                    personAmountsMap.put(personName, new ArrayList<>());
                }

                List<String> companies = personCompaniesMap.get(personName);
                if (!companies.contains(companyName)) {
                    companies.add(companyName);
                }

                // 记录出资额和比例
                String amount = subscribedAmountCol >= 0 ? getCellStr(row.getCell(subscribedAmountCol)) : "";
                String ratio = subscribedRatioCol >= 0 ? getCellStr(row.getCell(subscribedRatioCol)) : "";
                if (!amount.isEmpty()) {
                    personAmountsMap.get(personName).add(companyName + ":" + amount + "万元" + (ratio.isEmpty() ? "" : "(" + ratio + ")"));
                }
            }

            // 汇总到 RelationshipInfo
            for (Map.Entry<String, RelationshipInfo> entry : personRelMap.entrySet()) {
                RelationshipInfo rel = entry.getValue();
                String personName = entry.getKey();
                List<String> companies = personCompaniesMap.get(personName);
                List<String> amounts = personAmountsMap.get(personName);

                rel.putDetail("企业名称", String.join("、", companies));
                if (!amounts.isEmpty()) {
                    rel.putDetail("出资详情", String.join("; ", amounts));
                }
                rel.setEvidenceCount(companies.size());
                rels.add(rel);
            }
        return rels;
    }

    // ==================== 人员提取 ====================

    /**
     * 从企业登记信息文件中提取关联人员（非主体人）
     */
    private List<PersonInfo> parseRelatedPersons(Workbook wb, String subjectName) throws Exception {
        List<PersonInfo> persons = new ArrayList<>();
        Set<String> addedNames = new HashSet<>();

            // 从"主要人员"Sheet提取
            Sheet personnelSheet = findSheetByName(wb, "主要人员");
            if (personnelSheet != null) {
                Row headerRow = personnelSheet.getRow(0);
                if (headerRow != null) {
                    Map<String, Integer> colIdx = buildColIndex(headerRow);
                    int nameCol = colIdx.getOrDefault("主要人员姓名", -1);
                    int idCardCol = colIdx.getOrDefault("证件号码/代表证编号", -1);
                    int titleCol = colIdx.getOrDefault("职务", -1);

                    for (int r = 1; r <= personnelSheet.getLastRowNum(); r++) {
                        Row row = personnelSheet.getRow(r);
                        if (row == null) continue;
                        String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                        if (name.isEmpty() || name.equals(subjectName)) continue;
                        if (addedNames.contains(name)) continue;

                        String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";
                        String title = titleCol >= 0 ? getCellStr(row.getCell(titleCol)) : "";

                        PersonInfo p = new PersonInfo(name, idCard);
                        p.addDataSource(getDataSourceName());
                        p.incrementRecordCount();
                        if (!title.isEmpty()) p.setAttribute("职务", title);
                        persons.add(p);
                        addedNames.add(name);
                    }
                }
            }

            // 从"自然人出资信息"Sheet提取
            Sheet investSheet = findSheetByName(wb, "自然人出资信息");
            if (investSheet != null) {
                Row headerRow = investSheet.getRow(0);
                if (headerRow != null) {
                    Map<String, Integer> colIdx = buildColIndex(headerRow);
                    int nameCol = colIdx.getOrDefault("自然人姓名", -1);
                    int idCardCol = colIdx.getOrDefault("自然人证件号码", -1);

                    for (int r = 1; r <= investSheet.getLastRowNum(); r++) {
                        Row row = investSheet.getRow(r);
                        if (row == null) continue;
                        String name = nameCol >= 0 ? getCellStr(row.getCell(nameCol)) : "";
                        if (name.isEmpty() || name.equals(subjectName)) continue;
                        if (addedNames.contains(name)) continue;

                        String idCard = idCardCol >= 0 ? getCellStr(row.getCell(idCardCol)) : "";
                        PersonInfo p = new PersonInfo(name, idCard);
                        p.addDataSource(getDataSourceName());
                        p.incrementRecordCount();
                        persons.add(p);
                        addedNames.add(name);
                    }
                }
            }
        return persons;
    }

    /**
     * 从"企业基本信息"Sheet提取企业住所，存入 PersonInfo.attributes
     * 同一人可能关联多个企业，地址以 List<String> 存储
     */
    private void extractEnterpriseAddresses(Workbook wb, PersonInfo subject, String subjectName) {
        try {

            Sheet sheet = findSheetByName(wb, "企业基本信息");
            if (sheet == null) return;

            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return;
            Map<String, Integer> colIdx = buildColIndex(headerRow);

            int addrCol = colIdx.getOrDefault("住所", -1);
            if (addrCol < 0) return;

            // 按法定代表人匹配（确保是该主体人关联的企业）
            int legalRepCol = colIdx.getOrDefault("法定代表人", -1);

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;

                // 如果有法定代表人列，检查是否匹配主体人
                if (legalRepCol >= 0) {
                    String legalRep = getCellStr(row.getCell(legalRepCol));
                    if (!legalRep.isEmpty() && !legalRep.equals(subjectName)) continue;
                }

                String addr = getCellStr(row.getCell(addrCol));
                if (addr.isEmpty()) continue;

                // 以 List<String> 存储（一人可能关联多个企业住所）
                @SuppressWarnings("unchecked")
                List<String> existingList = (List<String>) subject.getAttribute("企业住所");
                if (existingList == null) {
                    existingList = new ArrayList<>();
                    subject.setAttribute("企业住所", existingList);
                }
                if (!existingList.contains(addr)) {
                    existingList.add(addr);
                }
            }
        } catch (Exception e) {
            log.warning("[市场监管] 提取企业住所失败: " + e.getMessage());
        }
    }

    // ==================== 工具方法 ====================

    /**
     * 解析"统一社会信用代码"单表文件 → 企业登记信息（key = 清洗后的企业名称）。
     * 文件 Sheet 名为"统一社会信用代码"，表头行 + 数据行的平铺结构，
     * 同一企业可能出现内容完全相同的重复行，按名称合并去重（非空字段互补）。
     * 与 parse/parseAllRelationships 读取的"企业基本信息/主要人员/自然人出资信息"Sheet 互不冲突。
     */
    public Map<String, CompanyRegistration> parseCompanyRegistrations(File directory) {
        return new LinkedHashMap<>(parseBundle(directory).registrations);
    }

    /** 「统一社会信用代码」Sheet → 企业登记信息（workbook 由调用方单次打开） */
    private void collectCompanyRegistrations(Workbook wb, Map<String, CompanyRegistration> result) {
        Sheet sheet = findSheetByName(wb, "统一社会信用代码");
        if (sheet == null) return; // 非信用代码单表文件，跳过

        Row headerRow = sheet.getRow(0);
        if (headerRow == null) return;
        Map<String, Integer> colIdx = buildColIndex(headerRow);

        int nameCol = firstCol(colIdx, "机构名称", "名称");
        if (nameCol < 0) return;
        int creditCol = firstCol(colIdx, "统一社会信用代码");
        int regNoCol = firstCol(colIdx, "注册号");
        int legalRepCol = firstCol(colIdx, "法定代表人");
        int regCapCol = firstCol(colIdx, "注册资本");
        int currencyCol = firstCol(colIdx, "注册资本币种");
        int paidCol = firstCol(colIdx, "实收资本");
        int establishCol = firstCol(colIdx, "成立日期");
        int scopeCol = firstCol(colIdx, "经营范围");
        int periodFromCol = firstCol(colIdx, "经营期限起");
        int periodToCol = firstCol(colIdx, "经营期限止");
        int statusCol = firstCol(colIdx, "经营状态");
        int authorityCol = firstCol(colIdx, "登记机关");
        int addrCol = firstCol(colIdx, "机构地址");

        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String name = getCellStr(row.getCell(nameCol));
            if (name.isEmpty()) continue;

            CompanyRegistration reg = new CompanyRegistration();
            reg.setName(name);
            reg.setCreditCode(cellText(row, creditCol));
            reg.setRegNumber(cellText(row, regNoCol));
            reg.setLegalRep(cellText(row, legalRepCol));
            reg.setRegCapital(cellText(row, regCapCol));
            reg.setCapitalCurrency(cellText(row, currencyCol));
            reg.setPaidInCapital(cellText(row, paidCol));
            reg.setEstablishDate(cellText(row, establishCol));
            reg.setBusinessScope(cellText(row, scopeCol));
            reg.setPeriodFrom(cellText(row, periodFromCol));
            reg.setPeriodTo(cellText(row, periodToCol));
            reg.setStatus(cellText(row, statusCol));
            // 登记机关等字段在导出文件中可能含换行，统一压平
            reg.setRegAuthority(cellText(row, authorityCol).replaceAll("\\s+", ""));
            reg.setAddress(cellText(row, addrCol));

            String key = CompanyRegistration.cleanName(name);
            CompanyRegistration existing = result.get(key);
            if (existing == null) {
                result.put(key, reg);
            } else {
                existing.mergeFrom(reg);
            }
        }
    }

    /** 取多个候选表头名中第一个存在的列下标，无候选时返回 -1 */
    private static int firstCol(Map<String, Integer> colIdx, String... names) {
        for (String n : names) {
            Integer idx = colIdx.get(n);
            if (idx != null) return idx;
        }
        return -1;
    }

    /** 按列下标取单元格文本，下标为 -1（列不存在）时返回空串 */
    private String cellText(Row row, int col) {
        return col < 0 ? "" : getCellStr(row.getCell(col));
    }


    /**
     * 按名称模糊查找Sheet（包含关键字即匹配）
     */
    private Sheet findSheetByName(Workbook wb, String keyword) {
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            String name = wb.getSheetName(i);
            if (name != null && name.contains(keyword)) {
                return wb.getSheetAt(i);
            }
        }
        return null;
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
