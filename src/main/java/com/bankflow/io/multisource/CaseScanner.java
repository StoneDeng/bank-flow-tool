package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceStatus;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.util.BankFlowLogger;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 线索目录扫描器
 * 扫描线索目录，自动识别子目录类型，调用对应解析器提取人物信息
 */
public class CaseScanner {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(CaseScanner.class);
    
    private List<DataSourceParser> parsers;

    public CaseScanner() {
        this.parsers = new ArrayList<>();
        // 通过 ServiceLoader 自动发现解析器：新增数据源只需实现接口并在
        // META-INF/services/com.bankflow.io.multisource.DataSourceParser 中登记，无需改本类
        for (DataSourceParser parser : ServiceLoader.load(DataSourceParser.class, CaseScanner.class.getClassLoader())) {
            parsers.add(parser);
        }
        if (parsers.isEmpty()) {
            log.error("[CaseScanner] 未发现任何 DataSourceParser，请检查 META-INF/services 配置");
        } else {
            log.info("[CaseScanner] 已加载 " + parsers.size() + " 个数据源解析器: "
                    + parsers.stream().map(DataSourceParser::getDataSourceName).collect(Collectors.toList()));
        }
    }

    /**
     * 扫描线索目录，提取所有人物信息
     * @param caseDir 线索根目录
     * @return 去重合并后的人物列表
     */
    public List<PersonInfo> scan(File caseDir) {
        if (caseDir == null || !caseDir.isDirectory()) {
            log.warning("[CaseScanner] 无效的线索目录: " + caseDir);
            return Collections.emptyList();
        }
    
        log.info("[CaseScanner] 开始扫描线索目录: " + caseDir.getAbsolutePath());
        Map<String, PersonInfo> personMap = new LinkedHashMap<>();
        int scannedDirs = 0;
        int totalPersons = 0;
    
        // 遍历线索目录下的所有子目录
        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) {
            return Collections.emptyList();
        }
    
        for (File subDir : subDirs) {
            // 查找匹配的解析器
            for (DataSourceParser parser : parsers) {
                if (parser.canParse(subDir)) {
                    scannedDirs++;
                    log.info("[CaseScanner] 匹配到解析器: " + parser.getDataSourceName() + 
                                     " → " + subDir.getName());
                    try {
                        List<PersonInfo> persons = parser.parse(subDir);
                        log.info("[CaseScanner]   解析出 " + persons.size() + " 个人物");
                            
                        // 合并到总列表（去重）
                        for (PersonInfo person : persons) {
                            String key = getPersonKey(person);
                            PersonInfo existing = personMap.get(key);
                            if (existing != null) {
                                existing.merge(person);
                            } else {
                                personMap.put(key, person);
                            }
                        }
                    } catch (Exception e) {
                        log.warning("[CaseScanner] 解析目录失败: " + subDir.getName() + 
                                         " - " + e.getMessage());
                        // 继续处理其他目录，不中断
                    }
                    break; // 一个目录只匹配一个解析器
                }
            }
        }
    
        totalPersons = personMap.size();
        log.info("[CaseScanner] 扫描完成: " + scannedDirs + " 个目录, " + 
                         totalPersons + " 个人物");
    
