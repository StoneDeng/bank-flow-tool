package com.bankflow.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 案件输入数据。
 * <p>
 * 只存放"案件本身"的数据：流水原始/去重数据、目标人员、多源采集记录（房产、车辆、个税、企业任职、
 * 银行账户、采集状态）等。分析产出（每人快照、表格类结果、碰撞结果、路径计数）不放在这里。
 * 本类只依赖 model 包内类型，不反向依赖 analysis / risk。
 * <p>
 * 访问器保持 synchronized：{@code AnalysisResultStore} 门面与多源集成服务共用同一份输入数据，
 * 多源写入发生在后台线程，界面读取发生在 EDT。
 */
public class CaseData {

    private List<List<String>> originalData;
    private List<List<String>> deduplicatedData;
    private List<String> headers;
    /** 去重后的强类型交易列表（由 DataPreprocessingPipeline 转换，与 deduplicatedData 并行存在） */
    private List<TransactionRecord> deduplicatedTransactions;

    private Set<String> uniqueNames;
    private List<String> selectedNames;

    private String targetPerson;
    private String analysisTime;

    /** 原始口径总交易额（两处语义保持原样：不随人还原） */
    private BigDecimal originalTotalTransactionAmount = BigDecimal.ZERO;


    private List<RelationshipInfo> multiSourceRelationships = new ArrayList<>();  // 多源数据关系（同车违章等）
    private List<PersonInfo> allPersons = new ArrayList<>();  // 全量目标人员（多源数据汇总）
    private Map<String, List<CounterpartyRelation>> counterpartyRelations = new LinkedHashMap<>();  // 每个人的关联人（交易对方）
    private List<PropertyRecord> propertyRecords = new ArrayList<>();  // 房产记录
    private List<VehicleRecord> vehicleRecords = new ArrayList<>();    // 车辆记录
    private List<TaxIncomeRecord> taxIncomeRecords = new ArrayList<>(); // 个税收入记录
    private Map<String, CompanyRegistration> companyRegistrationMap = new LinkedHashMap<>(); // 企业登记信息
    private Map<String, List<CompanyAffiliation>> affiliationByPerson = new LinkedHashMap<>(); // 按人分组的任职/关联企业
    private Map<String, List<CompanyAffiliation>> affiliationByCompany = new LinkedHashMap<>(); // 按企业分组的任职关系
    private List<CompanyAffiliation> parsedAffiliations = new ArrayList<>(); // 解析出的任职关系
    private Map<String, List<CompanyAffiliation>> shareholderByCompany = new LinkedHashMap<>(); // 按企业分组的股东关系
    private List<CompanyAffiliation> parsedCompanyShareholders = new ArrayList<>(); // 解析出的企业股东关系
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap = new LinkedHashMap<>();  // 银行账户信息（按姓名分组）
    private Map<DataSourceKey, DataSourceStatus> dataSourceStatusMap = new LinkedHashMap<>();  // 各多源数据源采集状态（已采集/未采集/解析失败）

    public synchronized void clear() {
        originalData = null;
        deduplicatedData = null;
        deduplicatedTransactions = null;
        headers = null;
        uniqueNames = null;
        selectedNames = null;
        targetPerson = null;
        analysisTime = null;
        originalTotalTransactionAmount = BigDecimal.ZERO;
        multiSourceRelationships.clear();
        allPersons.clear();
        counterpartyRelations.clear();
        propertyRecords.clear();
        vehicleRecords.clear();
        taxIncomeRecords.clear();
        companyRegistrationMap.clear();
        affiliationByPerson.clear();
        affiliationByCompany.clear();
        parsedAffiliations.clear();
        shareholderByCompany.clear();
        parsedCompanyShareholders.clear();
        bankAccountInfoMap.clear();
        dataSourceStatusMap.clear();
    }

    public synchronized List<List<String>> getOriginalData() {
        return originalData;
    }

    public synchronized void setOriginalData(List<List<String>> originalData) {
        this.originalData = originalData;
    }

    public synchronized List<List<String>> getDeduplicatedData() {
        return deduplicatedData;
    }

    public synchronized void setDeduplicatedData(List<List<String>> deduplicatedData) {
        this.deduplicatedData = deduplicatedData;
    }

    public synchronized List<TransactionRecord> getDeduplicatedTransactions() {
        return deduplicatedTransactions;
    }

    public synchronized void setDeduplicatedTransactions(List<TransactionRecord> deduplicatedTransactions) {
        this.deduplicatedTransactions = deduplicatedTransactions;
    }

