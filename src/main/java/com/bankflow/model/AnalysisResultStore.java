package com.bankflow.model;

import com.bankflow.analysis.AnomalyDetector.AnomalyTransaction;
import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.analysis.FundFlowAnalyzer.FundPath;
import com.bankflow.analysis.RelationshipAnalyzer.Relationship;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.RelationshipInfo;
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
 * 分析结果集中存储
 * 保存全量分析过程中产生的各类结果数据，包括：
 * <ul>
 *   <li>原始数据与去重数据</li>
 *   <li>异常交易检测结果</li>
 *   <li>关联人关系网络</li>
 *   <li>资金流向追踪路径</li>
 *   <li>碰撞分析结果</li>
 *   <li>风险关注点结果</li>
 *   <li>多源数据（房产、车辆、快递等）</li>
 * </ul>
 * 各UI页签通过此类获取所需数据，实现数据共享与按需加载。
 */
public class AnalysisResultStore {

    private List<List<String>> originalData;
    private List<List<String>> deduplicatedData;
    private List<String> headers;
    /** 去重后的强类型交易列表（由 DataPreprocessingPipeline 转换，与 deduplicatedData 并行存在） */
    private List<TransactionRecord> deduplicatedTransactions;
    
    private Set<String> uniqueNames;
    private List<String> selectedNames;
    
    private String targetPerson;
    private String analysisTime;
    
    private BigDecimal totalIncome = BigDecimal.ZERO;
    private BigDecimal totalExpense = BigDecimal.ZERO;
    private BigDecimal totalTransactionAmount = BigDecimal.ZERO;
    private int totalTransactionCount = 0;
    
    private BigDecimal originalTotalTransactionAmount = BigDecimal.ZERO;
    private int originalTotalTransactionCount = 0;
    
    private Map<String, BigDecimal> expenseMap = new LinkedHashMap<>();
    private Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap = new LinkedHashMap<>();
    private Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap = new LinkedHashMap<>();
    private Map<String, BigDecimal> counterpartyAmountMap = new LinkedHashMap<>();
    
    private List<List<String>> fundFlowResult;
    private List<List<String>> relationshipResult;
    private List<List<String>> anomalyResult;
    private List<List<String>> incomeSourceSheet;
    private List<List<String>> expenseSheet;
    private List<List<String>> accountProfileSheet; // 账户画像分析Sheet（保留兼容）
    private Map<String, List<List<String>>> accountProfileMap = new LinkedHashMap<>(); // 按账户分组的画像数据（保留兼容）
    private List<List<String>> accountProfileCombinedSheet; // 整合的账户画像Sheet（新）
    private List<Map<String, Object>> accountProfileDataList; // 当前人员的账户画像数据列表
    private List<List<String>> timeDimensionSheet; // 时间维度分析Sheet
    private List<List<String>> incomeExpenseCombinedSheet; // 合并的收支分析Sheet
    
    private List<FundPath> fundPaths = new ArrayList<>();
    private List<Relationship> relationships = new ArrayList<>();
    /** 当前人员的交易类型大类汇总（分析层算好，界面只读） */
    private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary;
    private List<AnomalyTransaction> anomalyTransactions = new ArrayList<>();
    private boolean anomalyAnalysisComplete;
    /** 异常检测是否成功（失败时异常类关注点必须按 UNKNOWN 处理，不能当作空结果） */
    private boolean anomalyAnalysisSucceeded;
    /** 爆发期（分析阶段一次性计算并落库，关注点装配与规则层只读） */
    private List<com.bankflow.model.BurstPeriod> burstPeriods;
    private com.bankflow.analysis.AccountProfileService.SubjectConcentration subjectConcentration;
    private List<RelationshipInfo> multiSourceRelationships = new ArrayList<>();  // 多源数据关系（同车违章等）
    private List<PersonInfo> allPersons = new ArrayList<>();  // 全量目标人员（多源数据汇总）
    private Map<String, List<CounterpartyRelation>> counterpartyRelations = new LinkedHashMap<>();  // 每个人的关联人（交易对方）
    private CollisionResult collisionResult;  // 跨主体碰撞分析结果
    private List<PropertyRecord> propertyRecords = new ArrayList<>();  // 房产记录
    private List<VehicleRecord> vehicleRecords = new ArrayList<>();    // 车辆记录
    private List<TaxIncomeRecord> taxIncomeRecords = new ArrayList<>(); // 个税收入记录
    private Map<String, CompanyRegistration> companyRegistrationMap = new LinkedHashMap<>(); // 企业登记信息
    private List<TransactionRecord> subjectTransactions = new ArrayList<>(); // 当前主体的本方流水
    private Map<String, List<CompanyAffiliation>> affiliationByPerson = new LinkedHashMap<>(); // 按人分组的任职/关联企业
    private Map<String, List<CompanyAffiliation>> affiliationByCompany = new LinkedHashMap<>(); // 按企业分组的任职关系
    private List<CompanyAffiliation> parsedAffiliations = new ArrayList<>(); // 解析出的任职关系
    private Map<String, List<CompanyAffiliation>> shareholderByCompany = new LinkedHashMap<>(); // 按企业分组的股东关系
    private List<CompanyAffiliation> parsedCompanyShareholders = new ArrayList<>(); // 解析出的企业股东关系
    private boolean currentSubjectOrganization; // 当前主体是否为企业/组织
    private Map<String, List<TransactionRecord>> subjectTransactionIndex; // nameClean → 本方流水（懒构建索引）
    private List<TransactionRecord> subjectIndexSource; // 索引对应的数据源，用于判断是否需要重建
    private List<AddressCollisionResult> addressCollisions = new ArrayList<>();  // 地址碰撞结果
    private List<AddressInconsistency> addressInconsistencies = new ArrayList<>();  // 地址不一致提示
    private List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> plateCollisions = new ArrayList<>();  // 车牌碰撞结果
    private List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> plateEntries = new ArrayList<>();  // 车牌关联明细
    private Map<String, List<BankAccountInfo>> bankAccountInfoMap = new LinkedHashMap<>();  // 银行账户信息（按姓名分组）
    private Map<DataSourceKey, DataSourceStatus> dataSourceStatusMap = new LinkedHashMap<>();  // 各多源数据源采集状态（已采集/未采集/解析失败）
    