        return new ArrayList<>(personMap.values());
    }

    /**
     * 扫描线索目录，提取指定目标人员的关系信息
     * @param caseDir 案件根目录
     * @param targetName 目标人员姓名
     * @param excludeDirs 排除的子目录（如银行流水目录）
     * @return 关系列表
     */
    public List<RelationshipInfo> scanRelationships(File caseDir, Set<String> excludeDirs) {
        List<RelationshipInfo> relationships = new ArrayList<>();
        if (caseDir == null || !caseDir.isDirectory()) {
            return relationships;
        }

        log.info("[CaseScanner] 开始扫描多源关系...");
        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) return relationships;

        Set<String> timed = new HashSet<>();
        for (File subDir : subDirs) {
            // 排除指定目录
            if (excludeDirs != null && excludeDirs.contains(subDir.getName())) {
                log.info("[CaseScanner] 跳过目录: " + subDir.getName());
                continue;
            }

            for (DataSourceParser parser : parsers) {
                if (parser.canParse(subDir)) {
                    log.info("[CaseScanner] 扫描关系: " + parser.getDataSourceName() + " → " + subDir.getName());
                    timed.add(sourceType(parser));
                    long startNanos = System.nanoTime();
                    int rows = 0;
                    try {
                        List<RelationshipInfo> rels = parser.parseRelationships(subDir);
                        rows = rels.size();
                        relationships.addAll(rels);
                    } catch (Exception e) {
                        log.warning("[CaseScanner] 关系扫描失败: " + subDir.getName() + " - " + e.getMessage());
                    }
                    logTiming("relations", parser, startNanos, countDataFiles(subDir), rows);
                    break;
                }
            }
        }

        logMissingTimings("relations", timed);
        log.info("[CaseScanner] 关系扫描完成: " + relationships.size() + " 条关系");
        return relationships;
    }

    /**
     * 单次遍历目录，每个文件只解析一次，同时产出人物与关系。
     * 目录/文件遍历规则、排除目录、人物去重规则与原有两阶段扫描完全一致。
     */
    public ScanResult scanBoth(File caseDir, Set<String> excludeDirs) {
        ScanResult result = new ScanResult();
        if (caseDir == null || !caseDir.isDirectory()) {
            return result;
        }

        log.info("[CaseScanner] 开始单次扫描（人物+关系）...");
        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) return result;

        Set<String> timed = new HashSet<>();
        Map<String, PersonInfo> personMap = new LinkedHashMap<>();

        for (File subDir : subDirs) {
            if (excludeDirs != null && excludeDirs.contains(subDir.getName())) {
                log.info("[CaseScanner] 跳过目录: " + subDir.getName());
                continue;
            }

            for (DataSourceParser parser : parsers) {
                if (!parser.canParse(subDir)) continue;

                log.info("[CaseScanner] 单次扫描: " + parser.getDataSourceName() + " → " + subDir.getName());
                timed.add(sourceType(parser));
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
                        String key = getPersonKey(person);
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

                int files = countDataFiles(subDir);
                mergeStatus(result.sourceStatuses, parser, files, personRows + relationshipRows, parseError);
                // 合并模式下一次解析的总耗时记在 relations 行；persons 行 ms=0 表示复用同一次解析
                logTiming("relations", parser, startNanos, files, relationshipRows);
                logTiming("persons", parser, 0, files, personRows);
                break;
            }
        }

        logMissingTimings("relations", timed);
        logMissingTimings("persons", timed);
        for (DataSourceParser parser : parsers) {
            String type = sourceType(parser);
            if (!result.sourceStatuses.containsKey(type)) {
                result.sourceStatuses.put(type,
                        DataSourceStatus.notCollected(type, sourceLabel(parser), "未匹配到目录"));
            }
        }
        result.persons.addAll(personMap.values());
        log.info("[CaseScanner] 单次扫描完成: " + result.persons.size() + " 人, "
                + result.relationships.size() + " 条关系");
        return result;
    }

    /** 单次扫描结果 */
    public static final class ScanResult {
        public final List<PersonInfo> persons = new ArrayList<>();
        public final List<RelationshipInfo> relationships = new ArrayList<>();
        /** 各数据源采集状态：source_type → 状态（已采集有数据/已采集为空/未采集/解析失败） */
        public final Map<String, DataSourceStatus> sourceStatuses = new LinkedHashMap<>();
    }

    /** 按数据源合并采集状态，同类型多批次累加文件数/记录数 */
    private static void mergeStatus(Map<String, DataSourceStatus> target, DataSourceParser parser,
                                    int files, int rows, String parseError) {
        String type = sourceType(parser);
        DataSourceStatus incoming = parseError != null
                ? DataSourceStatus.parseFailed(type, sourceLabel(parser), files, parseError)
                : DataSourceStatus.collected(type, sourceLabel(parser), files, rows);
        DataSourceStatus existing = target.get(type);
        if (existing == null) {
            target.put(type, incoming);
        } else {
            existing.merge(incoming);
        }
    }

    /** 数据源中文名（用于界面/报告展示） */
    private static String sourceLabel(DataSourceParser parser) {
        switch (sourceType(parser)) {
            case "same_car": return "同车违章";
            case "traffic_violation": return "机动车违章信息";
            case "railway": return "铁路同行";
            case "flight": return "航空同行";
            case "tax": return "国税申报";
            case "property": return "房产登记";
            case "vehicle": return "车辆登记";
            case "credit": return "征信报告";
            case "entry_exit": return "出入境";
            case "business": return "企业登记";
            case "express": return "快递";
            case "household": return "户籍";
            case "bank_account": return "银行账户信息";
            default: return parser.getDataSourceName();
        }
    }

    /**
     * 输出固定格式的逐数据源计时日志，便于 grep：
     * [TIMING] multisource.<source_type> ms=<毫秒> files=<文件数> rows=<记录数> phase=<relations|persons>
     */
    private static void logTiming(String phase, DataSourceParser parser,
                                  long startNanos, int files, int rows) {
        long ms = startNanos <= 0 ? 0 : (System.nanoTime() - startNanos) / 1_000_000L;
        log.info("[TIMING] multisource." + sourceType(parser) + " ms=" + ms
                + " files=" + files + " rows=" + rows + " phase=" + phase);
    }

    /** 本阶段未被调用的数据源补一条 ms=0 files=0，便于对比哪些类型没有数据 */
    private void logMissingTimings(String phase, Set<String> timed) {
        for (DataSourceParser parser : parsers) {
            if (!timed.contains(sourceType(parser))) {
                logTiming(phase, parser, 0, 0, 0);
            }
        }
    }

    /** 统计目录下 Excel 数据文件数（单层 listFiles，不递归、不重新解析） */
    private static int countDataFiles(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase();
            if (n.endsWith(".xlsx") || n.endsWith(".xls")) count++;
        }
        return count;
    }

    /** 固定的 source_type 名称，保证日志可 grep、不随类名变动 */
    private static String sourceType(DataSourceParser parser) {
        if (parser instanceof SameCarViolationParser) return "same_car";
        if (parser instanceof TrafficViolationParser) return "traffic_violation";
        if (parser instanceof RailwayCompanionParser) return "railway";
        if (parser instanceof FlightCompanionParser) return "flight";
        if (parser instanceof TaxInfoParser) return "tax";
        if (parser instanceof PropertyParser) return "property";
        if (parser instanceof VehicleParser) return "vehicle";
        if (parser instanceof CreditReportParser) return "credit";
        if (parser instanceof EntryExitCompanionParser) return "entry_exit";
        if (parser instanceof BusinessRegistrationParser) return "business";
        if (parser instanceof ExpressDeliveryParser) return "express";
        if (parser instanceof HouseholdRegistrationParser) return "household";
        if (parser instanceof BankAccountInfoParser) return "bank_account";
        return parser.getClass().getSimpleName();
    }

    /**
     * 扫描线索目录，提取所有人物信息（排除指定目录）
     * @param caseDir 案件根目录
     * @param excludeDirs 排除的子目录名称集合
     * @return 去重合并后的人物列表
     */
    public List<PersonInfo> scanExcluding(File caseDir, Set<String> excludeDirs) {
        if (caseDir == null || !caseDir.isDirectory()) {
            return Collections.emptyList();
        }

        log.info("[CaseScanner] 扫描全量人物（排除: " + excludeDirs + "）");
        Map<String, PersonInfo> personMap = new LinkedHashMap<>();

        File[] subDirs = caseDir.listFiles(File::isDirectory);
        if (subDirs == null) return Collections.emptyList();

        Set<String> timed = new HashSet<>();
        for (File subDir : subDirs) {
            if (excludeDirs != null && excludeDirs.contains(subDir.getName())) {
                continue;
            }

            for (DataSourceParser parser : parsers) {
                if (parser.canParse(subDir)) {
                    timed.add(sourceType(parser));
                    long startNanos = System.nanoTime();
                    int rows = 0;
                    try {
                        List<PersonInfo> persons = parser.parse(subDir);
                        rows = persons.size();
                        for (PersonInfo person : persons) {
                            String key = getPersonKey(person);
                            PersonInfo existing = personMap.get(key);
                            if (existing != null) {
                                existing.merge(person);
                            } else {
                                personMap.put(key, person);
                            }
                        }
                    } catch (Exception e) {
                        log.warning("[CaseScanner] 解析失败: " + subDir.getName() + " - " + e.getMessage());
                    }
                    logTiming("persons", parser, startNanos, countDataFiles(subDir), rows);
                    break;
                }
            }
        }

        logMissingTimings("persons", timed);
        log.info("[CaseScanner] 全量人物扫描完成: " + personMap.size() + " 人");
        return new ArrayList<>(personMap.values());
    }

    /**
     * 获取人物唯一键（用于去重）
     * 优先用身份证号，其次用姓名
     */
    private String getPersonKey(PersonInfo person) {
        if (person.getIdCard() != null && !person.getIdCard().isEmpty()) {
            return "ID:" + person.getIdCard();
        }
        return "NAME:" + person.getName();
    }

    /**
     * 获取已注册的解析器列表（用于调试/扩展）
     */
    public List<DataSourceParser> getParsers() {
        return Collections.unmodifiableList(parsers);
    }
}