    public synchronized List<String> getHeaders() {
        return headers;
    }

    public synchronized void setHeaders(List<String> headers) {
        this.headers = headers;
    }

    public synchronized Set<String> getUniqueNames() {
        return uniqueNames;
    }

    public synchronized void setUniqueNames(Set<String> uniqueNames) {
        this.uniqueNames = uniqueNames;
    }

    public synchronized List<String> getSelectedNames() {
        return selectedNames;
    }

    public synchronized void setSelectedNames(List<String> selectedNames) {
        this.selectedNames = selectedNames;
    }

    public synchronized String getTargetPerson() {
        return targetPerson;
    }

    public synchronized void setTargetPerson(String targetPerson) {
        this.targetPerson = targetPerson;
    }

    public synchronized String getAnalysisTime() {
        return analysisTime;
    }

    public synchronized void setAnalysisTime(String analysisTime) {
        this.analysisTime = analysisTime;
    }

    public synchronized BigDecimal getOriginalTotalTransactionAmount() {
        return originalTotalTransactionAmount;
    }

    public synchronized void setOriginalTotalTransactionAmount(BigDecimal originalTotalTransactionAmount) {
        this.originalTotalTransactionAmount = originalTotalTransactionAmount;
    }



    public synchronized List<RelationshipInfo> getMultiSourceRelationships() {
        return multiSourceRelationships;
    }

    public synchronized void setMultiSourceRelationships(List<RelationshipInfo> multiSourceRelationships) {
        this.multiSourceRelationships = multiSourceRelationships;
    }

    public synchronized List<PersonInfo> getAllPersons() {
        return allPersons;
    }

    public synchronized void setAllPersons(List<PersonInfo> allPersons) {
        this.allPersons = allPersons;
    }

    public synchronized Map<String, List<CounterpartyRelation>> getCounterpartyRelations() {
        return counterpartyRelations;
    }

