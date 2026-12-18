package com.bankflow.analysis.result;

import com.bankflow.analysis.AnomalyDetector.AnomalyTransaction;
import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.CaseData;
import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.IncomeExpenseResult;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.TaxIncomeRecord;
import com.bankflow.model.TransactionRecord;
import com.bankflow.analysis.AddressAnalyzer.AddressCollisionResult;
import com.bankflow.analysis.AddressAnalyzer.AddressInconsistency;
import com.bankflow.model.VehicleRecord;
import com.bankflow.util.DataFilterUtil;
import com.bankflow.util.EntityClassifier;
import com.bankflow.risk.concern.ConcernMetrics;
import com.bankflow.risk.concern.ConcernResult;

import java.math.BigDecimal;
import java.util.*;

/**
 * 分析结果集中存储（门面）
 * <p>
 * 数据按来源拆分到两个容器，本类只做委托，对外 getter/setter 签名保持不变：
 * <ul>
 *   <li>{@link CaseData}（model 包）：案件输入 —— 流水原始/去重数据、目标人员、多源采集记录与采集状态；
 *       多源集成服务通过它作为显式 sink 写入。</li>
 *   <li>{@link GlobalAnalysisResults}：分析产出 —— 单人只读快照与当前主体、表格类结果、集中度、
 *       碰撞结果、路径计数。</li>
 * </ul>
 * 各 UI 页签仍通过本门面读取数据，不需要感知内部拆分。
 */
public class AnalysisResultStore {

    /** 案件输入（model 包，不反向依赖 analysis/risk） */
    private final CaseData caseData = new CaseData();

    /** 分析产出（跨人员/案件级） */
    private final GlobalAnalysisResults globalResults = new GlobalAnalysisResults();


    // ======== 内部容器访问 ========

    /** 案件输入容器（多源集成服务作为显式 sink 直接写入） */
    public CaseData getCaseData() {
        return caseData;
    }

    /** 分析产出容器（按人快照、表格类结果、碰撞结果、路径计数） */
    public GlobalAnalysisResults getGlobalResults() {
        return globalResults;
    }

    public synchronized void clear() {
        caseData.clear();
        globalResults.clear();
    }
    
    public synchronized List<List<String>> getOriginalData() {
        return caseData.getOriginalData();
    }
    
    public synchronized void setOriginalData(List<List<String>> originalData) {
        caseData.setOriginalData(originalData);
    }
    
    public synchronized List<List<String>> getDeduplicatedData() {
        return caseData.getDeduplicatedData();
    }
    
    public synchronized void setDeduplicatedData(List<List<String>> deduplicatedData) {
        caseData.setDeduplicatedData(deduplicatedData);
    }

    public synchronized List<TransactionRecord> getDeduplicatedTransactions() {
        return caseData.getDeduplicatedTransactions();
    }

    public synchronized void setDeduplicatedTransactions(List<TransactionRecord> deduplicatedTransactions) {
        caseData.setDeduplicatedTransactions(deduplicatedTransactions);
        globalResults.invalidateSubjectTransactionIndex();
    }

    /** 在分析后台预建主体索引，避免首次切换人员在界面线程扫描全量流水。 */
    public synchronized void prebuildSubjectTransactionIndex() {
        if (caseData.getDeduplicatedTransactions() != null) {
            getSubjectTransactionIndex();
        }
    }
    
    public synchronized List<String> getHeaders() {
        return caseData.getHeaders();
    }
    
    public synchronized void setHeaders(List<String> headers) {
        caseData.setHeaders(headers);
    }
    
    public synchronized Set<String> getUniqueNames() {
        return caseData.getUniqueNames();
    }
    
    public synchronized void setUniqueNames(Set<String> uniqueNames) {
        caseData.setUniqueNames(uniqueNames);
    }
    
    public synchronized List<String> getSelectedNames() {
        return caseData.getSelectedNames();
    }
    
    public synchronized void setSelectedNames(List<String> selectedNames) {
        caseData.setSelectedNames(selectedNames);
    }
    
    public synchronized String getTargetPerson() {
        return caseData.getTargetPerson();
    }
    
    public synchronized void setTargetPerson(String targetPerson) {
        caseData.setTargetPerson(targetPerson);
    }

    /** 当前主体快照（可能为 null：尚未加载任何主体） */
    private com.bankflow.analysis.result.PersonAnalysis snap() {
        return globalResults.getCurrentSnapshot();
    }
    
    
    public synchronized void setAnalysisTime(String analysisTime) {
        caseData.setAnalysisTime(analysisTime);
    }
    
