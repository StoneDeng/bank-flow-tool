package com.bankflow.io.multisource;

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
 * 自然资源部（全国库）解析器 — 房产信息
 * 目录名关键字：自然资源部
 * 文件名格式：姓名_身份证号_案件号_自然资源部（全国库）.xlsx
 * 
 * Sheet1（房地产权）：名称/证件/不动产单元号/坐落/面积/用途/交易金额/登记时间等
 * Sheet2（预告登记）：预售商品房预告登记信息
 */
public class PropertyParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(PropertyParser.class);
    private static final String DIR_KEYWORD = "自然资源部";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public String getDataSourceName() {
        return "自然资源部";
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
                    persons.add(subject);
                }

                // 解析"房地产权"sheet，提取共有人
                if (file.getName().contains("自然资源部")) {
                    List<PersonInfo> coOwners = parseCoOwners(file);
                    persons.addAll(coOwners);
                    log.info("[自然资源部] " + subjectName + " → 房产共有人 " + coOwners.size() + " 人 (来自: " + file.getName() + ")");
                }

            } catch (Exception e) {
                log.warning("[自然资源部] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }

    /**
     * 解析房产共有人（从房地产权sheet的"共有人名称"列）
     */
    private List<PersonInfo> parseCoOwners(File file) {
        List<PersonInfo> coOwners = new ArrayList<>();
        
        try (FileInputStream fis = new FileInputStream(file);
             Workbook workbook = new XSSFWorkbook(fis)) {
            
            // 查找"房地产权" sheet
            Sheet sheet = null;
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                if ("房地产权".equals(workbook.getSheetName(i))) {
                    sheet = workbook.getSheetAt(i);
                    break;
                }
            }
            
            if (sheet == null) return coOwners;
            
            Row headerRow = sheet.getRow(0);
            if (headerRow == null) return coOwners;
            
            Map<String, Integer> colIndex = buildColumnIndex(headerRow);
            
            int coOwnerNameIdx = colIndex.getOrDefault("共有人名称", -1);
            int coOwnerIdTypeIdx = colIndex.getOrDefault("共有人证件类型", -1);
            int coOwnerIdNumIdx = colIndex.getOrDefault("共有人证件号码", -1);
            
            if (coOwnerNameIdx < 0) return coOwners;
            
            // 遍历数据行
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                
                String coOwnerName = getCellStringValue(row.getCell(coOwnerNameIdx));
                if (coOwnerName.isEmpty()) continue;
                
                String idType = coOwnerIdTypeIdx >= 0 ? getCellStringValue(row.getCell(coOwnerIdTypeIdx)) : "";
                String idNum = coOwnerIdNumIdx >= 0 ? getCellStringValue(row.getCell(coOwnerIdNumIdx)) : "";
                
                PersonInfo coOwner = new PersonInfo(coOwnerName, idNum);
                coOwner.setAttribute("证件类型", idType);
                coOwner.addDataSource(getDataSourceName());
                coOwner.incrementRecordCount();
                coOwners.add(coOwner);
            }
            
        } catch (Exception e) {
            log.warning("[自然资源部] 解析共有人失败: " + e.getMessage());
        }
        
        return coOwners;
    }

    /**
     * 构建列索引映射
     */
    private Map<String, Integer> buildColumnIndex(Row headerRow) {
        Map<String, Integer> index = new HashMap<>();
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