    public synchronized void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> counterpartyRelations) {
        this.counterpartyRelations = counterpartyRelations;
    }

    public synchronized List<PropertyRecord> getPropertyRecords() {
        return propertyRecords;
    }

    public synchronized void setPropertyRecords(List<PropertyRecord> propertyRecords) {
        this.propertyRecords = propertyRecords;
    }

    /**
     * 按「权利人 + 单元」去重后的房产记录（同一单元被房地产权/预告登记重复记录时只保留一条，
     * 优先保留房地产权记录）。返回的是新列表，不影响原始记录数。
     */
    public synchronized List<PropertyRecord> getUniquePropertyRecords() {
        Map<String, PropertyRecord> unique = new LinkedHashMap<>();
        for (PropertyRecord p : propertyRecords) {
            String key = p.dedupKey();
            PropertyRecord existing = unique.get(key);
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                unique.put(key, p);
            }
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * 某权利人名下的房产套数（按单元去重，不是记录条数）。
     */
    public synchronized int getPropertyUnitCount(String ownerName) {
        if (ownerName == null || ownerName.trim().isEmpty()) return 0;
        String owner = ownerName.replaceAll("\\s+", "").trim();
        Set<String> units = new HashSet<>();
        for (PropertyRecord p : propertyRecords) {
            if (p != null && owner.equals(p.ownerKey())) {
                units.add(p.unitKey());
            }
        }
        return units.size();
    }

    public synchronized BigDecimal getRegisteredAssetValue(String ownerName) {
        if (ownerName == null || ownerName.trim().isEmpty()) return BigDecimal.ZERO;
        String owner = ownerName.replaceAll("\\s+", "").trim();
        Map<String, PropertyRecord> units = new LinkedHashMap<>();
        for (PropertyRecord p : propertyRecords) {
            if (p == null || !owner.equals(p.ownerKey())) continue;
            PropertyRecord existing = units.get(p.unitKey());
            if (existing == null
                    || ("预告登记".equals(existing.getSheetType()) && "房地产权".equals(p.getSheetType()))) {
                units.put(p.unitKey(), p);
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (PropertyRecord p : units.values()) {
            if (p.getTransactionAmount() != null) total = total.add(p.getTransactionAmount());
        }
        return total;
    }

    public synchronized int getVehicleUnitCount(String ownerName) {
        if (ownerName == null || ownerName.trim().isEmpty()) return 0;
        String owner = ownerName.replaceAll("\\s+", "").trim();
        Set<String> units = new HashSet<>();
        for (VehicleRecord v : vehicleRecords) {
            if (v != null && owner.equals(v.ownerKey())) units.add(v.unitKey());
        }
        return units.size();
    }

    public synchronized boolean isVehicleDedupComplete(String ownerName) {
        if (ownerName == null || ownerName.trim().isEmpty()) return false;
        String owner = ownerName.replaceAll("\\s+", "").trim();
        for (VehicleRecord v : vehicleRecords) {
            if (v != null && owner.equals(v.ownerKey()) && !v.hasDedupKey()) return false;
        }
        return true;
    }

    /** 全案去重后的房产单元数（跨所有权利人） */
    public synchronized int getUniquePropertyUnitCount() {
        Set<String> units = new HashSet<>();
        for (PropertyRecord p : propertyRecords) {
            units.add(p.dedupKey());
        }
        return units.size();
    }

    public synchronized List<VehicleRecord> getVehicleRecords() {
        return vehicleRecords;
    }

    public synchronized void setVehicleRecords(List<VehicleRecord> vehicleRecords) {
        this.vehicleRecords = vehicleRecords;
    }

    public synchronized List<TaxIncomeRecord> getTaxIncomeRecords() {
        return taxIncomeRecords;
    }

    public synchronized void setTaxIncomeRecords(List<TaxIncomeRecord> taxIncomeRecords) {
        this.taxIncomeRecords = taxIncomeRecords != null ? taxIncomeRecords : new ArrayList<>();
    }

    public synchronized Map<String, CompanyRegistration> getCompanyRegistrationMap() {
        return companyRegistrationMap;
    }

    public synchronized void setCompanyRegistrationMap(Map<String, CompanyRegistration> companyRegistrationMap) {
        this.companyRegistrationMap = companyRegistrationMap != null ? companyRegistrationMap : new LinkedHashMap<>();
    }

    public synchronized Map<String, List<CompanyAffiliation>> getAffiliationByPerson() {
        return affiliationByPerson;
    }

    public synchronized void setAffiliationByPerson(Map<String, List<CompanyAffiliation>> affiliationByPerson) {
        this.affiliationByPerson = affiliationByPerson != null ? affiliationByPerson : new LinkedHashMap<>();
    }

    public synchronized Map<String, List<CompanyAffiliation>> getAffiliationByCompany() {
        return affiliationByCompany;
    }

    public synchronized void setAffiliationByCompany(Map<String, List<CompanyAffiliation>> affiliationByCompany) {
        this.affiliationByCompany = affiliationByCompany != null ? affiliationByCompany : new LinkedHashMap<>();
    }

    public synchronized List<CompanyAffiliation> getParsedAffiliations() {
        return parsedAffiliations;
    }

    public synchronized void setParsedAffiliations(List<CompanyAffiliation> parsedAffiliations) {
        this.parsedAffiliations = parsedAffiliations != null ? parsedAffiliations : new ArrayList<>();
    }

    public synchronized Map<String, List<CompanyAffiliation>> getShareholderByCompany() {
        return shareholderByCompany;
    }

    public synchronized void setShareholderByCompany(Map<String, List<CompanyAffiliation>> shareholderByCompany) {
        this.shareholderByCompany = shareholderByCompany != null ? shareholderByCompany : new LinkedHashMap<>();
    }

    public synchronized List<CompanyAffiliation> getParsedCompanyShareholders() {
        return parsedCompanyShareholders;
    }

    public synchronized void setParsedCompanyShareholders(List<CompanyAffiliation> parsedCompanyShareholders) {
        this.parsedCompanyShareholders = parsedCompanyShareholders != null ? parsedCompanyShareholders : new ArrayList<>();
    }

    public synchronized Map<String, List<BankAccountInfo>> getBankAccountInfoMap() {
        return bankAccountInfoMap;
    }

    public synchronized void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        this.bankAccountInfoMap = bankAccountInfoMap;
    }

    public synchronized Map<DataSourceKey, DataSourceStatus> getDataSourceStatusMap() {
        return dataSourceStatusMap;
    }

    public synchronized void setDataSourceStatusMap(Map<DataSourceKey, DataSourceStatus> dataSourceStatusMap) {
        this.dataSourceStatusMap = dataSourceStatusMap != null ? dataSourceStatusMap : new LinkedHashMap<>();
    }

    /** 取指定数据源的采集状态；从未记录时返回 null（调用方应视为未采集） */
    public synchronized DataSourceStatus getDataSourceStatus(DataSourceKey key) {
        return dataSourceStatusMap.get(key);
    }
}
