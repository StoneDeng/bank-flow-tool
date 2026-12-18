package com.bankflow.io.multisource;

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
 * 公安部机动车（定向查询）解析器 — 车辆信息
 * 目录名关键字：公安部机动车
 * 文件名格式：姓名_身份证号_案件号_公安部机动车信息*.xlsx
 * 
 * Sheet（机动车信息）：号牌号码/品牌/所有人/登记日期/状态/抵押/排量/住所地址等
 */
public class VehicleParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(VehicleParser.class);

    private static final String DIR_KEYWORD = "公安部机动车";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    @Override
    public DataSourceKey getKey() {
        return DataSourceKey.VEHICLE;
    }

    @Override
    public String getDataSourceName() {
        return "公安部机动车";
    }

    @Override
    public boolean canParse(File directory) {
        // 排除「公安部机动车违章信息」「公安部交通违法」等目录：均含「公安部机动车」子串，
        // 否则会被车辆解析器吃掉
        String name = directory.getName();
        return directory.isDirectory()
                && name.contains(DIR_KEYWORD)
                && !name.contains("违章")
                && !name.contains("违法");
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

            } catch (Exception e) {
                log.warning("[公安部机动车] 解析文件失败: " + file.getName() + " - " + e.getMessage());
            }
        }

        return persons;
    }
}
