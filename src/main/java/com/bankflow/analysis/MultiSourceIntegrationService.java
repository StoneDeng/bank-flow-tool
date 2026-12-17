package com.bankflow.analysis;

import com.bankflow.io.multisource.BankAccountInfoParser;
import com.bankflow.io.multisource.BusinessRegistrationParser;
import com.bankflow.io.multisource.CaseScanner;
import com.bankflow.io.multisource.CounterpartyExtractor;
import com.bankflow.io.multisource.FamilyAssetParser;
import com.bankflow.model.AnalysisResultStore;
import com.bankflow.model.BankAccountInfo;
import com.bankflow.model.CompanyAffiliation;
import com.bankflow.model.CompanyRegistration;
import com.bankflow.model.CounterpartyRelation;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.VehicleRecord;
import com.bankflow.util.BankFlowLogger;

import java.io.File;
import java.util.*;

/**
 * 多源数据整合服务
 * 职责：扫描多源数据（违章、征信、房产、车辆、快递等），提取人物关系，
 *       合并到关联人列表，执行碰撞分析和地址交集分析
 */
public class MultiSourceIntegrationService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(MultiSourceIntegrationService.class);

    /** 进度/日志回调接口 */
    public interface ProgressListener {
        void onProgress(int percent, String message);
        void onLog(String message);
    }

    private final AnalysisResultStore resultStore;
    private List<File> caseDirs;

    /**
     * 单次扫描（人物+关系）产出的多源人物，供紧接着的 scanAllPersons 复用。
     * 一次性消费：用完置空，避免跨分析轮次复用陈旧数据。
     */
    private List<PersonInfo> pendingCombinedPersons;

    public MultiSourceIntegrationService(AnalysisResultStore resultStore) {
        this.resultStore = resultStore;
    }

    public void setCaseDirs(List<File> caseDirs) {
        this.caseDirs = caseDirs;
    }

    /** 获取有效的案件目录列表 */
    public List<File> getEffectiveCaseDirs() {
        return caseDirs != null ? caseDirs : Collections.emptyList();
    }

    /**
     * 构建案件根目录下需排除的"银行流水"目录名集合（已单独分析）
     */
    private Set<String> buildBankFlowExcludeDirs(File caseRoot) {
        Set<String> excludeDirs = new HashSet<>();
        File[] subDirs = caseRoot.listFiles(File::isDirectory);
        if (subDirs != null) {
            for (File subDir : subDirs) {
                String name = subDir.getName();
                if (name.contains("银行") && name.contains("流水")) {
                    excludeDirs.add(name);
                }
            }
        }
        return excludeDirs;
    }

    /**
     * 扫描多源数据关系（同车违章等）
     * 遍历全部文件，提取每个人的关系
     */
    public void scanMultiSourceRelationships(ProgressListener listener) {
        List<File> dirs = getEffectiveCaseDirs();
        if (dirs.isEmpty()) {
            listener.onLog("未设置线索目录，跳过多源关系扫描\n");
            return;
        }

        listener.onProgress(38, "扫描多源数据关系...");
        listener.onLog("开始多源数据关系扫描...\n");

        // 新一轮分析开始：清空单次解析缓存，避免复用上一轮已被合并修改过的对象
        BusinessRegistrationParser.clearCache();
        com.bankflow.io.multisource.TaxInfoParser.clearCache();
        // 房产/车辆的解析结果在 PropertyParser 与 FamilyAssetParser 之间共享，保证同一批文件只物理读一次
        FamilyAssetParser.clearCache();

        try {
            CaseScanner scanner = new CaseScanner();
            List<RelationshipInfo> relationships = new ArrayList<>();
            List<PersonInfo> persons = new ArrayList<>();
            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                Set<String> excludeDirs = buildBankFlowExcludeDirs(caseRoot);
                CaseScanner.ScanResult part = scanner.scanBoth(caseRoot, excludeDirs);
                listener.onLog("  批次 " + caseRoot.getName() + "：" + part.relationships.size()
                        + " 条关系、" + part.persons.size() + " 人\n");
                relationships.addAll(part.relationships);
                persons.addAll(part.persons);
                mergeDataSourceStatuses(part.sourceStatuses);
            }
            pendingCombinedPersons = persons;
            resultStore.setMultiSourceRelationships(relationships);

            if (!relationships.isEmpty()) {
                listener.onLog("多源关系扫描完成：发现 " + relationships.size() + " 条关系\n");
                for (RelationshipInfo rel : relationships) {
                    listener.onLog("  " + rel.getFromPerson() + " → " + rel.getToPerson() + " (" +
                                 rel.getRelationshipType() + ", 强度:" + rel.getStrength() + ")\n");
                }
            } else {
                listener.onLog("多源关系扫描完成：已扫描，未发现关系（各数据源采集状态见概览）\n");
            }
        } catch (Exception e) {
            listener.onLog("多源关系扫描失败：" + e.getMessage() + "\n");
            log.warning("多源关系扫描失败: " + e.getMessage());
        }
    }

    /**
     * 扫描所有数据源，生成全量目标人员列表
     * 银行流水人物 + 其他数据源人物，按姓名+身份证去重合并
     */
    public void scanAllPersons(ProgressListener listener) {
        listener.onProgress(40, "生成全量目标人员列表...");
        listener.onLog("开始生成全量目标人员列表...\n");

        try {
            Map<String, PersonInfo> personMap = new LinkedHashMap<>();
            Set<String> bankFlowNames = resultStore.getUniqueNames();
            if (bankFlowNames != null) {
                for (String name : bankFlowNames) {
                    PersonInfo p = new PersonInfo(name);
                    p.addDataSource("银行流水");
                    personMap.put(name, p);
                }
            }
            listener.onLog("  银行流水人物：" + personMap.size() + " 人\n");

            List<File> dirs = getEffectiveCaseDirs();
            if (!dirs.isEmpty()) {
                List<PersonInfo> multiSourcePersons;
                if (pendingCombinedPersons != null) {
                    multiSourcePersons = pendingCombinedPersons;
                    pendingCombinedPersons = null;
                    listener.onLog("  复用单次扫描的多源人物：" + multiSourcePersons.size() + " 人\n");
                } else {
                    CaseScanner scanner = new CaseScanner();
                    multiSourcePersons = new ArrayList<>();
                    for (File caseRoot : dirs) {
                        if (!caseRoot.isDirectory()) continue;
                        Set<String> excludeDirs = buildBankFlowExcludeDirs(caseRoot);
                        multiSourcePersons.addAll(scanner.scanExcluding(caseRoot, excludeDirs));
                    }
                }

                for (PersonInfo p : multiSourcePersons) {
                    PersonInfo existing = personMap.get(p.getName());
                    if (existing != null) {
                        existing.merge(p);
                        continue;
                    }
                    String key;
                    if (p.getIdCard() != null && !p.getIdCard().isEmpty()) {
                        key = "ID:" + p.getIdCard();
                    } else {
                        key = "NAME:" + p.getName();
                    }
                    existing = personMap.get(key);
                    if (existing != null) {
                        existing.merge(p);
                    } else {
                        personMap.put(key, p);
                    }
                }
                listener.onLog("  多源数据补充后总计：" + personMap.size() + " 人\n");
            }

            List<PersonInfo> allPersons = new ArrayList<>(personMap.values());
            resultStore.setAllPersons(allPersons);
            listener.onLog("全量目标人员列表生成完成\n");
        } catch (Exception e) {
            listener.onLog("全量人物列表生成失败：" + e.getMessage() + "\n");
            log.warning("全量人物列表生成失败: " + e.getMessage());
        }
    }

    /**
     * 提取每个人的交易对方关联人
     * 从银行流水数据中按账户持有人分组，提取各自的交易对方
     */
    public void extractAllCounterparties(List<List<String>> data, ProgressListener listener) {
        if (data == null || data.size() <= 1) {
            return;
        }
        try {
            listener.onProgress(45, "提取交易对方关联人...");
            listener.onLog("开始提取交易对方关联人...\n");

            List<String> headers = data.get(0);
            CounterpartyExtractor extractor = new CounterpartyExtractor();
            // 本方主体名单直接放行，避免匿名化主体名（如“1号”）被名字校验误杀
            Map<String, List<CounterpartyRelation>> relations =
                    extractor.extract(data, headers, resultStore.getUniqueNames());
            resultStore.setCounterpartyRelations(relations);

            int totalRelations = relations.values().stream().mapToInt(List::size).sum();
            listener.onLog("交易对方提取完成：" + relations.size() + " 个账户持有人，共 " + totalRelations + " 个关联人\n");
        } catch (Exception e) {
            listener.onLog("交易对方提取失败：" + e.getMessage() + "\n");
            log.warning("交易对方提取失败: " + e.getMessage());
        }
    }

    /**
     * 将多源关系（同车违章、家庭关系、任职受雇等）合并到关联人列表
     * 采用反向映射：先建全局索引（关联人姓名→出现位置），再拿多源关系去匹配
     */
    public void mergeMultiSourceRelationsToCounterparties(ProgressListener listener) {
        List<RelationshipInfo> multiSourceRels = resultStore.getMultiSourceRelationships();
        if (multiSourceRels == null || multiSourceRels.isEmpty()) {
            listener.onLog("多源关系为空，跳过合并\n");
            return;
        }

        listener.onLog("开始合并多源关系，共 " + multiSourceRels.size() + " 条\n");

        Map<String, List<CounterpartyRelation>> counterpartyRels = resultStore.getCounterpartyRelations();
        if (counterpartyRels == null) {
            counterpartyRels = new LinkedHashMap<>();
            resultStore.setCounterpartyRelations(counterpartyRels);
        }

        listener.onLog("当前关联人列表账户持有人: " + counterpartyRels.keySet() + "\n");

        // 第一步：构建全局反向索引（关联人姓名 → 所有出现位置）
        Map<String, List<int[]>> globalIndex = new LinkedHashMap<>();
        List<String> subjectKeys = new ArrayList<>(counterpartyRels.keySet());
        for (int si = 0; si < subjectKeys.size(); si++) {
            String subject = subjectKeys.get(si);
            List<CounterpartyRelation> rels = counterpartyRels.get(subject);
            for (int ri = 0; ri < rels.size(); ri++) {
                String cpName = rels.get(ri).getToPerson();
                globalIndex.computeIfAbsent(cpName, k -> new ArrayList<>()).add(new int[]{si, ri});
            }
        }
        listener.onLog("全局反向索引构建完成：" + globalIndex.size() + " 个关联人\n");

        int mergedCount = 0;
        int newCount = 0;
        int reverseMappedCount = 0;
        int familyCount = 0;

        // 构建家庭成员映射表
        Map<String, String> familyMap = new LinkedHashMap<>();
        for (RelationshipInfo rel : multiSourceRels) {
            if ("家庭关系".equals(rel.getRelationshipType())) {
                String specificRelation = rel.getDetails() != null ? String.valueOf(rel.getDetails().get("关系")) : "";
                if (specificRelation.isEmpty() || "null".equals(specificRelation)) specificRelation = "家庭成员";
                familyMap.put(rel.getFromPerson() + "\t" + rel.getToPerson(), specificRelation);
            }
        }
        if (!familyMap.isEmpty()) {
            listener.onLog("家庭成员映射：" + familyMap.size() + " 条 → " + familyMap + "\n");
        }

        for (RelationshipInfo rel : multiSourceRels) {
            String fromPerson = rel.getFromPerson();
            String toPerson = rel.getToPerson();
            String source = rel.getDataSources() != null && !rel.getDataSources().isEmpty()
                    ? String.join("、", rel.getDataSources()) : rel.getRelationshipType();

            // 第二步：反向查找
            CounterpartyRelation existing = null;
            String existingSubject = null;
            List<int[]> positions = globalIndex.get(toPerson);
            if (positions != null) {
                int subjectIdx = subjectKeys.indexOf(fromPerson);
                if (subjectIdx >= 0) {
                    for (int[] pos : positions) {
                        if (pos[0] == subjectIdx) {
                            CounterpartyRelation candidate = counterpartyRels.get(fromPerson).get(pos[1]);
                            if (rel.getIdCard() != null && !rel.getIdCard().isEmpty()
                                && candidate.getIdCard() != null && !candidate.getIdCard().isEmpty()) {
                                if (!rel.getIdCard().equals(candidate.getIdCard())) {
                                    continue;
                                }
                            }
                            existing = candidate;
                            existingSubject = fromPerson;
                            break;
                        }
                    }
                }
            }

            if (existing != null) {
                if (!existing.getRelationshipType().contains(rel.getRelationshipType())) {
                    existing.setRelationshipType(existing.getRelationshipType() + "+" + rel.getRelationshipType());
                }
                if (!existing.getDataSource().contains(source)) {
                    existing.setDataSource(existing.getDataSource() + "+" + source);
                }
                existing.appendEvidenceDetail(rel.getRelationshipType() + "：" + rel.getEvidenceCount() + "次");
                if (rel.getDetails() != null && !rel.getDetails().isEmpty()) {
                    existing.addViolationDetail(new HashMap<>(rel.getDetails()));
                }
                if (rel.getRecordList() != null) {
                    for (Map<String, Object> record : rel.getRecordList()) {
                        existing.addViolationDetail(new HashMap<>(record));
                    }
                }
                if ("家庭关系".equals(rel.getRelationshipType())) {
                    String famRel = familyMap.get(fromPerson + "\t" + toPerson);
                    if (famRel != null) {
                        existing.setFamilyRelation(famRel);
                        existing.setSuspicionLevel("低");
                        familyCount++;
                    }
                }
                mergedCount++;
                if (existingSubject != null && !existingSubject.equals(fromPerson)) {
                    reverseMappedCount++;
                    listener.onLog("  反向映射: " + fromPerson + "→" + toPerson + " (" + rel.getRelationshipType() + ") 匹配到 [" + existingSubject + "] 的关联人 来源:" + source + "\n");
                } else {
                    listener.onLog("  合并: " + fromPerson + "→" + toPerson + " (" + rel.getRelationshipType() + ") 来源:" + source + "\n");
                }
            } else {
                if (!subjectKeys.contains(fromPerson)) {
                    continue;
                }
                List<CounterpartyRelation> personRels = counterpartyRels.computeIfAbsent(fromPerson, k -> new ArrayList<>());
                CounterpartyRelation existingRel = null;
                for (CounterpartyRelation cr : personRels) {
                    if (toPerson.equals(cr.getToPerson())) {
                        if (rel.getIdCard() != null && !rel.getIdCard().isEmpty()
                            && cr.getIdCard() != null && !cr.getIdCard().isEmpty()) {
                            if (!rel.getIdCard().equals(cr.getIdCard())) {
                                continue;
                            }
                        }
                        existingRel = cr;
                        break;
                    }
                }
                if (existingRel != null) {
                    if (!existingRel.getRelationshipType().contains(rel.getRelationshipType())) {
                        existingRel.setRelationshipType(existingRel.getRelationshipType() + "+" + rel.getRelationshipType());
                    }
                    if (!existingRel.getDataSource().contains(source)) {
                        existingRel.setDataSource(existingRel.getDataSource() + "+" + source);
                    }
                    existingRel.appendEvidenceDetail(rel.getRelationshipType() + "：" + rel.getEvidenceCount() + "次");
                    if (rel.getDetails() != null && !rel.getDetails().isEmpty()) {
                        existingRel.addViolationDetail(new HashMap<>(rel.getDetails()));
                    }
                    if (rel.getRecordList() != null) {
                        for (Map<String, Object> record : rel.getRecordList()) {
                            existingRel.addViolationDetail(new HashMap<>(record));
                        }
                    }
                    mergedCount++;
                    listener.onLog("  合并(同人): " + fromPerson + "→" + toPerson + " (" + rel.getRelationshipType() + ") 来源:" + source + "\n");
                } else {
                    CounterpartyRelation newRel = new CounterpartyRelation(toPerson, rel.getRelationshipType(), source);
                    if (rel.getIdCard() != null && !rel.getIdCard().isEmpty()) {
                        newRel.setIdCard(rel.getIdCard());
                    }
                    newRel.setEvidenceDetail(rel.getRelationshipType() + "：" + rel.getEvidenceCount() + "次");
                    if (rel.getDetails() != null && !rel.getDetails().isEmpty()) {
                        newRel.addViolationDetail(new HashMap<>(rel.getDetails()));
                    }
                    if (rel.getRecordList() != null) {
                        for (Map<String, Object> record : rel.getRecordList()) {
                            newRel.addViolationDetail(new HashMap<>(record));
                        }
                    }
                    if ("家庭关系".equals(rel.getRelationshipType())) {
                        String famRel = familyMap.get(fromPerson + "\t" + toPerson);
                        if (famRel != null) {
                            newRel.setFamilyRelation(famRel);
                            newRel.setSuspicionLevel("低");
                            familyCount++;
                        }
                    } else if (rel.getStrength() >= 70) {
                        newRel.setSuspicionLevel("高");
                    } else if (rel.getStrength() >= 30) {
                        newRel.setSuspicionLevel("中");
                    } else {
                        newRel.setSuspicionLevel("低");
                    }
                    personRels.add(newRel);
                    newCount++;
                    listener.onLog("  新增: " + fromPerson + "→" + toPerson + " (" + rel.getRelationshipType() + ") 来源:" + source + "\n");
                }
            }
        }

        listener.onLog("多源关系合并完成：合并 " + mergedCount + " 条（其中反向映射 " + reverseMappedCount + " 条），新增 " + newCount + " 条，家庭成员 " + familyCount + " 人\n");
    }

    /**
     * 执行跨主体碰撞分析
     */
    public void performCollisionAnalysis(ProgressListener listener) {
        Map<String, List<CounterpartyRelation>> counterpartyRels = resultStore.getCounterpartyRelations();
        if (counterpartyRels == null || counterpartyRels.size() < 2) {
            listener.onLog("交集分析：分析主体不足2个，跳过\n");
            return;
        }

        listener.onProgress(48, "执行交集分析...");
        listener.onLog("开始交集分析，共 " + counterpartyRels.size() + " 个分析主体...\n");

        try {
            CollisionAnalyzer analyzer = new CollisionAnalyzer();
            CollisionAnalyzer.CollisionResult result = analyzer.analyze(counterpartyRels);
            resultStore.setCollisionResult(result);

            int pointCount = result.getCollisionPoints().size();
            int chainCount = result.getChains().size();
            listener.onLog("交集分析完成：发现 " + pointCount + " 个交集点，" + chainCount + " 条传递链条\n");

            if (pointCount > 0) {
                int showCount = Math.min(5, pointCount);
                for (int i = 0; i < showCount; i++) {
                    CollisionAnalyzer.CollisionPoint cp = result.getCollisionPoints().get(i);
                    listener.onLog("  碰撞点: " + cp.getPersonName() + " (" + cp.getSubjectCount() + "个主体, 强度:" +
                        String.format("%.1f", cp.getCollisionScore()) + ")\n");
                }
                if (pointCount > showCount) {
                    listener.onLog("  ... 还有 " + (pointCount - showCount) + " 个碰撞点\n");
                }
            }

            if (chainCount > 0) {
                listener.onLog("传递链条:\n");
                int showChainCount = Math.min(3, chainCount);
                for (int i = 0; i < showChainCount; i++) {
                    listener.onLog("  " + result.getChains().get(i).toString() + "\n");
                }
            }
        } catch (Exception e) {
            listener.onLog("交集分析失败：" + e.getMessage() + "\n");
            log.warning("交集分析失败: " + e.getMessage());
        }
    }

    /**
     * 解析家庭资产数据（房产、车辆）
     */
    public void scanFamilyAssets(ProgressListener listener) {
        List<File> dirs = getEffectiveCaseDirs();
        if (dirs.isEmpty()) {
            listener.onLog("未设置线索目录，跳过家庭资产解析\n");
            return;
        }
        listener.onProgress(50, "解析家庭资产数据...");
        listener.onLog("开始解析家庭资产数据...\n");
        int propertyFiles = 0;
        int vehicleFiles = 0;
        for (File caseRoot : dirs) {
            if (!caseRoot.isDirectory()) continue;
            propertyFiles += countFilesUnder(caseRoot, "自然资源部");
            vehicleFiles += countFilesUnder(caseRoot, "公安部机动车", "违章", "违法");
        }
        try {
            List<PropertyRecord> properties = new ArrayList<>();
            List<VehicleRecord> vehicles = new ArrayList<>();
            List<com.bankflow.model.TaxIncomeRecord> taxIncomes = new ArrayList<>();
            com.bankflow.io.multisource.TaxInfoParser taxParser = new com.bankflow.io.multisource.TaxInfoParser();
            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                properties.addAll(FamilyAssetParser.parseProperties(caseRoot));
                vehicles.addAll(FamilyAssetParser.parseVehicles(caseRoot));
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs != null) {
                    for (File subDir : subDirs) {
                        if (taxParser.canParse(subDir)) {
                            taxIncomes.addAll(taxParser.parseIncomeRecords(subDir));
                        }
                    }
                }
            }
            resultStore.setPropertyRecords(properties);
            int uniquePropertyUnits = resultStore.getUniquePropertyUnitCount();
            listener.onLog("  房产记录：" + properties.size() + " 条（按权利人+单元去重后 " + uniquePropertyUnits + " 套）\n");
            for (PropertyRecord p : properties) {
                listener.onLog("    " + p.getOwnerName() + " - " + p.getLocation() +
                    (p.getTransactionAmount() != null ? " (" + p.getTransactionAmount() + "元)" : "") + "\n");
            }

            resultStore.setVehicleRecords(vehicles);
            listener.onLog("  车辆记录：" + vehicles.size() + " 条\n");
            for (VehicleRecord v : vehicles) {
                listener.onLog("    " + v.getOwnerName() + " - " + v.getBrand() + " " + v.getPlateNumber() +
                    " (" + v.getStatus() + ")\n");
            }
            resultStore.setTaxIncomeRecords(taxIncomes);
            listener.onLog("  个税申报月度收入：" + taxIncomes.size() + " 条\n");

            // 记录采集状态：目录缺失/文件为 0 一律标“未采集”，不得混入“未发现”
            putDataSourceStatus(propertyFiles > 0
                    ? DataSourceStatus.collected("property", "房产登记", propertyFiles, properties.size())
                    : DataSourceStatus.notCollected("property", "房产登记", "未找到自然资源部目录或目录内无 Excel"));
            putDataSourceStatus(vehicleFiles > 0
                    ? DataSourceStatus.collected("vehicle", "车辆登记", vehicleFiles, vehicles.size())
                    : DataSourceStatus.notCollected("vehicle", "车辆登记", "未找到公安部机动车目录或目录内无 Excel"));
            if (!taxIncomes.isEmpty()) {
                putDataSourceStatus(DataSourceStatus.collected("tax", "国税申报", 0, taxIncomes.size()));
            }
            listener.onLog("家庭资产数据解析完成\n");
        } catch (Exception e) {
            listener.onLog("家庭资产解析失败：" + e.getMessage() + "\n");
            log.warning("家庭资产解析失败: " + e.getMessage());
            putDataSourceStatus(DataSourceStatus.parseFailed("property", "房产登记", propertyFiles, e.getMessage()));
            putDataSourceStatus(DataSourceStatus.parseFailed("vehicle", "车辆登记", vehicleFiles, e.getMessage()));
        }
    }

    /** 把单批数据源状态并入结果存储，同类型累加 */
    private void mergeDataSourceStatuses(Map<String, DataSourceStatus> statuses) {
        if (statuses == null || statuses.isEmpty()) return;
        for (DataSourceStatus s : statuses.values()) {
            putDataSourceStatus(s);
        }
    }

    /** 写入/合并单个数据源状态 */
    private void putDataSourceStatus(DataSourceStatus incoming) {
        if (incoming == null) return;
        Map<String, DataSourceStatus> target = resultStore.getDataSourceStatusMap();
        if (target == null) {
            target = new LinkedHashMap<>();
            resultStore.setDataSourceStatusMap(target);
        }
        DataSourceStatus existing = target.get(incoming.getKey());
        if (existing == null) {
            target.put(incoming.getKey(), incoming);
        } else {
            existing.merge(incoming);
        }
    }

    /** 统计目录下 Excel 文件数；excludeKeywords 中任一命中则排除该目录（如「违章」「违法」） */
    private static int countFilesUnder(File caseRoot, String keyword, String... excludeKeywords) {
        int count = 0;
        File[] subDirs = caseRoot.listFiles(File::isDirectory);
        if (subDirs == null) return 0;
        for (File subDir : subDirs) {
            String dirName = subDir.getName();
            if (!dirName.contains(keyword)) continue;
            boolean excluded = false;
            for (String excludeKeyword : excludeKeywords) {
                if (excludeKeyword != null && dirName.contains(excludeKeyword)) {
                    excluded = true;
                    break;
                }
            }
            if (excluded) continue;
            File[] files = subDir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName().toLowerCase();
                if (n.endsWith(".xlsx") || n.endsWith(".xls")) count++;
            }
        }
        return count;
    }

    /**
     * 解析银行账户信息数据源
     */
    public void scanBankAccountInfos(ProgressListener listener) {
        List<File> dirs = getEffectiveCaseDirs();
        if (dirs.isEmpty()) {
            return;
        }
        listener.onProgress(55, "解析银行账户信息...");
        listener.onLog("开始解析银行账户信息数据...\n");
        try {
            BankAccountInfoParser parser = new BankAccountInfoParser();
            Map<String, List<BankAccountInfo>> allBankAccounts = new LinkedHashMap<>();

            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs == null) continue;

                for (File subDir : subDirs) {
                    if (parser.canParse(subDir)) {
                        Map<String, List<BankAccountInfo>> accounts = parser.parseBankAccountInfos(subDir);
                        for (Map.Entry<String, List<BankAccountInfo>> entry : accounts.entrySet()) {
                            allBankAccounts.computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
                                    .addAll(entry.getValue());
                        }
                        listener.onLog("  发现银行账户信息目录: " + subDir.getName() + "\n");
                    }
                }
            }

            if (!allBankAccounts.isEmpty()) {
                resultStore.setBankAccountInfoMap(allBankAccounts);
                int totalAccounts = allBankAccounts.values().stream().mapToInt(List::size).sum();
                listener.onLog("  银行账户信息：" + allBankAccounts.size() + " 人，共 " + totalAccounts + " 个账户\n");
                for (Map.Entry<String, List<BankAccountInfo>> entry : allBankAccounts.entrySet()) {
                    listener.onLog("    " + entry.getKey() + " → " + entry.getValue().size() + " 个账户\n");
                }
            }
            listener.onLog("银行账户信息解析完成\n");
        } catch (Exception e) {
            listener.onLog("银行账户信息解析失败：" + e.getMessage() + "\n");
            log.warning("银行账户信息解析失败: " + e.getMessage());
        }
    }

    /**
     * 解析市场监管"企业登记信息"中的主要人员与自然人出资 Sheet → 企业粒度的人企任职关系。
     * 供「关联企业 / 关联自然人」双向索引使用。
     */
    public void scanCompanyAffiliations(ProgressListener listener) {
        List<File> dirs = getEffectiveCaseDirs();
        if (dirs.isEmpty()) {
            return;
        }
        listener.onProgress(58, "解析人企任职关系...");
        listener.onLog("开始解析人企任职关系（主要人员 / 自然人出资）...\n");
        try {
            BusinessRegistrationParser parser = new BusinessRegistrationParser();
            Map<String, CompanyAffiliation> merged = new LinkedHashMap<>();

            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs == null) continue;

                for (File subDir : subDirs) {
                    if (!parser.canParse(subDir)) continue;
                    for (CompanyAffiliation a : parser.parseAffiliations(subDir)) {
                        String key = a.getCompanyName() + "|" + a.getPersonName() + "|"
                                + a.getRole() + "|" + a.getDetail();
                        merged.putIfAbsent(key, a);
                    }
                }
            }

            resultStore.setParsedAffiliations(new ArrayList<>(merged.values()));
            listener.onLog("  人企任职关系：" + merged.size() + " 条\n");

            // 法人股东（企业持股企业）
            Map<String, CompanyAffiliation> corpShareholders = new LinkedHashMap<>();
            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs == null) continue;
                for (File subDir : subDirs) {
                    if (!parser.canParse(subDir)) continue;
                    for (CompanyAffiliation a : parser.parseCompanyShareholders(subDir)) {
                        String key = a.getCompanyName() + "|" + a.getPersonName() + "|" + a.getDetail();
                        corpShareholders.putIfAbsent(key, a);
                    }
                }
            }
            resultStore.setParsedCompanyShareholders(new ArrayList<>(corpShareholders.values()));
            if (!corpShareholders.isEmpty()) {
                listener.onLog("  法人股东关系：" + corpShareholders.size() + " 条\n");
            }
        } catch (Exception e) {
            listener.onLog("  人企任职关系解析失败：" + e.getMessage() + "\n");
        }
    }

    /**
     * 解析市场监管"统一社会信用代码（定向查询）"数据源 → 企业登记信息
     * 供综合概览的企业主体信息卡使用（法定代表人、注册资本、成立日期、经营范围等）
     */
    public void scanCompanyRegistrations(ProgressListener listener) {
        List<File> dirs = getEffectiveCaseDirs();
        if (dirs.isEmpty()) {
            return;
        }
        listener.onProgress(57, "解析企业登记信息...");
        listener.onLog("开始解析企业登记信息（统一社会信用代码）...\n");
        try {
            BusinessRegistrationParser parser = new BusinessRegistrationParser();
            Map<String, CompanyRegistration> merged = new LinkedHashMap<>();
            boolean matched = false;

            for (File caseRoot : dirs) {
                if (!caseRoot.isDirectory()) continue;
                File[] subDirs = caseRoot.listFiles(File::isDirectory);
                if (subDirs == null) continue;

                for (File subDir : subDirs) {
                    if (parser.canParse(subDir)) {
                        matched = true;
                        Map<String, CompanyRegistration> regs = parser.parseCompanyRegistrations(subDir);
                        for (Map.Entry<String, CompanyRegistration> entry : regs.entrySet()) {
                            CompanyRegistration existing = merged.get(entry.getKey());
                            if (existing == null) {
                                merged.put(entry.getKey(), entry.getValue());
                            } else {
                                existing.mergeFrom(entry.getValue());
                            }
                        }
                    }
                }
            }

            resultStore.setCompanyRegistrationMap(merged);
            if (!merged.isEmpty()) {
                listener.onLog("  企业登记信息：" + merged.size() + " 家\n");
                for (CompanyRegistration reg : merged.values()) {
                    listener.onLog("    " + reg.getName()
                            + (reg.getLegalRep() != null && !reg.getLegalRep().isEmpty()
                                ? "（法定代表人：" + reg.getLegalRep() + "）" : "") + "\n");
                }
            } else {
                listener.onLog(matched
                        ? "  企业登记信息：已采集，未解析到记录（请核查表格格式）\n"
                        : "  企业登记信息：未采集（未找到统一社会信用代码（定向查询）目录）\n");
            }
            listener.onLog("企业登记信息解析完成\n");
        } catch (Exception e) {
            listener.onLog("企业登记信息解析失败：" + e.getMessage() + "\n");
            log.warning("企业登记信息解析失败: " + e.getMessage());
        }
    }

    /**
     * 地址碰撞分析：发现同住址关系和地址不一致情况
     */
    public void analyzeAddressCollisions(File caseDir, ProgressListener listener) {
        if (caseDir == null || !caseDir.isDirectory()) {
            listener.onLog("未设置线索目录，跳过地址交集分析\n");
            return;
        }
        listener.onProgress(60, "地址交集分析...");
        listener.onLog("开始地址交集分析...\n");
        try {
            List<PersonInfo> allPersons = resultStore.getAllPersons();
            Map<String, PersonInfo> allPersonsMap = new LinkedHashMap<>();
            if (allPersons != null) {
                for (PersonInfo p : allPersons) {
                    allPersonsMap.put(p.getName(), p);
                }
            }

            List<PropertyRecord> properties = resultStore.getPropertyRecords();
            List<VehicleRecord> vehicles = resultStore.getVehicleRecords();

            AddressAnalyzer analyzer = new AddressAnalyzer();

            // 1. 地址提取（人员多时属性字段达百万级，为主要耗时步骤，已并行化）
            listener.onProgress(60, "地址交集分析：提取地址数据...");
            List<AddressAnalyzer.AddressEntry> allEntries =
                    analyzer.extractAllAddresses(allPersonsMap, properties, vehicles);

            // 1.1 企业注册地址（市场监管统一社会信用代码定向查询）汇入地址池：
            // 多家关联企业注册在同一地址是空壳/关联识别的关键证据
            int companyAddrCount = 0;
            Map<String, CompanyRegistration> companyRegs = resultStore.getCompanyRegistrationMap();
            if (companyRegs != null && !companyRegs.isEmpty()) {
                allEntries = new ArrayList<>(allEntries);
                for (CompanyRegistration reg : companyRegs.values()) {
                    if (reg.getAddress() != null && !reg.getAddress().trim().isEmpty()) {
                        allEntries.add(new AddressAnalyzer.AddressEntry(
                                reg.getName(), reg.getAddress().trim(), "市场监管", "企业注册地址"));
                        companyAddrCount++;
                    }
                }
            }
            listener.onLog("  提取地址条目：" + allEntries.size() + " 条"
                    + (companyAddrCount > 0 ? "（含企业注册地址 " + companyAddrCount + " 条）" : "") + "\n");

            // 2. 地址交集分析（按归一化地址分组比对）
            listener.onProgress(61, "地址交集分析：分组比对（共" + allEntries.size() + "条地址）...");
            AddressAnalyzer.AddressCollisionAnalysisResult collisionResult =
                    analyzer.analyzeCollisionEntries(allEntries);
            resultStore.setAddressCollisions(collisionResult.collisions);
            listener.onLog("  地址交集：发现 " + collisionResult.collisions.size() + " 处共用地址\n");
            for (AddressAnalyzer.AddressCollisionResult c : collisionResult.collisions) {
                listener.onLog("    " + c.displayAddress + " → " + String.join("、", c.personNames) + "\n");
            }

            // 2. 地址一致性校验
            List<AddressAnalyzer.AddressInconsistency> inconsistencies =
                    analyzer.checkAddressConsistency(allPersonsMap, properties);
            resultStore.setAddressInconsistencies(inconsistencies);
            if (!inconsistencies.isEmpty()) {
                listener.onLog("  地址不一致：" + inconsistencies.size() + " 人\n");
                for (AddressAnalyzer.AddressInconsistency inc : inconsistencies) {
                    listener.onLog("    " + inc.personName + ": 声明地址与房产坐落不匹配\n");
                }
            }

            // 3. 将"同住址"关系合并到多源关系
            if (collisionResult.relationships != null && !collisionResult.relationships.isEmpty()) {
                List<RelationshipInfo> existingRels = resultStore.getMultiSourceRelationships();
                if (existingRels == null) {
                    existingRels = new ArrayList<>();
                    resultStore.setMultiSourceRelationships(existingRels);
                }
                existingRels.addAll(collisionResult.relationships);
                listener.onLog("  已将 " + collisionResult.relationships.size() + " 条同住址关系合并到多源关系\n");
            }

            listener.onLog("地址交集分析完成\n");
        } catch (Exception e) {
            listener.onLog("地址交集分析失败：" + e.getMessage() + "\n");
            log.warning("地址交集分析失败: " + e.getMessage());
        }
    }

    /**
     * 车牌碰撞分析：把车辆登记、同车违章、机动车违章信息的号牌合并，按车牌分组，
     * 只保留关联到两个及以上不同人的车牌（口径参照地址碰撞）。
     */
    public void analyzePlateCollisions(File caseDir, ProgressListener listener) {
        listener.onProgress(62, "车牌碰撞分析...");
        listener.onLog("开始车牌碰撞分析...\n");
        try {
            List<PlateCollisionAnalyzer.PlateEntry> entries = new ArrayList<>();

            // 1. 车辆登记（公安部机动车）：所有人 + 号牌
            List<VehicleRecord> vehicles = resultStore.getVehicleRecords();
            if (vehicles != null) {
                for (VehicleRecord v : vehicles) {
                    PlateCollisionAnalyzer.PlateEntry vehicleEntry = new PlateCollisionAnalyzer.PlateEntry(
                            v.getOwnerName(), v.getPlateNumber(), v.getPlateType(),
                            "公安部机动车", "车辆登记", "", "", "", "", false);
                    vehicleEntry.registerDate = v.getRegisterDate();
                    entries.add(vehicleEntry);
                }
            }

            // 2. 同车违章：一条关系同时关联主体与同车人，两边都记到同一个车牌上
            int sameCarRows = 0;
            List<RelationshipInfo> relations = resultStore.getMultiSourceRelationships();
            if (relations != null) {
                for (RelationshipInfo rel : relations) {
                    if (rel.getRelationshipType() == null || !rel.getRelationshipType().contains("同车违章")) continue;
                    String plate = rel.getPlateNumber();
                    if (plate == null || plate.trim().isEmpty()) plate = detailOf(rel, "车号牌");
                    if (plate == null || plate.trim().isEmpty()) continue;
                    String time = detailOf(rel, "违法时间");
                    String location = firstNonEmpty(detailOf(rel, "违法地点"), detailOf(rel, "违法地址"));
                    String org = detailOf(rel, "处理机关");
                    String code = detailOf(rel, "违法行为");
                    sameCarRows++;
                    entries.add(new PlateCollisionAnalyzer.PlateEntry(
                            rel.getFromPerson(), plate, rel.getPlateType(),
                            "同车违章", "同车违章", time, location, org, code, true));
                    entries.add(new PlateCollisionAnalyzer.PlateEntry(
                            rel.getToPerson(), plate, rel.getPlateType(),
                            "同车违章", "同车违章", time, location, org, code, true));
                }
            }

            // 3. 机动车违章信息：当事人 + 号牌（违法行为代码原样保留）
            List<File> dirs = getEffectiveCaseDirs();
            if (dirs.isEmpty() && caseDir != null) {
                dirs = Collections.singletonList(caseDir);
            }
            int violationRows = 0;
            for (File root : dirs) {
                if (!root.isDirectory()) continue;
                for (com.bankflow.model.TrafficViolationRecord record
                        : com.bankflow.io.multisource.TrafficViolationParser.parseViolations(root)) {
                    violationRows++;
                    entries.add(new PlateCollisionAnalyzer.PlateEntry(
                            record.getPersonName(), record.getPlateNumber(), record.getPlateType(),
                            "机动车违章信息", "机动车违章", record.getViolationTime(),
                            record.getViolationAddress(), record.getProcessOrg(),
                            record.getViolationCode(), true));
                }
            }

            PlateCollisionAnalyzer.PlateCollisionAnalysisResult result =
                    new PlateCollisionAnalyzer().analyze(entries);
            resultStore.setPlateEntries(result.entries);
            resultStore.setPlateCollisions(result.collisions);

            listener.onLog("  车牌关联：车辆登记 " + (vehicles != null ? vehicles.size() : 0)
                    + " 条、同车违章 " + sameCarRows + " 条、机动车违章 " + violationRows + " 条\n");
            listener.onLog("  车牌碰撞：发现 " + result.collisions.size() + " 个车牌关联两个及以上人员\n");
            for (PlateCollisionAnalyzer.PlateCollisionResult c : result.collisions) {
                listener.onLog("    " + c.displayPlate + " → " + String.join("、", c.personNames)
                        + "（违法 " + c.violationCount + " 次）\n");
            }
            listener.onLog("车牌碰撞分析完成\n");
        } catch (Exception e) {
            listener.onLog("车牌碰撞分析失败：" + e.getMessage() + "\n");
            log.warning("车牌碰撞分析失败: " + e.getMessage());
        }
    }

    /** 读取关系详情中的字符串值 */
    private static String detailOf(RelationshipInfo rel, String key) {
        if (rel == null || rel.getDetails() == null) return "";
        Object value = rel.getDetails().get(key);
        if (value == null) return "";
        String s = String.valueOf(value).trim();
        return "null".equalsIgnoreCase(s) ? "" : s;
    }

    private static String firstNonEmpty(String a, String b) {
        return (a != null && !a.isEmpty()) ? a : (b != null ? b : "");
    }
}
