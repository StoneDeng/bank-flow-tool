package com.bankflow.analysis.result;

import com.bankflow.analysis.AddressAnalyzer.AddressCollisionResult;
import com.bankflow.analysis.AddressAnalyzer.AddressInconsistency;
import com.bankflow.analysis.CollisionAnalyzer.CollisionResult;
import com.bankflow.analysis.PlateCollisionAnalyzer.PlateCollisionResult;
import com.bankflow.analysis.PlateCollisionAnalyzer.PlateEntry;
import com.bankflow.analysis.AccountProfileService.SubjectConcentration;
import com.bankflow.model.TransactionRecord;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 分析产出结果（跨人员/案件级）。
 * <p>
 * 与 {@code com.bankflow.model.CaseData}（案件输入）分开放置：
 * 这里只保存分析后产生的数据 —— 单人只读快照与当前主体、表格类结果、集中度、碰撞结果、路径计数。
 * {@code AnalysisResultStore} 作为门面同时持有 CaseData 与本类，对外 getter 签名保持不变。
 */
public class GlobalAnalysisResults {

    /**
     * 当前主体只读快照：单人视图口径（收支、异常、关注点、资金流向等）全部从这里读，
     * 切换主体只换这一份引用。
     */
    private PersonAnalysis currentSnapshot;

    /** 按人只读快照（S4 起为唯一读源） */
    private Map<String, PersonAnalysis> personSnapshots = new LinkedHashMap<>();

    /** 当前主体是否为企业/组织：UI 右键纠正优先，未纠正时为 null */
    private Boolean currentSubjectOrganizationOverride;

    /** 单人分析产出的表格类结果：未纳入按人快照，随最近一次分析写入，切人后不还原 */
    private List<List<String>> accountProfileCombinedSheet; // 整合的账户画像Sheet（新）

    /** 账户画像数据解析缓存：仅服务当前账户画像表，换表即失效 */
    private List<Map<String, Object>> accountProfileDataCache;

    /** 主体集中度对象（界面只读，随最近一次分析写入） */
    private SubjectConcentration subjectConcentration;

    private CollisionResult collisionResult;  // 跨主体碰撞分析结果
    private List<AddressCollisionResult> addressCollisions = new ArrayList<>();  // 地址碰撞结果
    private List<AddressInconsistency> addressInconsistencies = new ArrayList<>();  // 地址不一致提示
    private List<PlateCollisionResult> plateCollisions = new ArrayList<>();  // 车牌碰撞结果
    private List<PlateEntry> plateEntries = new ArrayList<>();  // 车牌关联明细

    private int highRiskPathCount = 0;
    private int criticalRiskPathCount = 0;
    private int totalPathCount = 0;

    /** nameClean → 本方流水（懒构建索引，输入数据变更时失效） */
    private Map<String, List<TransactionRecord>> subjectTransactionIndex;
    /** 索引对应的数据源，用于判断是否需要重建 */
    private List<TransactionRecord> subjectIndexSource;

    public synchronized void clear() {
        currentSnapshot = null;
        personSnapshots.clear();
        currentSubjectOrganizationOverride = null;
        accountProfileCombinedSheet = null;
        accountProfileDataCache = null;
        subjectConcentration = null;
        collisionResult = null;
        addressCollisions.clear();
        addressInconsistencies.clear();
        plateCollisions.clear();
        plateEntries.clear();
        highRiskPathCount = 0;
        criticalRiskPathCount = 0;
        totalPathCount = 0;
        subjectTransactionIndex = null;
        subjectIndexSource = null;
    }

    public synchronized PersonAnalysis getCurrentSnapshot() {
        return currentSnapshot;
    }

    public synchronized void setCurrentSnapshot(PersonAnalysis currentSnapshot) {
        this.currentSnapshot = currentSnapshot;
    }

    public synchronized Map<String, PersonAnalysis> getPersonSnapshots() {
        return personSnapshots;
    }

    public synchronized void setPersonSnapshots(Map<String, PersonAnalysis> personSnapshots) {
        this.personSnapshots = personSnapshots;
    }

    public synchronized Boolean getCurrentSubjectOrganizationOverride() {
        return currentSubjectOrganizationOverride;
    }

    public synchronized void setCurrentSubjectOrganizationOverride(Boolean currentSubjectOrganizationOverride) {
        this.currentSubjectOrganizationOverride = currentSubjectOrganizationOverride;
    }









    public synchronized List<List<String>> getAccountProfileCombinedSheet() {
        return accountProfileCombinedSheet;
    }

    public synchronized void setAccountProfileCombinedSheet(List<List<String>> accountProfileCombinedSheet) {
        this.accountProfileCombinedSheet = accountProfileCombinedSheet;
        this.accountProfileDataCache = null; // 清除缓存，下次 getAccountProfileDataList() 重新计算
    }

    public synchronized List<Map<String, Object>> getAccountProfileDataList() {
        if (currentSnapshot != null) {
            return currentSnapshot.getAccountProfileDataList() == null
                    ? new ArrayList<>() : new ArrayList<>(currentSnapshot.getAccountProfileDataList());
        }
        if (accountProfileDataCache != null) {
            return accountProfileDataCache;
        }
        accountProfileDataCache = new ArrayList<>();
        if (accountProfileCombinedSheet == null || accountProfileCombinedSheet.size() <= 5) {
            return accountProfileDataCache;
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
            return accountProfileDataCache;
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
                accountProfileDataCache.add(map);
            }
        }
        return accountProfileDataCache;
    }





    public synchronized SubjectConcentration getSubjectConcentration() {
        return subjectConcentration;
    }

    public synchronized void setSubjectConcentration(SubjectConcentration subjectConcentration) {
        this.subjectConcentration = subjectConcentration;
    }

    public synchronized CollisionResult getCollisionResult() {
        return collisionResult;
    }

    public synchronized void setCollisionResult(CollisionResult collisionResult) {
        this.collisionResult = collisionResult;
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

    public synchronized void setAddressInconsistencies(List<AddressInconsistency> addressInconsistencies) {
        this.addressInconsistencies = addressInconsistencies;
    }

    public synchronized List<PlateCollisionResult> getPlateCollisions() {
        return plateCollisions;
    }

    public synchronized void setPlateCollisions(List<PlateCollisionResult> plateCollisions) {
        this.plateCollisions = plateCollisions != null ? plateCollisions : new ArrayList<>();
    }

    public synchronized List<PlateEntry> getPlateEntries() {
        return plateEntries;
    }

    public synchronized void setPlateEntries(List<PlateEntry> plateEntries) {
        this.plateEntries = plateEntries != null ? plateEntries : new ArrayList<>();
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

    public synchronized Map<String, List<TransactionRecord>> getSubjectTransactionIndex() {
        return subjectTransactionIndex;
    }

    public synchronized void setSubjectTransactionIndex(Map<String, List<TransactionRecord>> subjectTransactionIndex) {
        this.subjectTransactionIndex = subjectTransactionIndex;
    }

    public synchronized List<TransactionRecord> getSubjectIndexSource() {
        return subjectIndexSource;
    }

    public synchronized void setSubjectIndexSource(List<TransactionRecord> subjectIndexSource) {
        this.subjectIndexSource = subjectIndexSource;
    }

    /** 输入数据变更后清空主体索引，触发下次重建 */
    public synchronized void invalidateSubjectTransactionIndex() {
        this.subjectTransactionIndex = null;
        this.subjectIndexSource = null;
    }
}
