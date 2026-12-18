package com.bankflow.io.multisource;

import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.PersonInfo;
import com.bankflow.util.BankFlowLogger;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.File;
import java.io.FileInputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 银行业金融机构账户信息（定向查询）解析器
 * 目录名关键字：银行业金融机构账户信息
 * 文件名格式：姓名_身份证号_审批表_商业银行账户信息_N.xlsx
 * 
 * Sheet1（客户基本信息）：住宅地址、工作单位、单位地址、联系电话等
 * Sheet2（账号基本信息）：卡号/账号、账户类别、账户状态、开户日期、账户余额等
 * Sheet3（关联子账户信息）：子账户类别、余额等
 */
public class BankAccountInfoParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(BankAccountInfoParser.class);
    private static final String DIR_KEYWORD = "银行业金融机构账户信息";
    private static final Pattern FILE_NAME_PATTERN =
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");
    // 预编译正则（避免循环内重复编译）
    private static final Pattern FILE_EXT_PATTERN = Pattern.compile("\\.(xlsx|xls)$");
    private static final Pattern NULL_RESIDUE_PATTERN = Pattern.compile("(?i)null");

    @Override
    public DataSourceKey getKey() {
        return DataSourceKey.BANK_ACCOUNT;
    }

    @Override
    public String getDataSourceName() {
        return "银行业金融机构账户信息";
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
                String fileName = FILE_EXT_PATTERN.matcher(file.getName()).replaceAll("");
                Matcher m = FILE_NAME_PATTERN.matcher(fileName);
                String subjectName = "", subjectIdCard = "";
                boolean standardName = m.matches();
                if (standardName) {
                    subjectName = m.group(1).trim();
                    subjectIdCard = m.group(2).trim();
                } else {
                    // 非标准命名：如 账号_国监查文号_商业银行账户信息_N
                    String[] parts = fileName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                    // 第二段仅当是18位身份证号才采用；否则是批次文号（如"国监查【2026】第038622号"），
                    // 绝不能当证件号——否则同批次所有人会按该"证件号"被合并成同一个人
                    if (parts.length > 1 && parts[1].trim().matches("\\d{17}[\\dXx]")) {
                        subjectIdCard = parts[1].trim();
                    }
                }

                if (subjectName.isEmpty()) continue;

                PersonInfo subject = new PersonInfo(subjectName, subjectIdCard);
                subject.addDataSource(getDataSourceName());

                try (FileInputStream fis = new FileInputStream(file);
                     Workbook workbook = WorkbookFactory.create(fis)) {

                    // 解析"客户基本信息"Sheet → 提取地址、工作单位等
                    Sheet customerSheet = findSheet(workbook, "客户基本信息");
                    if (customerSheet != null) {
                        parseCustomerInfo(customerSheet, subject);
                    }

                    // 解析"账号基本信息"Sheet → 提取账户列表
                    // 默认主体名/证件号用 subject 当前值：parseCustomerInfo 已在上方用
                    // "客户名称"列修正过（招商银行等名称列为空的文件），优先于文件名首段卡号
                    Sheet accountSheet = findSheet(workbook, "账号基本信息");
                    if (accountSheet != null) {
                        List<BankAccountInfo> accounts = parseAccountInfo(accountSheet, subject.getName(), subject.getIdCard());
                        // 将账户列表存入 attributes
                        subject.setAttribute("bankAccountInfos", accounts);
                        subject.incrementRecordCount();
                        // 非标准命名（首段为账号/卡号）时，用表内"名称"/"证件号码"回填真实主体：
                        // 文件名首段是被查账号，真实客户姓名/证件号在表内，避免姓名取成账号、
                        // 证件号取成批次文号导致同批次不同人被错误合并
                        if (!standardName) {
                            for (BankAccountInfo info : accounts) {
                                String realName = info.getPersonName();
                                if (realName != null && !realName.trim().isEmpty()
                                        && !realName.trim().matches("\\d+[Xx]?")) {
                                    subject.setName(realName.trim());
                                    String realId = info.getIdCard();
                                    if (realId != null && realId.trim().matches("\\d{17}[\\dXx]")) {
                                        subject.setIdCard(realId.trim());
                                    }
                                    break;
                                }
                            }
                        }
                        log.info("[银行账户信息] " + subject.getName() + " → " + accounts.size() + " 个账户 (来自: " + file.getName() + ")");
                    }
                }

                persons.add(subject);

            } catch (Exception e) {
                log.warning("[银行账户信息] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 解析"客户基本信息"Sheet，提取地址、工作单位、联系电话到PersonInfo
     */
    private void parseCustomerInfo(Sheet sheet, PersonInfo person) {
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) return;

        Map<String, Integer> colIndex = buildColumnIndex(headerRow);

        // 提取有价值的字段
        setAttributeIfPresent(colIndex, sheet, "住宅地址", person, "住宅地址");
        setAttributeIfPresent(colIndex, sheet, "工作单位", person, "工作单位");
        setAttributeIfPresent(colIndex, sheet, "单位地址", person, "单位地址");
        setAttributeIfPresent(colIndex, sheet, "账单地址", person, "账单地址");
        setAttributeIfPresent(colIndex, sheet, "联系电话", person, "银行预留电话");
        setAttributeIfPresent(colIndex, sheet, "联系手机", person, "银行预留手机");
        setAttributeIfPresent(colIndex, sheet, "邮箱地址", person, "银行预留邮箱");

        // 客户名称/反馈证件号码：部分银行（如招商银行）"名称"列为空，"客户名称"列才是真实户名。
        // 当前主体名缺失或为纯数字（非标准命名时首段是卡号）时，用客户名称修正主体身份
        int custNameIdx = colIndex.getOrDefault("客户名称", -1);
        int custIdIdx = colIndex.getOrDefault("反馈证件号码", -1);
        if (custNameIdx >= 0) {
            Row dataRow = sheet.getRow(1); // 第一行数据
            if (dataRow != null) {
                String custName = getCellStringValue(dataRow.getCell(custNameIdx)).trim();
                String curName = person.getName() == null ? "" : person.getName().trim();
                boolean curNameInvalid = curName.isEmpty() || curName.matches("\\d+[Xx]?");
                if (!custName.isEmpty() && !custName.matches("\\d+[Xx]?") && curNameInvalid) {
                    person.setName(custName);
                    if (custIdIdx >= 0) {
                        String custId = getCellStringValue(dataRow.getCell(custIdIdx)).trim();
                        if (custId.matches("\\d{17}[\\dXx]")) {
                            person.setIdCard(custId);
                        }
                    }
                }
            }
        }
    }

    private void setAttributeIfPresent(Map<String, Integer> colIndex, Sheet sheet,
                                        String columnName, PersonInfo person, String attrKey) {
        int idx = colIndex.getOrDefault(columnName, -1);
        if (idx >= 0) {
            Row dataRow = sheet.getRow(1); // 第一行数据
            if (dataRow != null) {
                String value = getCellStringValue(dataRow.getCell(idx));
                // 地址类字段清洗：银行系统拼接结构化组件时空值被导出为字面量"null"
                // 例如"中国null北京市null海淀区..."，去掉这些 null 残留
                if (attrKey.contains("地址")) {
                    value = cleanAddressNulls(value);
                }
                if (!value.isEmpty() && !"-".equals(value)) {
                    // 地址类字段：如果已存在则追加到列表，否则创建新列表
                    if (attrKey.contains("地址") || attrKey.contains("住址") || attrKey.contains("住所")) {
                        @SuppressWarnings("unchecked")
                        List<String> existingList = (List<String>) person.getAttribute(attrKey);
                        if (existingList == null) {
                            existingList = new ArrayList<>();
                            person.setAttribute(attrKey, existingList);
                        }
                        // 避免重复添加相同地址
                        if (!existingList.contains(value)) {
                            existingList.add(value);
                        }
                    } else {
                        // 非地址字段保持原有逻辑（覆盖）
                        person.setAttribute(attrKey, value);
                    }
                }
            }
        }
    }

    /**
     * 清洗地址中的字面量"null"残留。
     * 银行导出地址常由 国家+省+市+县+区+详细地址 拼接，空组件被写成字符串 null，
     * 如 "中国null北京市null海淀区北京大学万柳公寓" → "中国北京市海淀区北京大学万柳公寓"
     */
    static String cleanAddressNulls(String value) {
        if (value == null || value.isEmpty()) return "";
        return NULL_RESIDUE_PATTERN.matcher(value).replaceAll("").trim();
    }

    /**
     * 解析"账号基本信息"Sheet，返回账户列表
     */
    private List<BankAccountInfo> parseAccountInfo(Sheet sheet, String defaultName, String defaultIdCard) {
        List<BankAccountInfo> accounts = new ArrayList<>();

        Row headerRow = sheet.getRow(0);
        if (headerRow == null) return accounts;

        Map<String, Integer> colIndex = buildColumnIndex(headerRow);

        int nameIdx = colIndex.getOrDefault("名称", -1);
        int idCardIdx = colIndex.getOrDefault("证件号码", -1);
        int bankNameIdx = colIndex.getOrDefault("反馈单位", -1);
        int cardNoIdx = colIndex.getOrDefault("卡号", -1);
        int accountNoIdx = colIndex.getOrDefault("账号", -1);
        int accountTypeIdx = colIndex.getOrDefault("账户类别", -1);
        int statusIdx = colIndex.getOrDefault("账户状态", -1);
        int openDateIdx = colIndex.getOrDefault("开户日期", -1);
        int balanceIdx = colIndex.getOrDefault("账户余额", -1);
        int currencyIdx = colIndex.getOrDefault("币种", -1);

        for (int i = 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;

            // 卡号优先，卡号为空则取账号
            String cardNo = cardNoIdx >= 0 ? getCellStringValue(row.getCell(cardNoIdx)) : "";
            String accountNo = accountNoIdx >= 0 ? getCellStringValue(row.getCell(accountNoIdx)) : "";
            String finalAccountNo = !cardNo.isEmpty() ? cardNo : accountNo;
            if (finalAccountNo.isEmpty()) continue;

            // 名称/证件号列存在但单元格为空时（如招商银行只回卡号），退回默认主体信息
            String nameValue = nameIdx >= 0 ? getCellStringValue(row.getCell(nameIdx)) : "";
            String name = !nameValue.trim().isEmpty() ? nameValue : defaultName;
            String idCardValue = idCardIdx >= 0 ? getCellStringValue(row.getCell(idCardIdx)) : "";
            String idCard = !idCardValue.trim().isEmpty() ? idCardValue : defaultIdCard;

            BankAccountInfo info = new BankAccountInfo(name, idCard);
            info.setBankName(bankNameIdx >= 0 ? getCellStringValue(row.getCell(bankNameIdx)) : "");
            info.setCardNo(finalAccountNo);
            info.setAccountType(accountTypeIdx >= 0 ? getCellStringValue(row.getCell(accountTypeIdx)) : "");
            info.setAccountStatus(statusIdx >= 0 ? getCellStringValue(row.getCell(statusIdx)) : "");
            info.setOpenDate(formatOpenDate(openDateIdx >= 0 ? getCellStringValue(row.getCell(openDateIdx)) : ""));
            info.setBalance(balanceIdx >= 0 ? getCellStringValue(row.getCell(balanceIdx)) : "");
            info.setCurrency(currencyIdx >= 0 ? getCellStringValue(row.getCell(currencyIdx)) : "");

            accounts.add(info);
        }

        return accounts;
    }

    /**
     * 供外部调用：解析目录下所有文件，返回按姓名分组的账户信息
     * @param directory 数据源目录
     * @return Map<姓名, List<BankAccountInfo>>
     */
    public Map<String, List<BankAccountInfo>> parseBankAccountInfos(File directory) {
        Map<String, List<BankAccountInfo>> result = new LinkedHashMap<>();
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".xlsx") || name.endsWith(".xls"));
        if (files == null) return result;

        for (File file : files) {
            try (FileInputStream fis = new FileInputStream(file);
                 Workbook workbook = WorkbookFactory.create(fis)) {

                // 从文件名提取姓名
                String fileName = FILE_EXT_PATTERN.matcher(file.getName()).replaceAll("");
                Matcher m = FILE_NAME_PATTERN.matcher(fileName);
                String subjectName = "";
                String subjectIdCard = "";
                if (m.matches()) {
                    subjectName = m.group(1).trim();
                    subjectIdCard = m.group(2).trim();
                } else {
                    String[] parts = fileName.split("_", 3);
                    if (parts.length > 0) subjectName = parts[0].trim();
                    if (parts.length > 1) subjectIdCard = parts[1].trim();
                }
                if (subjectName.isEmpty()) continue;

                // 解析客户基本信息（获取地址等）
                String phone = "", address = "";
                Sheet customerSheet = findSheet(workbook, "客户基本信息");
                if (customerSheet != null) {
                    Map<String, Integer> colIndex = buildColumnIndex(customerSheet.getRow(0));
                    Row dataRow = customerSheet.getRow(1);
                    if (dataRow != null) {
                        int addrIdx = colIndex.getOrDefault("住宅地址", -1);
                        if (addrIdx >= 0) address = cleanAddressNulls(getCellStringValue(dataRow.getCell(addrIdx)));
                        int phoneIdx = colIndex.getOrDefault("联系手机", -1);
                        if (phoneIdx >= 0) phone = getCellStringValue(dataRow.getCell(phoneIdx));
                        if (phone.isEmpty()) {
                            phoneIdx = colIndex.getOrDefault("联系电话", -1);
                            if (phoneIdx >= 0) phone = getCellStringValue(dataRow.getCell(phoneIdx));
                        }

                        // 客户名称/反馈证件号码：部分银行（如招商银行）"名称"列为空，仅"客户名称"列有真实户名。
                        // 非标准命名时文件名首段是卡号（纯数字），此处用客户名称修正主体身份
                        int custNameIdx = colIndex.getOrDefault("客户名称", -1);
                        if (custNameIdx >= 0) {
                            String custName = getCellStringValue(dataRow.getCell(custNameIdx)).trim();
                            if (!custName.isEmpty() && !custName.matches("\\d+[Xx]?")
                                    && (subjectName.isEmpty() || subjectName.matches("\\d+[Xx]?"))) {
                                subjectName = custName;
                                int custIdIdx = colIndex.getOrDefault("反馈证件号码", -1);
                                if (custIdIdx >= 0) {
                                    String custId = getCellStringValue(dataRow.getCell(custIdIdx)).trim();
                                    if (custId.matches("\\d{17}[\\dXx]")) {
                                        subjectIdCard = custId;
                                    }
                                }
                            }
                        }
                    }
                }

                // 解析账号基本信息
                Sheet accountSheet = findSheet(workbook, "账号基本信息");
                if (accountSheet != null) {
                    List<BankAccountInfo> accounts = parseAccountInfo(accountSheet, subjectName, subjectIdCard);
                    // 补充地址和电话到每个账户
                    for (BankAccountInfo info : accounts) {
                        if (!address.isEmpty()) info.setAddress(address);
                        if (!phone.isEmpty()) info.setPhone(phone);
                    }
                    result.computeIfAbsent(subjectName, k -> new ArrayList<>()).addAll(accounts);
                }

            } catch (Exception e) {
                log.warning("[银行账户信息] 解析账户信息失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return result;
    }

    // ==================== 辅助方法 ====================

    private Sheet findSheet(Workbook workbook, String sheetName) {
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            if (sheetName.equals(workbook.getSheetName(i))) {
                return workbook.getSheetAt(i);
            }
        }
        return null;
    }

    private Map<String, Integer> buildColumnIndex(Row headerRow) {
        Map<String, Integer> index = new HashMap<>();
        if (headerRow == null) return index;
        for (int i = 0; i < headerRow.getLastCellNum(); i++) {
            Cell cell = headerRow.getCell(i);
            if (cell != null) {
                String header = getCellStringValue(cell).trim();
                if (!header.isEmpty()) {
                    index.put(header, i);
                }
            }
        }
        return index;
    }

    /**
     * 格式化开户日期（原始可能是 20190422 格式）
     */
    private String formatOpenDate(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        raw = raw.trim();
        // 尝试 yyyyMMdd 格式
        if (raw.matches("\\d{8}")) {
            return raw.substring(0, 4) + "-" + raw.substring(4, 6) + "-" + raw.substring(6, 8);
        }
        // 尝试 yyyyMMddHHmmss 格式
        if (raw.matches("\\d{14}")) {
            return raw.substring(0, 4) + "-" + raw.substring(4, 6) + "-" + raw.substring(6, 8);
        }
        return raw;
    }

    private String getCellStringValue(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    return cell.getDateCellValue().toString();
                }
                double num = cell.getNumericCellValue();
                if (num == (long) num) {
                    return String.valueOf((long) num);
                }
                return String.valueOf(num);
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            default:
                return "";
        }
    }
}