    private Map<String, Integer> anomalyTypeCountMap = new LinkedHashMap<>();
    
    private ConcernMetrics concernMetrics;
    private ConcernResult concernResult;
    private String analysisRunId;
    private String rulesetVersion;
    private String metricSchemaVersion;
    /** 收支缺口分析结果（关注规则只读，由分析流程统一计算一次后落入此处） */
    private com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGapResult;
    /** 保险支出（全期毛额，随收支缺口结果一并落库，界面只读） */
    private BigDecimal insuranceExpense = BigDecimal.ZERO;
    /** 保险流入（全期毛额：理赔/退保到账，随收支缺口结果一并落库） */
    private BigDecimal insuranceInflow = BigDecimal.ZERO;
    /** 保险净投入 = 保险支出 − 保险流入（分析层算好，界面不再现做减法） */
    private BigDecimal insuranceNet = BigDecimal.ZERO;
    
    private int highRiskPathCount = 0;
    private int criticalRiskPathCount = 0;
    private int totalPathCount = 0;
    private int circularPathCount = 0;
    
    private int highRiskTransactionCount = 0;
    private int largeAmountCount = 0;
    private int cashAnomalyCount = 0;
    private int splittingCount = 0;
    private int unusualTimeCount = 0;
    private int frequentCount = 0;
    
    private BigDecimal largeAmountTotal = BigDecimal.ZERO;
    private BigDecimal cashAnomalyTotal = BigDecimal.ZERO;
    private BigDecimal withdrawAnomalyTotal = BigDecimal.ZERO;
    
    private int relatedAccountCount = 0;
    private double concentrationRate = 0.0;
    /** 单一对手方最高占比（百分数 0-100），与 concentrationRate 同一主体口径 */
    private double top1CounterpartyRate = 0.0;
    
    // ======== 按人缓存的分析结果（用于点击切换） ========
    public static class PersonAnalysis {
        // 资金流向
        private List<List<String>> fundFlowResult;
        private List<FundPath> fundPaths;
        
        // 关联关系
        private List<List<String>> relationshipResult;
        private List<Relationship> relationships;
        /** 交易类型统计大类口径（分析层产出，界面只读） */
        private com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary;
        /** 本主体的本方流水（分析时已按完整姓名/别名过滤）：手工分类后就地刷新直接复用，避免再扫全量 */
        private List<TransactionRecord> subjectRecords;

        public List<TransactionRecord> getSubjectRecords() { return subjectRecords; }
        public void setSubjectRecords(List<TransactionRecord> subjectRecords) {
            this.subjectRecords = subjectRecords;
        }
        
        // 异常交易
        private List<List<String>> anomalyResult;
        private List<AnomalyTransaction> anomalyTransactions;
        /** 异常行号是否为全局行号（true=基于 TransactionRecord 检测，行号已是 deduplicatedData 全局索引） */
        private boolean anomalyIndicesGlobal = false;
        private Map<String, Integer> anomalyTypeCountMap;
        private int highRiskTransactionCount;
        private BigDecimal largeAmountTotal;
        private BigDecimal cashAnomalyTotal;
        private BigDecimal withdrawAnomalyTotal;
        
        // 收支分析
        private BigDecimal totalIncome;
        private BigDecimal totalExpense;
        private BigDecimal totalTransactionAmount;
        private int totalTransactionCount;
        private Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap;
        private Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap;
        
        // 风险关注点
        private ConcernMetrics concernMetrics;
        private ConcernResult concernResult;
        private String analysisRunId;
        private String rulesetVersion;
        private String metricSchemaVersion;
        private int originalTotalTransactionCount;
        private double top1CounterpartyRate;
        
        // 收支来源（用于概览图表）
        private Map<String, BigDecimal> expenseMap;
        
        // 账户画像
        private List<Map<String, Object>> accountProfileDataList;
        
        // 统计指标
        private int relatedAccountCount;
        private double concentrationRate;
        private int circularPathCount;

        /** 本人收支缺口结果（分析层唯一结果，随人员切换一并还原，界面/关注规则只读） */
        private com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGapResult;

        /** 异常检测是否成功（用于人员切换后判断异常类关注点数据是否可信） */
        private boolean anomalyAnalysisSucceeded;
        /** 爆发期（分析阶段算好，随人员切换还原，规则层只读） */
        private List<com.bankflow.model.BurstPeriod> burstPeriods;
        
        public PersonAnalysis() {
            this.anomalyTypeCountMap = new LinkedHashMap<>();
            this.incomeStatsMap = new LinkedHashMap<>();
            this.expenseStatsMap = new LinkedHashMap<>();
            this.accountProfileDataList = new ArrayList<>();
        }
        