    public synchronized BigDecimal getTotalIncome() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getTotalIncome() == null ? BigDecimal.ZERO : s.getTotalIncome();
    }
    
    public synchronized BigDecimal getTotalExpense() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getTotalExpense() == null ? BigDecimal.ZERO : s.getTotalExpense();
    }
    
    public synchronized BigDecimal getTotalTransactionAmount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getTotalTransactionAmount() == null ? BigDecimal.ZERO : s.getTotalTransactionAmount();
    }
    
    public synchronized int getTotalTransactionCount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0 : s.getTotalTransactionCount();
    }
    
    public synchronized BigDecimal getOriginalTotalTransactionAmount() {
        return caseData.getOriginalTotalTransactionAmount();
    }
    
    public synchronized void setOriginalTotalTransactionAmount(BigDecimal originalTotalTransactionAmount) {
        caseData.setOriginalTotalTransactionAmount(originalTotalTransactionAmount);
    }
    
    public synchronized int getOriginalTotalTransactionCount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0 : s.getOriginalTotalTransactionCount();
    }
    
    public synchronized Map<String, BigDecimal> getExpenseMap() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getExpenseMap() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(s.getExpenseMap());
    }
    
    public synchronized Map<String, IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getIncomeStatsMap() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(s.getIncomeStatsMap());
    }
    
    public synchronized Map<String, IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getExpenseStatsMap() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(s.getExpenseStatsMap());
    }
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    public synchronized void setAccountProfileCombinedSheet(List<List<String>> accountProfileCombinedSheet) {
        globalResults.setAccountProfileCombinedSheet(accountProfileCombinedSheet);
    }

    public synchronized List<Map<String, Object>> getAccountProfileDataList() {
        return globalResults.getAccountProfileDataList();
    }
    
    
    
    
    
    public synchronized List<FundPath> getFundPaths() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getFundPaths() == null ? new ArrayList<>() : new ArrayList<>(s.getFundPaths());
    }
    
    public synchronized List<Relationship> getRelationships() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getRelationships() == null
                ? new ArrayList<>() : new ArrayList<>(s.getRelationships());
    }

    public synchronized com.bankflow.analysis.TransactionCategoryAnalyzer.Summary getCategorySummary() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getCategorySummary();
    }

    public synchronized List<RelationshipInfo> getMultiSourceRelationships() {
        return caseData.getMultiSourceRelationships();
    }
    
    public synchronized void setMultiSourceRelationships(List<RelationshipInfo> multiSourceRelationships) {
        caseData.setMultiSourceRelationships(multiSourceRelationships);
    }
    
    public synchronized List<PersonInfo> getAllPersons() {
        return caseData.getAllPersons();
    }
    
    public synchronized void setAllPersons(List<PersonInfo> allPersons) {
        caseData.setAllPersons(allPersons);
    }
    
    public synchronized Map<String, List<CounterpartyRelation>> getCounterpartyRelations() {
        return caseData.getCounterpartyRelations();
    }
    
    public synchronized void setCounterpartyRelations(Map<String, List<CounterpartyRelation>> counterpartyRelations) {
        caseData.setCounterpartyRelations(counterpartyRelations);
    }
    
    public synchronized CollisionResult getCollisionResult() {
        return globalResults.getCollisionResult();
    }
    
    public synchronized void setCollisionResult(CollisionResult collisionResult) {
        globalResults.setCollisionResult(collisionResult);
    }
    
    public synchronized List<PropertyRecord> getPropertyRecords() {
        return caseData.getPropertyRecords();
    }
    
    public synchronized void setPropertyRecords(List<PropertyRecord> propertyRecords) {
        caseData.setPropertyRecords(propertyRecords);
    }

    /**
     * 按「权利人 + 单元」去重后的房产记录（同一单元被房地产权/预告登记重复记录时只保留一条，
     * 优先保留房地产权记录）。返回的是新列表，不影响原始记录数。
     */

    /**
     * 某权利人名下的房产套数（按单元去重，不是记录条数）。
     */
    public synchronized int getPropertyUnitCount(String ownerName) {
        return caseData.getPropertyUnitCount(ownerName);
    }

    public synchronized BigDecimal getRegisteredAssetValue(String ownerName) {
        return caseData.getRegisteredAssetValue(ownerName);
    }

    public synchronized int getVehicleUnitCount(String ownerName) {
        return caseData.getVehicleUnitCount(ownerName);
    }

    public synchronized boolean isVehicleDedupComplete(String ownerName) {
        return caseData.isVehicleDedupComplete(ownerName);
    }

    /** 全案去重后的房产单元数（跨所有权利人） */
    public synchronized int getUniquePropertyUnitCount() {
        return caseData.getUniquePropertyUnitCount();
    }
    
    public synchronized List<VehicleRecord> getVehicleRecords() {
        return caseData.getVehicleRecords();
    }
    
    public synchronized void setVehicleRecords(List<VehicleRecord> vehicleRecords) {
        caseData.setVehicleRecords(vehicleRecords);
    }
    
    public synchronized List<TaxIncomeRecord> getTaxIncomeRecords() {
        return caseData.getTaxIncomeRecords();
    }
    
    public synchronized void setTaxIncomeRecords(List<TaxIncomeRecord> taxIncomeRecords) {
        caseData.setTaxIncomeRecords(taxIncomeRecords);
    }
    
    public synchronized Map<String, CompanyRegistration> getCompanyRegistrationMap() {
        return caseData.getCompanyRegistrationMap();
    }
    
    public synchronized void setCompanyRegistrationMap(Map<String, CompanyRegistration> companyRegistrationMap) {
        caseData.setCompanyRegistrationMap(companyRegistrationMap);
    }

    /** 当前主体的本方流水：按主体姓名走 nameClean 索引过滤（与切换主体时口径一致） */
    public synchronized List<TransactionRecord> getSubjectTransactions() {
        return filterTransactionsBySubject(caseData.getTargetPerson());
    }
    

    public synchronized void setCurrentSubjectOrganization(boolean currentSubjectOrganization) {
        globalResults.setCurrentSubjectOrganizationOverride(currentSubjectOrganization);
    }
    
    public synchronized Map<String, List<CompanyAffiliation>> getAffiliationByPerson() {
        return caseData.getAffiliationByPerson();
    }
    
    public synchronized void setAffiliationByPerson(Map<String, List<CompanyAffiliation>> affiliationByPerson) {
        caseData.setAffiliationByPerson(affiliationByPerson);
    }
    
    public synchronized Map<String, List<CompanyAffiliation>> getAffiliationByCompany() {
        return caseData.getAffiliationByCompany();
    }
    
    public synchronized void setAffiliationByCompany(Map<String, List<CompanyAffiliation>> affiliationByCompany) {
        caseData.setAffiliationByCompany(affiliationByCompany);
    }
    
    public synchronized List<CompanyAffiliation> getParsedAffiliations() {
        return caseData.getParsedAffiliations();
    }
    
    public synchronized void setParsedAffiliations(List<CompanyAffiliation> parsedAffiliations) {
        caseData.setParsedAffiliations(parsedAffiliations);
    }
    
    public synchronized Map<String, List<CompanyAffiliation>> getShareholderByCompany() {
        return caseData.getShareholderByCompany();
    }
    
    public synchronized void setShareholderByCompany(Map<String, List<CompanyAffiliation>> shareholderByCompany) {
        caseData.setShareholderByCompany(shareholderByCompany);
    }
    
    public synchronized List<CompanyAffiliation> getParsedCompanyShareholders() {
        return caseData.getParsedCompanyShareholders();
    }
    
    public synchronized void setParsedCompanyShareholders(List<CompanyAffiliation> parsedCompanyShareholders) {
        caseData.setParsedCompanyShareholders(parsedCompanyShareholders);
    }

    public synchronized List<AddressCollisionResult> getAddressCollisions() {
        return globalResults.getAddressCollisions();
    }

    public synchronized void setAddressCollisions(List<AddressCollisionResult> addressCollisions) {
        globalResults.setAddressCollisions(addressCollisions);
    }


    public synchronized List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> getPlateCollisions() {
        return globalResults.getPlateCollisions();
    }

    public synchronized void setPlateCollisions(
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> plateCollisions) {
        globalResults.setPlateCollisions(plateCollisions);
    }

    public synchronized List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> getPlateEntries() {
        return globalResults.getPlateEntries();
    }

    public synchronized void setPlateEntries(
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> plateEntries) {
        globalResults.setPlateEntries(plateEntries);
    }

    public synchronized void setAddressInconsistencies(List<AddressInconsistency> addressInconsistencies) {
        globalResults.setAddressInconsistencies(addressInconsistencies);
    }

    public synchronized Map<String, List<BankAccountInfo>> getBankAccountInfoMap() {
        return caseData.getBankAccountInfoMap();
    }

    public synchronized void setBankAccountInfoMap(Map<String, List<BankAccountInfo>> bankAccountInfoMap) {
        caseData.setBankAccountInfoMap(bankAccountInfoMap);
    }

    public synchronized Map<DataSourceKey, DataSourceStatus> getDataSourceStatusMap() {
        return caseData.getDataSourceStatusMap();
    }

    public synchronized void setDataSourceStatusMap(Map<DataSourceKey, DataSourceStatus> dataSourceStatusMap) {
        caseData.setDataSourceStatusMap(dataSourceStatusMap);
    }

    /** 取指定数据源的采集状态；从未记录时返回 null（调用方应视为未采集） */
    
    public synchronized List<AnomalyTransaction> getAnomalyTransactions() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getAnomalyTransactions() == null
                ? new ArrayList<>() : new ArrayList<>(s.getAnomalyTransactions());
    }
    
    public synchronized Map<String, Integer> getAnomalyTypeCountMap() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getAnomalyTypeCountMap() == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(s.getAnomalyTypeCountMap());
    }
    
    public synchronized com.bankflow.analysis.IncomeGapAnalyzer.Result getIncomeGapResult() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getIncomeGapResult();
    }

    /** 收支缺口（当前主体） */
    /** 保险支出（全期毛额） */

    /** 保险流入（全期毛额：理赔/退保到账） */

    /** 保险净投入 = 保险支出 − 保险流入 */
    
    
    public synchronized void setHighRiskPathCount(int highRiskPathCount) {
        globalResults.setHighRiskPathCount(highRiskPathCount);
    }
    
    
    public synchronized void setCriticalRiskPathCount(int criticalRiskPathCount) {
        globalResults.setCriticalRiskPathCount(criticalRiskPathCount);
    }
    
    
    public synchronized void setTotalPathCount(int totalPathCount) {
        globalResults.setTotalPathCount(totalPathCount);
    }
    
    public synchronized int getCircularPathCount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0 : s.getCircularPathCount();
    }
    
    public synchronized int getHighRiskTransactionCount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0 : s.getHighRiskTransactionCount();
    }
    
    public synchronized int getLargeAmountCount() {
        return getAnomalyTypeCountMap().getOrDefault("大额交易", 0);
    }
    
    
    
    
    
    public synchronized BigDecimal getLargeAmountTotal() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getLargeAmountTotal() == null ? BigDecimal.ZERO : s.getLargeAmountTotal();
    }
    
    public synchronized BigDecimal getCashAnomalyTotal() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getCashAnomalyTotal() == null ? BigDecimal.ZERO : s.getCashAnomalyTotal();
    }
    
    public synchronized BigDecimal getWithdrawAnomalyTotal() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getWithdrawAnomalyTotal() == null ? BigDecimal.ZERO : s.getWithdrawAnomalyTotal();
    }
    
    public synchronized int getRelatedAccountCount() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0 : s.getRelatedAccountCount();
    }
    
    public synchronized double getConcentrationRate() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0.0 : s.getConcentrationRate();
    }

    public synchronized double getTop1CounterpartyRate() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? 0.0 : s.getTop1CounterpartyRate();
    }

    public synchronized boolean isAnomalyAnalysisComplete() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s != null && s.isAnomalyAnalysisSucceeded();
    }
    public synchronized boolean isAnomalyAnalysisSucceeded() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s != null && s.isAnomalyAnalysisSucceeded();
    }
    public synchronized List<com.bankflow.model.BurstPeriod> getBurstPeriods() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null || s.getBurstPeriods() == null ? null : new ArrayList<>(s.getBurstPeriods());
    }
    public synchronized com.bankflow.analysis.AccountProfileService.SubjectConcentration getSubjectConcentration() {
        return globalResults.getSubjectConcentration();
    }
    public synchronized void setSubjectConcentration(
            com.bankflow.analysis.AccountProfileService.SubjectConcentration concentration) {
        globalResults.setSubjectConcentration(concentration);
    }

    public synchronized ConcernMetrics getConcernMetrics() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getConcernMetrics();
    }

    public synchronized ConcernResult getConcernResult() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        ConcernResult result = s == null ? null : s.getConcernResult();
        // 版本校验：规则集/指标口径与当前不一致时，旧关注点不可复用，界面展示“未评估”
        if (result != null && !isConcernVersionCurrent(result)) {
            return null;
        }
        return result;
    }

    public synchronized String getAnalysisRunId() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getAnalysisRunId();
    }

    public synchronized String getRulesetVersion() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getRulesetVersion();
    }

    public synchronized String getMetricSchemaVersion() {
        com.bankflow.analysis.result.PersonAnalysis s = snap();
        return s == null ? null : s.getMetricSchemaVersion();
    }
    
    /** 按人只读快照（S4 起为唯一读源） */
    public synchronized Map<String, com.bankflow.analysis.result.PersonAnalysis> getPersonSnapshots() {
        return globalResults.getPersonSnapshots();
    }

    public synchronized void setPersonSnapshots(
            Map<String, com.bankflow.analysis.result.PersonAnalysis> personSnapshots) {
        globalResults.setPersonSnapshots(personSnapshots);
    }

    /** 替换某个人的快照（手工分类刷新后按人更新，当前主体同步生效） */
    public synchronized void putPersonSnapshot(String personName,
                                               com.bankflow.analysis.result.PersonAnalysis snapshot) {
        if (personName == null || snapshot == null) return;
        globalResults.getPersonSnapshots().put(personName, snapshot);
        if (personName.equals(caseData.getTargetPerson())) {
            globalResults.setCurrentSnapshot(snapshot);
        }
    }
    
    /**
     * 关注点版本校验：结果携带的规则集版本与指标口径版本必须与当前代码一致。
     * 不一致说明口径已变更，旧结果不能继续展示。
     */
    private static boolean isConcernVersionCurrent(ConcernResult result) {
        ConcernMetrics canonical = new ConcernMetrics();
        return Objects.equals(result.getRulesetVersion(), canonical.rulesetVersion)
                && Objects.equals(result.getMetricSchemaVersion(), canonical.metricSchemaVersion);
    }

    /**
     * 加载指定人员的分析结果到当前store：只切换快照引用，其余口径全部由快照派生
     */
    public synchronized void loadPersonAnalysis(String personName) {
        com.bankflow.analysis.result.PersonAnalysis pa = globalResults.getPersonSnapshots().get(personName);
        if (pa == null) return;
        caseData.setTargetPerson(personName);
        globalResults.setCurrentSnapshot(pa);
        // 切人后主体类型重新按姓名判定，UI 上一名的右键纠正不延续
        globalResults.setCurrentSubjectOrganizationOverride(null);
    }
    
    /**
     * 按主体姓名过滤本方流水：走 nameClean 索引，避免每次全量扫描
     */
    private List<TransactionRecord> filterTransactionsBySubject(String personName) {
        List<TransactionRecord> transactions = caseData.getDeduplicatedTransactions();
        if (transactions == null || transactions.isEmpty() || personName == null) {
            return new ArrayList<>();
        }
        // 统一姓名口径（去半角/全角空格、零宽字符），与 DataFilterUtil 保持一致
        String target = DataFilterUtil.normalizePersonName(personName);
        List<TransactionRecord> indexed = getSubjectTransactionIndex().get(target);
        return indexed != null ? new ArrayList<>(indexed) : new ArrayList<>();
    }
    
    /**
     * 懒构建 nameClean → 流水 的索引，数据源变化时自动重建
     */
    private Map<String, List<TransactionRecord>> getSubjectTransactionIndex() {
        List<TransactionRecord> transactions = caseData.getDeduplicatedTransactions();
        int rows = transactions == null ? 0 : transactions.size();
        Map<String, List<TransactionRecord>> index = globalResults.getSubjectTransactionIndex();
        if (index != null && globalResults.getSubjectIndexSource() == transactions) {
            com.bankflow.util.TimingLogger.record("click.index.subject", 0,
                    "hit=true rows=" + rows + " keys=" + index.size());
            return index;
        }
        long t0 = System.nanoTime();
        index = new HashMap<>();
        // nameClean 已是清洗后的值，只需对去重后的原始 key 归一化一次，
        // 避免对每一行都跑一遍正则（结果与逐行调用 normalizePersonName 完全一致）
        Map<String, String> normalizedKeyCache = new HashMap<>();
        for (TransactionRecord r : transactions) {
            if (r.nameClean == null) continue;
            String key = normalizedKeyCache.computeIfAbsent(r.nameClean, DataFilterUtil::normalizePersonName);
            index.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        globalResults.setSubjectTransactionIndex(index);
        globalResults.setSubjectIndexSource(transactions);
        com.bankflow.util.TimingLogger.record("click.index.subject",
                (System.nanoTime() - t0) / 1_000_000,
                "hit=false rows=" + rows + " keys=" + index.size());
        return index;
    }
    
    public synchronized BigDecimal getNetFlow() {
        return getTotalIncome().subtract(getTotalExpense());
    }
    
    public synchronized int getTotalAnomalyCount() {
        return getAnomalyTypeCountMap().values().stream().mapToInt(Integer::intValue).sum();
    }
    
    
}
