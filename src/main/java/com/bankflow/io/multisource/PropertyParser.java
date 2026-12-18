package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.PersonInfo;
import com.bankflow.util.BankFlowLogger;

import java.io.File;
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
 *
 * 房产Excel的解析结果复用 {@link FamilyAssetParser} 的按文件缓存，
 * 同一批源文件在主链路中只被物理打开一次；缓存生命周期由本轮分析的
 * {@link DataSourceParseContext} 决定。
 */
public class PropertyParser implements DataSourceParser {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(PropertyParser.class);
    private static final String DIR_KEYWORD = "自然资源部";
    private static final Pattern FILE_NAME_PATTERN = 
        Pattern.compile("^(.+?)_([\\d]{17}[\\dXx]?)_(.+)$");

    /** 未 bind 时使用独立上下文，避免静态缓存跨轮次残留 */
    private FamilyAssetParser familyAssets = new FamilyAssetParser(new DataSourceParseContext());

    @Override
    public void bind(DataSourceParseContext context) {
        this.familyAssets = new FamilyAssetParser(context);
    }

    @Override
    public DataSourceKey getKey() {
        return DataSourceKey.PROPERTY;
    }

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
     * 解析房产共有人（从房地产权sheet的"共有人名称"列）。
     * 复用 FamilyAssetParser 已解析（或正在解析）的同一份文件数据，不重复打开Excel。
     */
    private List<PersonInfo> parseCoOwners(File file) {
        List<PersonInfo> coOwners = new ArrayList<>();

        try {
            for (FamilyAssetParser.PropertyRow row : familyAssets.readPropertyRows(file)) {
                if (!"房地产权".equals(row.sheetType)) continue;
                if (row.coOwnerName == null || row.coOwnerName.isEmpty()) continue;

                PersonInfo coOwner = new PersonInfo(row.coOwnerName, row.coOwnerIdCard == null ? "" : row.coOwnerIdCard);
                coOwner.setAttribute("证件类型", row.coOwnerIdType == null ? "" : row.coOwnerIdType);
                coOwner.addDataSource(getDataSourceName());
                coOwner.incrementRecordCount();
                coOwners.add(coOwner);
            }
        } catch (Exception e) {
            log.warning("[自然资源部] 解析共有人失败: " + e.getMessage());
        }

        return coOwners;
    }
}
