package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.util.BankFlowLogger;

import java.io.File;
import java.util.*;

/**
 * 案件目录扫描索引（单轮分析生命周期）。
 *
 * 职责：
 * 1. 每个分析批次只遍历一次目录，按解析器 {@link DataSourceParser#getKey()} 归类匹配到的目录；
 * 2. 多源人物/关系/采集状态按同一次匹配结果单次解析产出，供 MultiSourceIntegrationService 复用；
 * 3. 提供按数据源 key 取目录、取解析器、取共享解析缓存的入口，MIS 各数据源步骤直接消费索引，
 *    不再各自 listFiles 与反复反推目录类型。
 *
 * 解析器与缓存上下文来自构造时传入的 CaseScanner，保证整轮分析共用同一批解析器实例。
 * 每轮分析新建一个索引；异常兜底路径仍由 CaseScanner.scanExcluding 承担。
 */
public final class CaseScanIndex {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(CaseScanIndex.class);

    /** 目录与解析器的匹配结果（保持目录遍历顺序） */
    public static final class DirectoryMatch {
        private final File caseRoot;
        private final File directory;
        private final DataSourceParser parser;

        DirectoryMatch(File caseRoot, File directory, DataSourceParser parser) {
            this.caseRoot = caseRoot;
            this.directory = directory;
            this.parser = parser;
        }

        public File getCaseRoot() {
            return caseRoot;
        }

        public File getDirectory() {
            return directory;
        }

        public DataSourceParser getParser() {
            return parser;
        }

        public DataSourceKey getKey() {
            return parser.getKey();
        }
    }

    /** 单批次的扫描结果 */
    public static final class ScanResult {
        public final List<PersonInfo> persons = new ArrayList<>();
        public final List<RelationshipInfo> relationships = new ArrayList<>();
        /** 各数据源采集状态：数据源 → 状态（已采集有数据/已采集为空/未采集/解析失败） */
        public final Map<DataSourceKey, DataSourceStatus> sourceStatuses = new LinkedHashMap<>();
    }

    private final CaseScanner scanner;
    private final List<File> caseDirs;
    private final Map<File, List<DirectoryMatch>> matchesByRoot = new LinkedHashMap<>();
    private final Map<File, Set<String>> bankFlowExcludeByRoot = new LinkedHashMap<>();
    private final Set<File> unreadableRoots = new HashSet<>();
    private final Map<File, ScanResult> scanResultsByRoot = new LinkedHashMap<>();
    private final FamilyAssetParser familyAssets;

    public CaseScanIndex(CaseScanner scanner, List<File> caseDirs) {
        this.scanner = scanner;
        this.caseDirs = caseDirs == null ? Collections.<File>emptyList() : new ArrayList<>(caseDirs);
        this.familyAssets = new FamilyAssetParser(scanner.getParseContext());
        build();
    }

    /** 单遍遍历：每个批次只 listFiles 一次，记录目录→解析器匹配与需排除的银行流水目录名 */
    private void build() {
        List<DataSourceParser> parsers = scanner.getParsers();
        for (File root : caseDirs) {
            List<DirectoryMatch> matches = new ArrayList<>();
            Set<String> bankFlowDirs = new HashSet<>();
            if (root == null || !root.isDirectory()) {
                matchesByRoot.put(root, matches);
                bankFlowExcludeByRoot.put(root, bankFlowDirs);
                continue;
            }
            File[] subDirs = root.listFiles(File::isDirectory);
            if (subDirs == null) {
                unreadableRoots.add(root);
            } else {
                for (File subDir : subDirs) {
                    String name = subDir.getName();
                    // 银行流水目录已由银行流水分析单独处理，多源扫描时排除（按名称，与原口径一致）
                    if (name.contains("银行") && name.contains("流水")) {
                        bankFlowDirs.add(name);
                    }
                    for (DataSourceParser parser : parsers) {
                        if (parser.canParse(subDir)) {
                            matches.add(new DirectoryMatch(root, subDir, parser));
                            break; // 一个目录只匹配一个解析器
                        }
                    }
                }
            }
            matchesByRoot.put(root, matches);
            bankFlowExcludeByRoot.put(root, bankFlowDirs);
        }
    }

    public List<File> getCaseDirs() {
        return Collections.unmodifiableList(caseDirs);
    }

    public CaseScanner scanner() {
        return scanner;
    }

    /** 按数据源取全部批次匹配到的目录（保持遍历顺序） */
    public List<DirectoryMatch> matches(DataSourceKey key) {
        List<DirectoryMatch> all = new ArrayList<>();
        for (File root : caseDirs) {
            all.addAll(matches(root, key));
        }
        return all;
    }