        // Getters and Setters
        public List<List<String>> getFundFlowResult() { return fundFlowResult; }
        public void setFundFlowResult(List<List<String>> fundFlowResult) { this.fundFlowResult = fundFlowResult; }
        public List<FundPath> getFundPaths() { return fundPaths; }
        public void setFundPaths(List<FundPath> fundPaths) { this.fundPaths = fundPaths; }
        public List<List<String>> getRelationshipResult() { return relationshipResult; }
        public void setRelationshipResult(List<List<String>> relationshipResult) { this.relationshipResult = relationshipResult; }
        public List<Relationship> getRelationships() { return relationships; }
        public void setRelationships(List<Relationship> relationships) { this.relationships = relationships; }
        /** 交易类型统计（大类卡/对手方性质/未计入项），分析层算好随人员还原 */
        public com.bankflow.analysis.TransactionCategoryAnalyzer.Summary getCategorySummary() { return categorySummary; }
        public void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary v) { this.categorySummary = v; }
        public List<List<String>> getAnomalyResult() { return anomalyResult; }
        public void setAnomalyResult(List<List<String>> anomalyResult) { this.anomalyResult = anomalyResult; }
        public List<AnomalyTransaction> getAnomalyTransactions() { return anomalyTransactions; }
        public void setAnomalyTransactions(List<AnomalyTransaction> anomalyTransactions) { this.anomalyTransactions = anomalyTransactions; }
        public boolean isAnomalyIndicesGlobal() { return anomalyIndicesGlobal; }
        public void setAnomalyIndicesGlobal(boolean anomalyIndicesGlobal) { this.anomalyIndicesGlobal = anomalyIndicesGlobal; }
        public boolean isAnomalyAnalysisSucceeded() { return anomalyAnalysisSucceeded; }
        public void setAnomalyAnalysisSucceeded(boolean anomalyAnalysisSucceeded) { this.anomalyAnalysisSucceeded = anomalyAnalysisSucceeded; }
        public List<com.bankflow.model.BurstPeriod> getBurstPeriods() { return burstPeriods; }
        public void setBurstPeriods(List<com.bankflow.model.BurstPeriod> burstPeriods) {
            this.burstPeriods = burstPeriods == null ? null : new ArrayList<>(burstPeriods);
        }
        public Map<String, Integer> getAnomalyTypeCountMap() { return anomalyTypeCountMap; }
        public void setAnomalyTypeCountMap(Map<String, Integer> anomalyTypeCountMap) { this.anomalyTypeCountMap = anomalyTypeCountMap; }
        public int getHighRiskTransactionCount() { return highRiskTransactionCount; }
        public void setHighRiskTransactionCount(int highRiskTransactionCount) { this.highRiskTransactionCount = highRiskTransactionCount; }
        public BigDecimal getLargeAmountTotal() { return largeAmountTotal; }
        public void setLargeAmountTotal(BigDecimal largeAmountTotal) { this.largeAmountTotal = largeAmountTotal; }
        public BigDecimal getCashAnomalyTotal() { return cashAnomalyTotal; }
        public void setCashAnomalyTotal(BigDecimal cashAnomalyTotal) { this.cashAnomalyTotal = cashAnomalyTotal; }
        public BigDecimal getWithdrawAnomalyTotal() { return withdrawAnomalyTotal; }
        public void setWithdrawAnomalyTotal(BigDecimal withdrawAnomalyTotal) { this.withdrawAnomalyTotal = withdrawAnomalyTotal; }
        public BigDecimal getTotalIncome() { return totalIncome; }
        public void setTotalIncome(BigDecimal totalIncome) { this.totalIncome = totalIncome; }
        public BigDecimal getTotalExpense() { return totalExpense; }
        public void setTotalExpense(BigDecimal totalExpense) { this.totalExpense = totalExpense; }
        public BigDecimal getTotalTransactionAmount() { return totalTransactionAmount; }
        public void setTotalTransactionAmount(BigDecimal totalTransactionAmount) { this.totalTransactionAmount = totalTransactionAmount; }
        public int getTotalTransactionCount() { return totalTransactionCount; }
        public void setTotalTransactionCount(int totalTransactionCount) { this.totalTransactionCount = totalTransactionCount; }
        public Map<String, IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() { return incomeStatsMap; }
        public void setIncomeStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap) { this.incomeStatsMap = incomeStatsMap; }
        public Map<String, IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() { return expenseStatsMap; }
        public void setExpenseStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap) { this.expenseStatsMap = expenseStatsMap; }
        public ConcernMetrics getConcernMetrics() { return concernMetrics; }
        public void setConcernMetrics(ConcernMetrics concernMetrics) { this.concernMetrics = concernMetrics; }
        public ConcernResult getConcernResult() { return concernResult; }
        public void setConcernResult(ConcernResult concernResult) { this.concernResult = concernResult; }
        public String getAnalysisRunId() { return analysisRunId; }
        public void setAnalysisRunId(String analysisRunId) { this.analysisRunId = analysisRunId; }
        public String getRulesetVersion() { return rulesetVersion; }
        public void setRulesetVersion(String rulesetVersion) { this.rulesetVersion = rulesetVersion; }
        public String getMetricSchemaVersion() { return metricSchemaVersion; }
        public void setMetricSchemaVersion(String metricSchemaVersion) { this.metricSchemaVersion = metricSchemaVersion; }
        public int getOriginalTotalTransactionCount() { return originalTotalTransactionCount; }
        public void setOriginalTotalTransactionCount(int originalTotalTransactionCount) {
            this.originalTotalTransactionCount = originalTotalTransactionCount;
        }
        public double getTop1CounterpartyRate() { return top1CounterpartyRate; }
        public void setTop1CounterpartyRate(double top1CounterpartyRate) {
            this.top1CounterpartyRate = top1CounterpartyRate;
        }
        public Map<String, BigDecimal> getExpenseMap() { return expenseMap; }
        public void setExpenseMap(Map<String, BigDecimal> expenseMap) { this.expenseMap = expenseMap; }
        public List<Map<String, Object>> getAccountProfileDataList() { return accountProfileDataList; }
        public void setAccountProfileDataList(List<Map<String, Object>> accountProfileDataList) { this.accountProfileDataList = accountProfileDataList; }
        public int getRelatedAccountCount() { return relatedAccountCount; }
        public void setRelatedAccountCount(int relatedAccountCount) { this.relatedAccountCount = relatedAccountCount; }
        public double getConcentrationRate() { return concentrationRate; }
        public void setConcentrationRate(double concentrationRate) { this.concentrationRate = concentrationRate; }
        public int getCircularPathCount() { return circularPathCount; }
        public void setCircularPathCount(int circularPathCount) { this.circularPathCount = circularPathCount; }
        public com.bankflow.analysis.IncomeGapAnalyzer.Result getIncomeGapResult() { return incomeGapResult; }
        public void setIncomeGapResult(com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGapResult) {
            this.incomeGapResult = incomeGapResult;
        }
    }
    
    private Map<String, PersonAnalysis> personAnalysisMap = new LinkedHashMap<>();
    
    public synchronized void clear() {
        originalData = null;
        deduplicatedData = null;
        deduplicatedTransactions = null;
        headers = null;
        uniqueNames = null;
        selectedNames = null;
        targetPerson = null;
        analysisTime = null;
        totalIncome = BigDecimal.ZERO;
        totalExpense = BigDecimal.ZERO;
        incomeGapResult = null;
        insuranceExpense = BigDecimal.ZERO;
        insuranceInflow = BigDecimal.ZERO;
        insuranceNet = BigDecimal.ZERO;
        totalTransactionAmount = BigDecimal.ZERO;
        totalTransactionCount = 0;
        originalTotalTransactionAmount = BigDecimal.ZERO;
        originalTotalTransactionCount = 0;
        expenseMap.clear();
        incomeStatsMap.clear();
        expenseStatsMap.clear();
        counterpartyAmountMap.clear();
        fundFlowResult = null;
        relationshipResult = null;
        anomalyResult = null;
        categorySummary = null;
        dataSourceStatusMap.clear();
        incomeSourceSheet = null;
        expenseSheet = null;
        accountProfileSheet = null;
        accountProfileMap.clear();
        accountProfileCombinedSheet = null;
        accountProfileDataList = null;
        timeDimensionSheet = null;
        incomeExpenseCombinedSheet = null;
        fundPaths.clear();
        relationships.clear();
        anomalyTransactions.clear();
        anomalyAnalysisComplete = false;
        anomalyAnalysisSucceeded = false;
        burstPeriods = null;
        subjectConcentration = null;
        multiSourceRelationships.clear();
        allPersons.clear();
        counterpartyRelations.clear();
        collisionResult = null;
        anomalyTypeCountMap.clear();
        concernMetrics = null;
        concernResult = null;
        analysisRunId = null;
        rulesetVersion = null;
        metricSchemaVersion = null;
        highRiskPathCount = 0;
        criticalRiskPathCount = 0;
        totalPathCount = 0;
        circularPathCount = 0;
        highRiskTransactionCount = 0;
        largeAmountCount = 0;
        cashAnomalyCount = 0;
        splittingCount = 0;
        unusualTimeCount = 0;
        frequentCount = 0;
        largeAmountTotal = BigDecimal.ZERO;
        cashAnomalyTotal = BigDecimal.ZERO;
        withdrawAnomalyTotal = BigDecimal.ZERO;
        relatedAccountCount = 0;
        concentrationRate = 0.0;
        top1CounterpartyRate = 0.0;
        propertyRecords.clear();
        vehicleRecords.clear();
        taxIncomeRecords.clear();
        companyRegistrationMap.clear();
        subjectTransactions.clear();
        affiliationByPerson.clear();
        affiliationByCompany.clear();
        parsedAffiliations.clear();
        shareholderByCompany.clear();
        parsedCompanyShareholders.clear();
        currentSubjectOrganization = false;
        subjectTransactionIndex = null;
        subjectIndexSource = null;
        addressCollisions.clear();
        addressInconsistencies.clear();
        plateCollisions.clear();
        plateEntries.clear();
        bankAccountInfoMap.clear();
        personAnalysisMap.clear();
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
        this.subjectTransactionIndex = null;
        this.subjectIndexSource = null;
    }

    /** 在分析后台预建主体索引，避免首次切换人员在界面线程扫描全量流水。 */
    public synchronized void prebuildSubjectTransactionIndex() {
        if (deduplicatedTransactions != null) {
            getSubjectTransactionIndex();
        }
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

    /** 当前主体的本方流水：供风险评估生成结论、按主体统计房产套数 */
    public synchronized void setSubjectTransactions(List<TransactionRecord> subjectTransactions) {
        this.subjectTransactions = subjectTransactions != null ? subjectTransactions : new ArrayList<>();
    }
    
    public synchronized String getAnalysisTime() {
        return analysisTime;
    }
    
    public synchronized void setAnalysisTime(String analysisTime) {
        this.analysisTime = analysisTime;
    }
    
    public synchronized BigDecimal getTotalIncome() {
        return totalIncome;
    }
    
    public synchronized void setTotalIncome(BigDecimal totalIncome) {
        this.totalIncome = totalIncome;
    }
    
    public synchronized BigDecimal getTotalExpense() {
        return totalExpense;
    }
    
    public synchronized void setTotalExpense(BigDecimal totalExpense) {
        this.totalExpense = totalExpense;
    }
    
    public synchronized BigDecimal getTotalTransactionAmount() {
        return totalTransactionAmount;
    }
    
    public synchronized void setTotalTransactionAmount(BigDecimal totalTransactionAmount) {
        this.totalTransactionAmount = totalTransactionAmount;
    }
    
    public synchronized int getTotalTransactionCount() {
        return totalTransactionCount;
    }
    
    public synchronized void setTotalTransactionCount(int totalTransactionCount) {
        this.totalTransactionCount = totalTransactionCount;
    }
    
    public synchronized BigDecimal getOriginalTotalTransactionAmount() {
        return originalTotalTransactionAmount;
    }
    
    public synchronized void setOriginalTotalTransactionAmount(BigDecimal originalTotalTransactionAmount) {
        this.originalTotalTransactionAmount = originalTotalTransactionAmount;
    }
    
    public synchronized int getOriginalTotalTransactionCount() {
        return originalTotalTransactionCount;
    }
    
    public synchronized void setOriginalTotalTransactionCount(int originalTotalTransactionCount) {
        this.originalTotalTransactionCount = originalTotalTransactionCount;
    }
    
    public synchronized Map<String, BigDecimal> getExpenseMap() {
        return expenseMap;
    }
    
    public synchronized void setExpenseMap(Map<String, BigDecimal> expenseMap) {
        this.expenseMap = expenseMap;
    }
    
    public synchronized Map<String, IncomeExpenseResult.CounterpartyStats> getIncomeStatsMap() {
        return incomeStatsMap;
    }
    
    public synchronized void setIncomeStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> incomeStatsMap) {
        this.incomeStatsMap = incomeStatsMap;
    }
    
    public synchronized Map<String, IncomeExpenseResult.CounterpartyStats> getExpenseStatsMap() {
        return expenseStatsMap;
    }
    
    public synchronized void setExpenseStatsMap(Map<String, IncomeExpenseResult.CounterpartyStats> expenseStatsMap) {
        this.expenseStatsMap = expenseStatsMap;
    }
    
    public synchronized Map<String, BigDecimal> getCounterpartyAmountMap() {
        return counterpartyAmountMap;
    }
    
    public synchronized void setCounterpartyAmountMap(Map<String, BigDecimal> counterpartyAmountMap) {
        this.counterpartyAmountMap = counterpartyAmountMap;
    }
    
    public synchronized List<List<String>> getFundFlowResult() {
        return fundFlowResult;
    }
    
    public synchronized void setFundFlowResult(List<List<String>> fundFlowResult) {
        this.fundFlowResult = fundFlowResult;
    }
    
    public synchronized List<List<String>> getRelationshipResult() {
        return relationshipResult;
    }
    
    public synchronized void setRelationshipResult(List<List<String>> relationshipResult) {
        this.relationshipResult = relationshipResult;
    }
    
    public synchronized List<List<String>> getAnomalyResult() {
        return anomalyResult;
    }
    
    public synchronized void setAnomalyResult(List<List<String>> anomalyResult) {
        this.anomalyResult = anomalyResult;
    }
    
    public synchronized List<List<String>> getIncomeSourceSheet() {
        return incomeSourceSheet;
    }
    
    public synchronized void setIncomeSourceSheet(List<List<String>> incomeSourceSheet) {
        this.incomeSourceSheet = incomeSourceSheet;
    }
    
    public synchronized List<List<String>> getExpenseSheet() {
        return expenseSheet;
    }
    
    public synchronized void setExpenseSheet(List<List<String>> expenseSheet) {
        this.expenseSheet = expenseSheet;
    }
    
    public synchronized List<List<String>> getAccountProfileSheet() {
        return accountProfileSheet;
    }
    
    public synchronized void setAccountProfileSheet(List<List<String>> accountProfileSheet) {
        this.accountProfileSheet = accountProfileSheet;
    }
    
    public synchronized Map<String, List<List<String>>> getAccountProfileMap() {
        return accountProfileMap;
    }
    
    public synchronized void setAccountProfileMap(Map<String, List<List<String>>> accountProfileMap) {
        this.accountProfileMap = accountProfileMap;
    }
    
    public synchronized List<List<String>> getAccountProfileCombinedSheet() {
        return accountProfileCombinedSheet;
    }
    
    public synchronized void setAccountProfileCombinedSheet(List<List<String>> accountProfileCombinedSheet) {
        this.accountProfileCombinedSheet = accountProfileCombinedSheet;
        this.accountProfileDataList = null; // 清除缓存，下次getAccountProfileDataList()会重新计算
    }
    
    public synchronized List<Map<String, Object>> getAccountProfileDataList() {
        if (accountProfileDataList != null) {
            return accountProfileDataList;
        }
        accountProfileDataList = new ArrayList<>();
        if (accountProfileCombinedSheet == null || accountProfileCombinedSheet.size() <= 5) {
            return accountProfileDataList;
        }
        
        List<String> headers = null;
        int headerIndex = -1;
        
        for (int i = 0; i < accountProfileCombinedSheet.size(); i++) {
            List<String> row = accountProfileCombinedSheet.get(i);
            if (row != null && !row.isEmpty() && row.get(0).equals("序号")) {
                headers = row;
                headerIndex = i;
                break;
            }
        }
        
        if (headers == null) {
            return accountProfileDataList;
        }
        
        for (int i = headerIndex + 1; i < accountProfileCombinedSheet.size(); i++) {
            List<String> row = accountProfileCombinedSheet.get(i);
            if (row == null || row.isEmpty()) {
                continue;
            }
            if (row.get(0).equals("合计")) {
                break;
            }
            if (row.size() >= headers.size()) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (int j = 0; j < headers.size(); j++) {
                    String value = row.get(j);
                    if (value == null) {
                        map.put(headers.get(j), "");
                        continue;
                    }
                    try {
                        if (value.contains("元") || value.contains("万") || value.contains("亿")) {
                            map.put(headers.get(j), value);
                        } else if (value.contains("%")) {
                            map.put(headers.get(j), value);
                        } else if (value.matches("\\d+")) {
                            map.put(headers.get(j), Integer.parseInt(value));
                        } else if (value.matches("\\d+\\.\\d+")) {
                            map.put(headers.get(j), Double.parseDouble(value));
                        } else {
                            map.put(headers.get(j), value);
                        }
                    } catch (Exception e) {
                        map.put(headers.get(j), value);
                    }
                }
                accountProfileDataList.add(map);
            }
        }
        return accountProfileDataList;
    }
    
    public synchronized void setAccountProfileDataList(List<Map<String, Object>> accountProfileDataList) {
        this.accountProfileDataList = accountProfileDataList;
    }
    
    public synchronized List<List<String>> getTimeDimensionSheet() {
        return timeDimensionSheet;
    }
    
    public synchronized void setTimeDimensionSheet(List<List<String>> timeDimensionSheet) {
        this.timeDimensionSheet = timeDimensionSheet;
    }
    
    public synchronized List<List<String>> getIncomeExpenseCombinedSheet() {
        return incomeExpenseCombinedSheet;
    }
    
    public synchronized void setIncomeExpenseCombinedSheet(List<List<String>> incomeExpenseCombinedSheet) {
        this.incomeExpenseCombinedSheet = incomeExpenseCombinedSheet;
    }
    
    public synchronized List<FundPath> getFundPaths() {
        return fundPaths;
    }
    
    public synchronized void setFundPaths(List<FundPath> fundPaths) {
        this.fundPaths = fundPaths;
    }
    
    public synchronized List<Relationship> getRelationships() {
        return relationships;
    }
    
    public synchronized void setRelationships(List<Relationship> relationships) {
        this.relationships = relationships;
    }

    public synchronized com.bankflow.analysis.TransactionCategoryAnalyzer.Summary getCategorySummary() {
        return categorySummary;
    }

    public synchronized void setCategorySummary(com.bankflow.analysis.TransactionCategoryAnalyzer.Summary categorySummary) {
        this.categorySummary = categorySummary;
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
    
    public synchronized CollisionResult getCollisionResult() {
        return collisionResult;
    }
    
    public synchronized void setCollisionResult(CollisionResult collisionResult) {
        this.collisionResult = collisionResult;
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
    
    /** 当前主体的本方流水（由 loadPersonAnalysis 按主体过滤得到） */
    public synchronized List<TransactionRecord> getSubjectTransactions() {
        return subjectTransactions;
    }
    
    public synchronized boolean isCurrentSubjectOrganization() {
        return currentSubjectOrganization;
    }
    
    public synchronized void setCurrentSubjectOrganization(boolean currentSubjectOrganization) {
        this.currentSubjectOrganization = currentSubjectOrganization;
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

    public synchronized List<AddressCollisionResult> getAddressCollisions() {
        return addressCollisions;
    }

    public synchronized void setAddressCollisions(List<AddressCollisionResult> addressCollisions) {
        this.addressCollisions = addressCollisions;
    }

    public synchronized List<AddressInconsistency> getAddressInconsistencies() {
        return addressInconsistencies;
    }

    public synchronized List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> getPlateCollisions() {
        return plateCollisions;
    }

    public synchronized void setPlateCollisions(
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult> plateCollisions) {
        this.plateCollisions = plateCollisions != null ? plateCollisions : new ArrayList<>();
    }

    public synchronized List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> getPlateEntries() {
        return plateEntries;
    }

    public synchronized void setPlateEntries(
            List<com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry> plateEntries) {
        this.plateEntries = plateEntries != null ? plateEntries : new ArrayList<>();
    }

    public synchronized void setAddressInconsistencies(List<AddressInconsistency> addressInconsistencies) {
        this.addressInconsistencies = addressInconsistencies;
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
    
    public synchronized List<AnomalyTransaction> getAnomalyTransactions() {
        return anomalyTransactions;
    }
    
    public synchronized void setAnomalyTransactions(List<AnomalyTransaction> anomalyTransactions) {
        this.anomalyTransactions = anomalyTransactions;
    }
    
    public synchronized Map<String, Integer> getAnomalyTypeCountMap() {
        return anomalyTypeCountMap;
    }
    
    public synchronized void setAnomalyTypeCountMap(Map<String, Integer> anomalyTypeCountMap) {
        this.anomalyTypeCountMap = anomalyTypeCountMap;
    }
    
    public synchronized com.bankflow.analysis.IncomeGapAnalyzer.Result getIncomeGapResult() {
        return incomeGapResult;
    }

    public synchronized void setIncomeGapResult(com.bankflow.analysis.IncomeGapAnalyzer.Result incomeGapResult) {
        this.incomeGapResult = incomeGapResult;
        syncInsuranceTotals();
    }

    /**
     * 保险三个数随收支缺口结果同步：支出/流入取分析层全期合计，净投入在此一次相减。
     * 分析落库与人员切换都走这一处，保证界面拿到的永远是同一套数。
     */
    private void syncInsuranceTotals() {
        if (incomeGapResult == null) {
            insuranceExpense = BigDecimal.ZERO;
            insuranceInflow = BigDecimal.ZERO;
            insuranceNet = BigDecimal.ZERO;
            return;
        }
        insuranceExpense = incomeGapResult.totalInsuranceBuy();
        insuranceInflow = incomeGapResult.totalInsuranceRedeem();
        insuranceNet = insuranceExpense.subtract(insuranceInflow);
    }

    /** 保险支出（全期毛额） */
    public synchronized BigDecimal getInsuranceExpense() {
        return insuranceExpense;
    }

    /** 保险流入（全期毛额：理赔/退保到账） */
    public synchronized BigDecimal getInsuranceInflow() {
        return insuranceInflow;
    }

    /** 保险净投入 = 保险支出 − 保险流入 */
    public synchronized BigDecimal getInsuranceNet() {
        return insuranceNet;
    }
    
    public synchronized int getHighRiskPathCount() {
        return highRiskPathCount;
    }
    
    public synchronized void setHighRiskPathCount(int highRiskPathCount) {
        this.highRiskPathCount = highRiskPathCount;
    }
    
    public synchronized int getCriticalRiskPathCount() {
        return criticalRiskPathCount;
    }
    
    public synchronized void setCriticalRiskPathCount(int criticalRiskPathCount) {
        this.criticalRiskPathCount = criticalRiskPathCount;
    }
    
    public synchronized int getTotalPathCount() {
        return totalPathCount;
    }
    
    public synchronized void setTotalPathCount(int totalPathCount) {
        this.totalPathCount = totalPathCount;
    }
    
    public synchronized int getCircularPathCount() {
        return circularPathCount;
    }
    
    public synchronized void setCircularPathCount(int circularPathCount) {
        this.circularPathCount = circularPathCount;
    }
    
    public synchronized int getHighRiskTransactionCount() {
        return highRiskTransactionCount;
    }
    
    public synchronized void setHighRiskTransactionCount(int highRiskTransactionCount) {
        this.highRiskTransactionCount = highRiskTransactionCount;
    }
    
    public synchronized int getLargeAmountCount() {
        return largeAmountCount;
    }
    
    public synchronized void setLargeAmountCount(int largeAmountCount) {
        this.largeAmountCount = largeAmountCount;
    }
    
    public synchronized int getCashAnomalyCount() {
        return cashAnomalyCount;
    }
    
    public synchronized void setCashAnomalyCount(int cashAnomalyCount) {
        this.cashAnomalyCount = cashAnomalyCount;
    }
    
    public synchronized int getSplittingCount() {
        return splittingCount;
    }
    
    public synchronized void setSplittingCount(int splittingCount) {
        this.splittingCount = splittingCount;
    }
    
    public synchronized int getUnusualTimeCount() {
        return unusualTimeCount;
    }
    
    public synchronized void setUnusualTimeCount(int unusualTimeCount) {
        this.unusualTimeCount = unusualTimeCount;
    }
    
    public synchronized int getFrequentCount() {
        return frequentCount;
    }
    
    public synchronized void setFrequentCount(int frequentCount) {
        this.frequentCount = frequentCount;
    }
    
    public synchronized BigDecimal getLargeAmountTotal() {
        return largeAmountTotal;
    }
    
    public synchronized void setLargeAmountTotal(BigDecimal largeAmountTotal) {
        this.largeAmountTotal = largeAmountTotal;
    }
    
    public synchronized BigDecimal getCashAnomalyTotal() {
        return cashAnomalyTotal;
    }
    
    public synchronized void setCashAnomalyTotal(BigDecimal cashAnomalyTotal) {
        this.cashAnomalyTotal = cashAnomalyTotal;
    }
    
    public synchronized BigDecimal getWithdrawAnomalyTotal() {
        return withdrawAnomalyTotal;
    }
    
    public synchronized void setWithdrawAnomalyTotal(BigDecimal withdrawAnomalyTotal) {
        this.withdrawAnomalyTotal = withdrawAnomalyTotal;
    }
    
    public synchronized int getRelatedAccountCount() {
        return relatedAccountCount;
    }
    
    public synchronized void setRelatedAccountCount(int relatedAccountCount) {
        this.relatedAccountCount = relatedAccountCount;
    }
    
    public synchronized double getConcentrationRate() {
        return concentrationRate;
    }
    
    public synchronized void setConcentrationRate(double concentrationRate) {
        this.concentrationRate = concentrationRate;
    }

    public synchronized double getTop1CounterpartyRate() {
        return top1CounterpartyRate;
    }

    public synchronized void setTop1CounterpartyRate(double top1CounterpartyRate) {
        this.top1CounterpartyRate = top1CounterpartyRate;
    }

    public synchronized boolean isAnomalyAnalysisComplete() { return anomalyAnalysisComplete; }
    public synchronized void setAnomalyAnalysisComplete(boolean complete) { this.anomalyAnalysisComplete = complete; }
    public synchronized boolean isAnomalyAnalysisSucceeded() { return anomalyAnalysisSucceeded; }
    public synchronized void setAnomalyAnalysisSucceeded(boolean succeeded) { this.anomalyAnalysisSucceeded = succeeded; }
    public synchronized List<com.bankflow.model.BurstPeriod> getBurstPeriods() { return burstPeriods; }
    public synchronized void setBurstPeriods(List<com.bankflow.model.BurstPeriod> burstPeriods) {
        this.burstPeriods = burstPeriods == null ? null : new ArrayList<>(burstPeriods);
    }
    public synchronized com.bankflow.analysis.AccountProfileService.SubjectConcentration getSubjectConcentration() {
        return subjectConcentration;
    }
    public synchronized void setSubjectConcentration(
            com.bankflow.analysis.AccountProfileService.SubjectConcentration concentration) {
        this.subjectConcentration = concentration;
    }

    public synchronized ConcernMetrics getConcernMetrics() { return concernMetrics; }
    public synchronized void setConcernMetrics(ConcernMetrics concernMetrics) { this.concernMetrics = concernMetrics; }
    public synchronized ConcernResult getConcernResult() { return concernResult; }
    public synchronized void setConcernResult(ConcernResult concernResult) { this.concernResult = concernResult; }
    public synchronized String getAnalysisRunId() { return analysisRunId; }
    public synchronized void setAnalysisRunId(String analysisRunId) { this.analysisRunId = analysisRunId; }
    public synchronized String getRulesetVersion() { return rulesetVersion; }
    public synchronized void setRulesetVersion(String rulesetVersion) { this.rulesetVersion = rulesetVersion; }
    public synchronized String getMetricSchemaVersion() { return metricSchemaVersion; }
    public synchronized void setMetricSchemaVersion(String metricSchemaVersion) { this.metricSchemaVersion = metricSchemaVersion; }
    
    public synchronized Map<String, PersonAnalysis> getPersonAnalysisMap() {
        return personAnalysisMap;
    }
    
    public synchronized void setPersonAnalysisMap(Map<String, PersonAnalysis> personAnalysisMap) {
        this.personAnalysisMap = personAnalysisMap;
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
     * 加载指定人员的分析结果到当前store
     */
    public synchronized void loadPersonAnalysis(String personName) {
        PersonAnalysis pa = personAnalysisMap.get(personName);
        if (pa == null) return;
        
        this.targetPerson = personName;
        this.fundFlowResult = pa.getFundFlowResult();
        this.fundPaths = pa.getFundPaths() != null ? new ArrayList<>(pa.getFundPaths()) : new ArrayList<>();
        this.relationshipResult = pa.getRelationshipResult();
        this.relationships = pa.getRelationships() != null ? new ArrayList<>(pa.getRelationships()) : new ArrayList<>();
        this.categorySummary = pa.getCategorySummary();
        this.anomalyResult = pa.getAnomalyResult();
        this.anomalyTransactions = pa.getAnomalyTransactions() != null ? new ArrayList<>(pa.getAnomalyTransactions()) : new ArrayList<>();
        this.anomalyTypeCountMap = pa.getAnomalyTypeCountMap();
        this.anomalyAnalysisSucceeded = pa.isAnomalyAnalysisSucceeded();
        this.burstPeriods = pa.getBurstPeriods() != null ? new ArrayList<>(pa.getBurstPeriods()) : null;
        this.highRiskTransactionCount = pa.getHighRiskTransactionCount();
        this.largeAmountTotal = pa.getLargeAmountTotal();
        this.cashAnomalyTotal = pa.getCashAnomalyTotal();
        this.withdrawAnomalyTotal = pa.getWithdrawAnomalyTotal();
        this.totalIncome = pa.getTotalIncome();
        this.totalExpense = pa.getTotalExpense();
        // 收支缺口随人员还原：否则切换主体后仍沿用上一人的结果，概览卡片小字会读错
        setIncomeGapResult(pa.getIncomeGapResult());
        this.totalTransactionAmount = pa.getTotalTransactionAmount();
        this.totalTransactionCount = pa.getTotalTransactionCount();
        this.originalTotalTransactionCount = pa.getOriginalTotalTransactionCount();
        this.incomeStatsMap = pa.getIncomeStatsMap() != null ? new LinkedHashMap<>(pa.getIncomeStatsMap()) : new LinkedHashMap<>();
        this.expenseStatsMap = pa.getExpenseStatsMap() != null ? new LinkedHashMap<>(pa.getExpenseStatsMap()) : new LinkedHashMap<>();
        this.expenseMap = pa.getExpenseMap() != null ? new LinkedHashMap<>(pa.getExpenseMap()) : new LinkedHashMap<>();
        this.anomalyTypeCountMap = pa.getAnomalyTypeCountMap() != null ? new LinkedHashMap<>(pa.getAnomalyTypeCountMap()) : new LinkedHashMap<>();
        this.concernMetrics = pa.getConcernMetrics();
        this.concernResult = pa.getConcernResult();
        // 版本校验：规则集/指标口径与当前不一致时，旧关注点不可复用，清空后界面展示“未评估”
        if (this.concernResult != null && !isConcernVersionCurrent(this.concernResult)) {
            this.concernResult = null;
        }
        this.analysisRunId = pa.getAnalysisRunId();
        this.rulesetVersion = pa.getRulesetVersion();
        this.metricSchemaVersion = pa.getMetricSchemaVersion();
        // 只反映异常检测真实成功，失败时保持 false，异常类关注点按 UNKNOWN 处理
        this.anomalyAnalysisComplete = pa.isAnomalyAnalysisSucceeded();
        this.relatedAccountCount = pa.getRelatedAccountCount();
        this.concentrationRate = pa.getConcentrationRate();
        this.top1CounterpartyRate = pa.getTop1CounterpartyRate();
        this.circularPathCount = pa.getCircularPathCount();
        this.accountProfileDataList = pa.getAccountProfileDataList() != null 
            ? new ArrayList<>(pa.getAccountProfileDataList()) 
            : new ArrayList<>();
        // 从anomalyTypeCountMap重新提取细分类别计数（PersonAnalysis未单独保存这些字段）
        this.largeAmountCount = this.anomalyTypeCountMap.getOrDefault("大额交易", 0);
        this.splittingCount = this.anomalyTypeCountMap.getOrDefault("拆分交易", 0);
        this.unusualTimeCount = this.anomalyTypeCountMap.getOrDefault("非常规时间交易", 0);
        this.cashAnomalyCount = this.anomalyTypeCountMap.getOrDefault("现金交易", 0);
        this.frequentCount = this.anomalyTypeCountMap.getOrDefault("高频交易", 0);
        // 当前主体的本方流水与主体类型
        this.subjectTransactions = filterTransactionsBySubject(personName);
        this.currentSubjectOrganization = EntityClassifier.isOrganization(personName);
    }
    
    /**
     * 按主体姓名过滤本方流水：走 nameClean 索引，避免每次全量扫描
     */
    private List<TransactionRecord> filterTransactionsBySubject(String personName) {
        if (deduplicatedTransactions == null || deduplicatedTransactions.isEmpty() || personName == null) {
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
        int rows = deduplicatedTransactions == null ? 0 : deduplicatedTransactions.size();
        if (subjectTransactionIndex != null && subjectIndexSource == deduplicatedTransactions) {
            com.bankflow.util.TimingLogger.record("click.index.subject", 0,
                    "hit=true rows=" + rows + " keys=" + subjectTransactionIndex.size());
            return subjectTransactionIndex;
        }
        long t0 = System.nanoTime();
        Map<String, List<TransactionRecord>> index = new HashMap<>();
        // nameClean 已是清洗后的值，只需对去重后的原始 key 归一化一次，
        // 避免对每一行都跑一遍正则（结果与逐行调用 normalizePersonName 完全一致）
        Map<String, String> normalizedKeyCache = new HashMap<>();
        for (TransactionRecord r : deduplicatedTransactions) {
            if (r.nameClean == null) continue;
            String key = normalizedKeyCache.computeIfAbsent(r.nameClean, DataFilterUtil::normalizePersonName);
            index.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        subjectTransactionIndex = index;
        subjectIndexSource = deduplicatedTransactions;
        com.bankflow.util.TimingLogger.record("click.index.subject",
                (System.nanoTime() - t0) / 1_000_000,
                "hit=false rows=" + rows + " keys=" + index.size());
        return index;
    }
    
    public synchronized BigDecimal getNetFlow() {
        return totalIncome.subtract(totalExpense);
    }
    
    public synchronized int getTotalAnomalyCount() {
        return anomalyTypeCountMap.values().stream().mapToInt(Integer::intValue).sum();
    }
    
    public synchronized int getRelationshipCount() {
        return relationships.size();
    }
    
}