    /** 按批次取全部匹配结果（遍历顺序） */
    public List<DirectoryMatch> matches(File caseRoot) {
        List<DirectoryMatch> rootMatches = matchesByRoot.get(caseRoot);
        return rootMatches != null ? rootMatches : Collections.<DirectoryMatch>emptyList();
    }

    /** 按批次 + 数据源取匹配到的目录 */
    public List<DirectoryMatch> matches(File caseRoot, DataSourceKey key) {
        List<DirectoryMatch> rootMatches = matchesByRoot.get(caseRoot);
        if (rootMatches == null || rootMatches.isEmpty()) return Collections.emptyList();
        List<DirectoryMatch> result = new ArrayList<>();
        for (DirectoryMatch match : rootMatches) {
            if (match.getKey() == key) result.add(match);
        }
        return result;
    }

    /** 该批次下需在多源扫描中排除的银行流水目录名（与扫描索引同一次遍历得出） */
    public Set<String> bankFlowExcludeDirs(File caseRoot) {
        Set<String> dirs = bankFlowExcludeByRoot.get(caseRoot);
        return dirs != null ? dirs : Collections.<String>emptySet();
    }

    /** 按数据源 key 取本轮共用的解析器实例 */
    public DataSourceParser parser(DataSourceKey key) {
        return scanner.getParser(key);
    }

    /** 本轮共用的房产/车辆文件级解析器（与 PropertyParser 共享同一份按文件缓存） */
    public FamilyAssetParser familyAssets() {
        return familyAssets;
    }

    /**
     * 单批次多源扫描：人物 + 关系 + 采集状态。
     * 同一批次只扫描一次，结果按批次缓存供同轮后续步骤复用。
     */
    public ScanResult scanMultiSource(File caseRoot) {
        ScanResult cached = scanResultsByRoot.get(caseRoot);
        if (cached != null) return cached;

        ScanResult result = new ScanResult();
        if (unreadableRoots.contains(caseRoot)) {
            // 原 scanBoth 在根目录不可列出时直接返回空结果（不产出状态）
            scanResultsByRoot.put(caseRoot, result);
            return result;
        }

        log.info("[CaseScanIndex] 开始单次扫描（人物+关系）...");
        Set<String> timed = new HashSet<>();
        Map<String, PersonInfo> personMap = new LinkedHashMap<>();
        Set<String> excludeDirs = bankFlowExcludeDirs(caseRoot);

        for (DirectoryMatch match : matches(caseRoot)) {
            File subDir = match.getDirectory();
            if (excludeDirs.contains(subDir.getName())) {
                log.info("[CaseScanner] 跳过目录: " + subDir.getName());
                continue;
            }
            DataSourceParser parser = match.getParser();
            log.info("[CaseScanner] 单次扫描: " + parser.getDataSourceName() + " → " + subDir.getName());
            timed.add(parser.getKey().getCode());
            long startNanos = System.nanoTime();
            int personRows = 0;
            int relationshipRows = 0;
            String parseError = null;
            try {
                DataSourceParser.ParseResult one = parser.parseAll(subDir);
                List<PersonInfo> persons = one.getPersons();
                List<RelationshipInfo> relationships = one.getRelationships();
                personRows = persons.size();
                relationshipRows = relationships.size();
                result.relationships.addAll(relationships);

                for (PersonInfo person : persons) {
                    String key = CaseScanner.getPersonKey(person);
                    PersonInfo existing = personMap.get(key);
                    if (existing != null) {
                        existing.merge(person);
                    } else {
                        personMap.put(key, person);
                    }
                }
            } catch (Exception e) {
                parseError = e.getMessage();
                log.warning("[CaseScanner] 单次扫描失败: " + subDir.getName() + " - " + e.getMessage());
            }

            int files = CaseScanner.countDataFiles(subDir);
            CaseScanner.mergeStatus(result.sourceStatuses, parser, files, personRows + relationshipRows, parseError);
            // 合并模式下一次解析的总耗时记在 relations 行；persons 行 ms=0 表示复用同一次解析
            CaseScanner.logTiming("relations", parser, startNanos, files, relationshipRows);
            CaseScanner.logTiming("persons", parser, 0, files, personRows);
        }

        List<DataSourceParser> parsers = scanner.getParsers();
        CaseScanner.logMissingTimings(parsers, "relations", timed);
        CaseScanner.logMissingTimings(parsers, "persons", timed);
        for (DataSourceParser parser : parsers) {
            DataSourceKey type = parser.getKey();
            if (!result.sourceStatuses.containsKey(type)) {
                result.sourceStatuses.put(type,
                        DataSourceStatus.notCollected(type, "未匹配到目录"));
            }
        }
        result.persons.addAll(personMap.values());
        log.info("[CaseScanIndex] 单次扫描完成: " + result.persons.size() + " 人, "
                + result.relationships.size() + " 条关系");
        scanResultsByRoot.put(caseRoot, result);
        return result;
    }
}
