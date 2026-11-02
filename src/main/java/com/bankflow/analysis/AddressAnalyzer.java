package com.bankflow.analysis;

import com.bankflow.model.PersonInfo;
import com.bankflow.model.PropertyRecord;
import com.bankflow.model.RelationshipInfo;
import com.bankflow.model.VehicleRecord;

import java.util.*;

/**
 * 地址碰撞分析器
 * 从多源数据中提取地址，归一化后碰撞发现"同住址"关系，
 * 同时校验个人地址与房产坐落的一致性。
 */
public class AddressAnalyzer {

    // ==================== 数据模型 ====================

    public static class AddressEntry {
        public String personName;
        public String originalAddress;  // 原始地址（展示用）
        public String source;           // 数据来源
        public String addressType;      // 地址类型（通讯地址/户籍地址/企业住所/房产坐落等）

        public AddressEntry(String personName, String originalAddress, String source, String addressType) {
            this.personName = personName;
            this.originalAddress = originalAddress;
            this.source = source;
            this.addressType = addressType;
        }
    }

    public static class AddressCollisionResult {
        public String normalizedAddress;   // 归一化地址
        public String displayAddress;      // 展示用地址（取最长的原始地址）
        public List<AddressEntry> entries = new ArrayList<>();
        public Set<String> personNames = new LinkedHashSet<>();
        public Set<String> addressTypes = new LinkedHashSet<>();
        public Set<String> sources = new LinkedHashSet<>();
    }

    public static class AddressInconsistency {
        public String personName;
        public List<String> declaredAddresses = new ArrayList<>();  // 各源声明地址
        public List<String> propertyLocations = new ArrayList<>();  // 房产坐落
        public List<String> declaredSources = new ArrayList<>();    // 地址来源

        public AddressInconsistency(String personName) {
            this.personName = personName;
        }
    }

    // ==================== 地址归一化 ====================

    // 预编译正则（String.replaceAll 每次调用都会重新编译正则，在大规模地址归一化中开销巨大）
    private static final java.util.regex.Pattern SPACE_PATTERN =
            java.util.regex.Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]");
    private static final java.util.regex.Pattern LOU_PATTERN = java.util.regex.Pattern.compile("[楼層]");
    private static final java.util.regex.Pattern HAO_PATTERN = java.util.regex.Pattern.compile("[号室]");
    private static final java.util.regex.Pattern DONG_PATTERN = java.util.regex.Pattern.compile("[栋幢]");
    private static final java.util.regex.Pattern BRACKET_PATTERN =
            java.util.regex.Pattern.compile("[（）\\(\\)\\[\\]【】]");
    private static final java.util.regex.Pattern NULL_RESIDUE_PATTERN =
            java.util.regex.Pattern.compile("(?i)null");
    private static final java.util.regex.Pattern WHITESPACE_PATTERN =
            java.util.regex.Pattern.compile("\\s+");
    private static final java.util.regex.Pattern NAME_SPLIT_PATTERN =
            java.util.regex.Pattern.compile("[、,，/\\\\;；\\s]+");

    // 归一化结果缓存：同一地址经常重复出现（如房产坐落与多人关联），避免重复计算
    private static final Map<String, String> NORMALIZE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static String normalizeAddress(String addr) {
        if (addr == null) return "";
        String cached = NORMALIZE_CACHE.get(addr);
        if (cached != null) return cached;

        String s = addr.trim();
        if (s.isEmpty()) return "";
        // 去除空格、全角空格、零宽字符
        s = SPACE_PATTERN.matcher(s).replaceAll("");
        // 统一楼/层、号/室、栋/幢
        s = LOU_PATTERN.matcher(s).replaceAll("层");
        s = HAO_PATTERN.matcher(s).replaceAll("号");
        s = DONG_PATTERN.matcher(s).replaceAll("栋");
        // 去除括号
        s = BRACKET_PATTERN.matcher(s).replaceAll("");
        // 统一大小写（英文部分）
        s = s.toUpperCase();
        NORMALIZE_CACHE.put(addr, s);
        return s;
    }

    // ==================== 碰撞用的结构化归一化 ====================
    // 案卷实测同一处房子会有多种写法：「丰汇园2楼3门402」「丰汇园2楼3门402号」
    // 「北京市西城区丰汇园2楼3门402号」「北京市北京市西城区丰汇园小区2号楼3单元402」
    // 「西城区辟才胡同丰汇园2-3-402」「…二号楼三单元402室」。整串等值分组会把这些全部漏报，
    // 这里改为确定性的「楼盘名 + 门牌数字序列」归一，不做模糊打分：
    // 剥离行政区前缀与街巷噪声 → 中文数字转阿拉伯 → 只取楼盘名与数字序列作为 key。
    private static final java.util.regex.Pattern NATION_PREFIX_PATTERN =
            java.util.regex.Pattern.compile("^(中华人民共和国|中国)");
    // 行政区前缀：省/自治区/特别行政区/自治州/市/区/县/旗（1-8 个汉字）
    private static final java.util.regex.Pattern ADMIN_PREFIX_PATTERN =
            java.util.regex.Pattern.compile("^([\\u4e00-\\u9fa5]{1,8}?(?:自治区|自治州|特别行政区|省|市|区|县|旗))");
    // 街巷噪声（"辟才胡同""器材胡同"），街道名不影响门牌识别
    private static final java.util.regex.Pattern STREET_NOISE_PATTERN =
            java.util.regex.Pattern.compile("[\\u4e00-\\u9fa5]{1,10}(?:胡同|街道|大街|巷|弄)");
    // 楼盘后缀（"丰汇园小区" → "丰汇园"）
    private static final java.util.regex.Pattern COMPOUND_SUFFIX_PATTERN =
            java.util.regex.Pattern.compile("(小区|花园|公寓|大厦|家园|新村|新城|苑|院|里)");
    // 中文数字 + 楼层/单元结构词（"二号楼""三单元""四层"）
    private static final java.util.regex.Pattern CN_NUM_STRUCT_PATTERN =
            java.util.regex.Pattern.compile("([零一二三四五六七八九十百]+)(号楼|楼|单元|门|室|层|栋|幢)");
    private static final java.util.regex.Pattern DIGIT_PATTERN =
            java.util.regex.Pattern.compile("\\d+");
    // 地址中的标点（对门牌识别无意义）
    private static final java.util.regex.Pattern PUNCT_PATTERN =
            java.util.regex.Pattern.compile("[\\u3002\\uff0c\\uff1b\\uff1a\\u3001,.;:，；：、]");
    private static final java.util.regex.Pattern ADDRESS_LABEL_PATTERN =
            java.util.regex.Pattern.compile("^(地址|住址|户籍地址|居住地址|通讯地址|家庭住址|现住址)[：:]");

    private static final Map<String, String> CANONICAL_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 生成用于碰撞分组的结构化 key：楼盘名 + 门牌数字序列。
     * <p>例：上述 6 种写法都会收敛为 {@code "丰汇园|2-3-402"}；
     * 而「丰汇园2号楼4层3单元402」为 {@code "丰汇园|2-4-3-402"}，不会误判成同一处。
     * <p>楼盘名或门牌数字缺失时退回整串等值（前缀 "RAW|"），避免过度合并。
     */
    static String canonicalAddressKey(String addr) {
        if (addr == null) return "";
        String cached = CANONICAL_CACHE.get(addr);
        if (cached != null) return cached;

        String s = SPACE_PATTERN.matcher(addr.trim()).replaceAll("");
        s = BRACKET_PATTERN.matcher(s).replaceAll("");
        s = ADDRESS_LABEL_PATTERN.matcher(s).replaceAll("");
        s = PUNCT_PATTERN.matcher(s).replaceAll("");
        s = NATION_PREFIX_PATTERN.matcher(s).replaceAll("");
        s = convertChineseFloorNumbers(s);
        // 逐段剥离行政区前缀；「小区/社区/园区」不是行政区后缀，遇到即停止
        while (true) {
            java.util.regex.Matcher m = ADMIN_PREFIX_PATTERN.matcher(s);
            if (!m.find()) break;
            String segment = m.group(1);
            if (segment.contains("小区") || segment.contains("社区") || segment.contains("园区")) break;
            String rest = s.substring(m.end());
            if (rest.isEmpty()) break;
            s = rest;
        }
        s = STREET_NOISE_PATTERN.matcher(s).replaceAll("");
        s = NULL_RESIDUE_PATTERN.matcher(s).replaceAll("").trim();
        if (s.isEmpty()) {
            CANONICAL_CACHE.put(addr, "");
            return "";
        }

        List<String> digits = new ArrayList<>();
        int firstDigit = -1;
        java.util.regex.Matcher dm = DIGIT_PATTERN.matcher(s);
        while (dm.find()) {
            if (firstDigit < 0) firstDigit = dm.start();
            digits.add(dm.group());
        }
        String base = firstDigit >= 0 ? s.substring(0, firstDigit) : s;
        base = COMPOUND_SUFFIX_PATTERN.matcher(base).replaceAll("").trim();

        String key;
        if (digits.isEmpty() || base.length() < 2) {
            key = "RAW|" + s;
        } else {
            key = base + "|" + String.join("-", digits);
        }
        CANONICAL_CACHE.put(addr, key);
        return key;
    }

    /**
     * 把「二号楼/三单元/四层」这类中文数字门牌转成阿拉伯数字，其余文字原样保留
     */
    private static String convertChineseFloorNumbers(String s) {
        java.util.regex.Matcher m = CN_NUM_STRUCT_PATTERN.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int value = parseChineseNumber(m.group(1));
            String replacement = value > 0 ? String.valueOf(value) + m.group(2) : m.group(0);
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static int parseChineseNumber(String cn) {
        int total = 0;
        int current = 0;
        for (int i = 0; i < cn.length(); i++) {
            char c = cn.charAt(i);
            int digit;
            switch (c) {
                case '一': digit = 1; break;
                case '二': digit = 2; break;
                case '三': digit = 3; break;
                case '四': digit = 4; break;
                case '五': digit = 5; break;
                case '六': digit = 6; break;
                case '七': digit = 7; break;
                case '八': digit = 8; break;
                case '九': digit = 9; break;
                case '零': digit = 0; break;
                case '十': total += (current == 0 ? 1 : current) * 10; current = 0; continue;
                case '百': total += (current == 0 ? 1 : current) * 100; current = 0; continue;
                default: return -1;
            }
            current = digit;
        }
        return total + current;
    }

    /**
     * 归一化人名用于判定"是否同一人"：
     * 去除 NBSP(\u00a0)、全角空格(\u3000) 及所有空白字符。
     * 不同数据源（银行/征信/房产/车辆）导出的同一人姓名可能夹带这些不可见空格，
     * 而 String.trim() 只能去掉 <=0x20 的字符，去不掉 \u00a0，需显式清理。
     */
    static String normalizePersonName(String name) {
        if (name == null) return "";
        return WHITESPACE_PATTERN.matcher(name.replace('\u00a0', ' ').replace('\u3000', ' ')).replaceAll("").trim();
    }

    /**
     * 拆分共有人姓名字段（一个单元格内可能有多个共有人，以顿号/逗号/斜杠/分号/空白分隔）
     */
    static List<String> splitPersonNames(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null) return result;
        for (String part : NAME_SPLIT_PATTERN.split(raw)) {
            String n = part.trim();
            if (!n.isEmpty()) result.add(n);
        }
        return result;
    }

    // ==================== 地址提取 ====================

    /**
     * 从所有数据源中提取地址条目
     */
    public List<AddressEntry> extractAllAddresses(Map<String, PersonInfo> allPersonsMap,
                                                    List<PropertyRecord> properties,
                                                    List<VehicleRecord> vehicles) {
        List<AddressEntry> entries = new ArrayList<>();

        // 1. 从 PersonInfo.attributes 中提取含"地址"的字段
        // 人员多时属性字段达百万级，此步是地址分析的主要耗时，并行提取（PersonInfo 此处只读，线程安全）
        if (allPersonsMap != null && !allPersonsMap.isEmpty()) {
            List<AddressEntry> fromPersons = allPersonsMap.values().parallelStream()
                .flatMap(person -> {
                    Map<String, Object> attrs = person.getAttributes();
                    if (attrs == null || attrs.isEmpty()) return java.util.stream.Stream.empty();
                    return attrs.entrySet().stream().flatMap(entry -> {
                        String key = entry.getKey();
                        Object valueObj = entry.getValue();
                        if (valueObj == null) return java.util.stream.Stream.empty();

                        // 支持 List<String> 和 String 两种类型
                        List<String> values = new ArrayList<>();
                        if (valueObj instanceof List) {
                            for (Object item : (List<?>) valueObj) {
                                if (item != null) values.add(item.toString());
                            }
                        } else {
                            String str = valueObj.toString();
                            if (!str.trim().isEmpty()) values.add(str);
                        }

                        if (!key.contains("地址") && !key.contains("住址") && !key.contains("住所") && !key.contains("户籍")) {
                            return java.util.stream.Stream.empty();
                        }

                        List<AddressEntry> list = new ArrayList<>(values.size());
                        for (String value : values) {
                            // 清洗结构化地址拼接产生的字面量"null"残留（如"中国null北京市null海淀区..."）
                            String cleaned = NULL_RESIDUE_PATTERN.matcher(value.trim()).replaceAll("").trim();
                            if (cleaned.isEmpty()) continue;
                            // 推断地址类型
                            String addressType = inferAddressType(key);
                            // 推断数据来源
                            String source = inferSourceFromAttributeKey(key, person.getDataSources());
                            list.add(new AddressEntry(person.getName(), cleaned, source, addressType));
                        }
                        return list.stream();
                    });
                })
                .collect(java.util.stream.Collectors.toList());
            entries.addAll(fromPersons);
        }

        // 2. 从房产记录中提取（产权人 + 共有人，均关联房产坐落）
        if (properties != null) {
            for (PropertyRecord p : properties) {
                if (p.getLocation() != null && !p.getLocation().trim().isEmpty()) {
                    String location = p.getLocation().trim();
                    if (p.getOwnerName() != null && !p.getOwnerName().trim().isEmpty()) {
                        entries.add(new AddressEntry(p.getOwnerName().trim(), location,
                                "自然资源部", "房产坐落"));
                    }
                    // 共有人同样关联该房产坐落：共有房产本就是多人共用同一地址，
                    // 不补共有人会导致夫妻/家庭共有房产漏报碰撞
                    if (p.getCoOwnerName() != null && !p.getCoOwnerName().trim().isEmpty()) {
                        for (String coOwner : splitPersonNames(p.getCoOwnerName())) {
                            if (!coOwner.isEmpty()) {
                                entries.add(new AddressEntry(coOwner, location,
                                        "自然资源部", "房产坐落(共有)"));
                            }
                        }
                    }
                }
            }
        }

        // 3. 从车辆记录中提取
        if (vehicles != null) {
            for (VehicleRecord v : vehicles) {
                if (v.getAddress() != null && !v.getAddress().trim().isEmpty()) {
                    entries.add(new AddressEntry(v.getOwnerName(), v.getAddress().trim(),
                            "公安部机动车", "机动车住所地址"));
                }
                if (v.getTemporaryAddress() != null && !v.getTemporaryAddress().trim().isEmpty()) {
                    entries.add(new AddressEntry(v.getOwnerName(), v.getTemporaryAddress().trim(),
                            "公安部机动车", "机动车暂住地址"));
                }
            }
        }

        return entries;
    }

    public static String inferAddressType(String attrKey) {
        if (attrKey.contains("通讯")) return "通讯地址";
        if (attrKey.contains("户籍")) return "户籍地址";
        if (attrKey.contains("企业住所")) return "企业住所";
        if (attrKey.contains("住所")) return "企业住所";
        if (attrKey.contains("住宅地址")) return "住宅地址";
        if (attrKey.contains("单位地址")) return "单位地址";
        if (attrKey.contains("账单地址")) return "账单地址";
        if (attrKey.contains("住址")) return "自然人住址";
        if (attrKey.contains("快递寄件")) return "快递寄件地址";
        if (attrKey.contains("快递收件")) return "快递收件地址";
        return attrKey;
    }

    /**
     * 根据地址字段名推断数据来源。
     * 字段名由各数据源解析器固定写入（字段名=数据源契约），直接按字段名映射，
     * 比遍历人员全部 dataSources 猜测准确（避免"有银行数据→所有地址都标银行"的误判）：
     * - 通讯地址        → 征信（仅 CreditReportParser 写入）
     * - 户籍地          → 公安部户籍（仅 HouseholdRegistrationParser 写入，注意 key 为"户籍地"）
     * - 企业住所        → 市场监管（仅 BusinessRegistrationParser 写入）
     * - 住宅/单位/账单地址 → 银行账户信息（仅 BankAccountInfoParser 写入）
     * - 快递寄件/收件地址 → 国家邮政局快递（仅 ExpressDeliveryParser 写入）
     * - 户籍地址        → 征信与公安部出入境同行均会写入，用 dataSources 辅助判定
     * - 住址            → 市场监管（企业登记信息）
     */
    public static String inferSourceFromAttributeKey(String attrKey, Set<String> dataSources) {
        if (attrKey == null) return "未知";
        // 1. 字段名唯一确定来源的
        if (attrKey.contains("通讯")) return "征信";
        if (attrKey.contains("快递")) return "国家邮政局快递";
        if (attrKey.contains("住宅地址") || attrKey.contains("单位地址") || attrKey.contains("账单地址")) {
            return "银行账户信息";
        }
        if (attrKey.equals("户籍地")) return "公安部户籍";
        // 2. 企业住所/自然人住址 → 市场监管
        if (attrKey.contains("企业住所") || attrKey.contains("住所") || attrKey.contains("住址")) return "市场监管";
        // 3. 户籍地址：征信与出入境同行（数据源名"公安部"）都会写入，按 dataSources 辅助判定
        if (attrKey.contains("户籍")) {
            boolean hasCredit = false, hasExit = false;
            if (dataSources != null) {
                for (String ds : dataSources) {
                    if (ds == null) continue;
                    if (ds.contains("征信")) hasCredit = true;
                    // 出入境同行解析器数据源名为"公安部"
                    if (ds.contains("出入境") || ds.equals("公安部")) hasExit = true;
                }
            }
            if (hasExit && !hasCredit) return "公安部出入境";
            // 两者都有时取征信（征信报告户籍地址更规范权威）
            return "征信";
        }
        // 4. fallback：拼接人员全部数据源（理论上不应走到）
        if (dataSources != null && !dataSources.isEmpty()) {
            return String.join("/", dataSources);
        }
        return "未知";
    }

    // ==================== 地址碰撞 ====================

    /**
     * 执行地址碰撞分析：发现不同人共用同一地址的情况
     * @return 碰撞结果列表（按涉及人数降序），以及关系列表
     */
    public AddressCollisionAnalysisResult analyzeCollisions(Map<String, PersonInfo> allPersonsMap,
                                                             List<PropertyRecord> properties,
                                                             List<VehicleRecord> vehicles) {
        List<AddressEntry> allEntries = extractAllAddresses(allPersonsMap, properties, vehicles);
        return analyzeCollisionEntries(allEntries);
    }

    /**
     * 基于已提取的地址条目执行碰撞分组（供调用方细分进度、或复用提取结果）
     */
    public AddressCollisionAnalysisResult analyzeCollisionEntries(List<AddressEntry> allEntries) {

        // 按结构化 key 分组（楼盘名 + 门牌数字序列，见 canonicalAddressKey）
        Map<String, List<AddressEntry>> addressIndex = new LinkedHashMap<>();
        for (AddressEntry entry : allEntries) {
            String normalized = canonicalAddressKey(entry.originalAddress);
            if (normalized.isEmpty()) continue;
            addressIndex.computeIfAbsent(normalized, k -> new ArrayList<>()).add(entry);
        }

        // 筛选出有2个及以上不同人共用的地址
        List<AddressCollisionResult> collisions = new ArrayList<>();
        for (Map.Entry<String, List<AddressEntry>> entry : addressIndex.entrySet()) {
            List<AddressEntry> entries = entry.getValue();
            // 按"归一化姓名"识别不同的人：同一人在不同数据源（征信/房产/车辆）的姓名
            // 可能含 NBSP(\u00a0)、全角空格(\u3000) 等差异，trim() 去不掉，
            // 不归一化会把同一个人误算成多个人，造成虚假碰撞并夸大人数
            Set<String> names = new LinkedHashSet<>();
            for (AddressEntry e : entries) {
                String normName = normalizePersonName(e.personName);
                if (!normName.isEmpty()) names.add(normName);
            }
            if (names.size() < 2) continue;

            AddressCollisionResult result = new AddressCollisionResult();
            result.normalizedAddress = entry.getKey();
            result.entries = entries;
            result.personNames = names;
            // 取最长的原始地址作为展示地址
            String bestDisplay = "";
            for (AddressEntry e : entries) {
                if (e.originalAddress.length() > bestDisplay.length()) {
                    bestDisplay = e.originalAddress;
                }
            }
            result.displayAddress = bestDisplay;
            for (AddressEntry e : entries) {
                result.addressTypes.add(e.addressType);
                result.sources.add(e.source);
            }
            collisions.add(result);
        }

        // 按涉及人数降序
        collisions.sort((a, b) -> Integer.compare(b.personNames.size(), a.personNames.size()));

        // 构建"同住址"关系
        List<RelationshipInfo> relationships = buildSameAddressRelationships(collisions);

        AddressCollisionAnalysisResult analysisResult = new AddressCollisionAnalysisResult();
        analysisResult.collisions = collisions;
        analysisResult.relationships = relationships;
        return analysisResult;
    }

    /**
     * 根据碰撞结果构建"同住址"关系
     */
    private List<RelationshipInfo> buildSameAddressRelationships(List<AddressCollisionResult> collisions) {
        List<RelationshipInfo> rels = new ArrayList<>();
        for (AddressCollisionResult collision : collisions) {
            List<String> names = new ArrayList<>(collision.personNames);
            // 第一个人作为fromPerson，其余作为toPerson
            String fromPerson = names.get(0);
            for (int i = 1; i < names.size(); i++) {
                String toPerson = names.get(i);
                RelationshipInfo rel = new RelationshipInfo(fromPerson, toPerson, "同住址", 70);
                rel.putDetail("共用地址", collision.displayAddress);
                // 记录每个人的地址类型和来源
                for (AddressEntry entry : collision.entries) {
                    rel.putDetail(entry.personName + "_地址类型", entry.addressType);
                    rel.putDetail(entry.personName + "_来源", entry.source);
                }
                rel.setEvidenceCount(collision.entries.size());
                StringBuilder ds = new StringBuilder();
                for (String s : collision.sources) {
                    if (ds.length() > 0) ds.append("/");
                    ds.append(s);
                }
                rel.addDataSource(ds.toString());
                rels.add(rel);

                // 反向关系
                RelationshipInfo reverseRel = new RelationshipInfo(toPerson, fromPerson, "同住址", 70);
                reverseRel.putDetail("共用地址", collision.displayAddress);
                for (AddressEntry entry : collision.entries) {
                    reverseRel.putDetail(entry.personName + "_地址类型", entry.addressType);
                    reverseRel.putDetail(entry.personName + "_来源", entry.source);
                }
                reverseRel.setEvidenceCount(collision.entries.size());
                reverseRel.addDataSource(ds.toString());
                rels.add(reverseRel);
            }
        }
        return rels;
    }

    // ==================== 地址一致性校验 ====================

    /**
     * 校验个人各源地址与房产坐落的一致性
     * 如果某人有房产，但其声明地址（通讯/户籍/企业住所等）与房产坐落完全不匹配，标记为不一致
     */
    public List<AddressInconsistency> checkAddressConsistency(Map<String, PersonInfo> persons,
                                                              List<PropertyRecord> properties) {
        if (persons == null || properties == null || properties.isEmpty()) return new ArrayList<>();

        // 按产权人分组房产
        Map<String, List<PropertyRecord>> personProperties = new LinkedHashMap<>();
        for (PropertyRecord p : properties) {
            if (p.getOwnerName() != null) {
                personProperties.computeIfAbsent(p.getOwnerName(), k -> new ArrayList<>()).add(p);
            }
        }

        List<AddressInconsistency> inconsistencies = new ArrayList<>();

        for (Map.Entry<String, List<PropertyRecord>> entry : personProperties.entrySet()) {
            String personName = entry.getKey();
            List<PropertyRecord> props = entry.getValue();

            PersonInfo personInfo = persons.get(personName);
            if (personInfo == null) continue;

            // 收集该人各源声明地址
            List<String> declaredAddresses = new ArrayList<>();
            List<String> declaredRawValues = new ArrayList<>();  // 比对用纯地址（不含"字段名: "前缀）
            List<String> declaredSources = new ArrayList<>();
            Map<String, Object> attrs = personInfo.getAttributes();
            if (attrs != null) {
                for (Map.Entry<String, Object> attr : attrs.entrySet()) {
                    String key = attr.getKey();
                    String value = attr.getValue() != null ? attr.getValue().toString() : null;
                    if (value == null || value.trim().isEmpty()) continue;
                    if (key.contains("地址") || key.contains("住址") || key.contains("住所") || key.contains("户籍")) {
                        declaredAddresses.add(key + ": " + value.trim());
                        declaredRawValues.add(value.trim());
                        declaredSources.add(inferSourceFromAttributeKey(key, personInfo.getDataSources()));
                    }
                }
            }

            if (declaredAddresses.isEmpty()) continue; // 没有其他源地址，无法比对

            // 收集房产坐落
            List<String> propLocations = new ArrayList<>();
            for (PropertyRecord p : props) {
                if (p.getLocation() != null && !p.getLocation().trim().isEmpty()) {
                    propLocations.add(p.getLocation().trim());
                }
            }
            if (propLocations.isEmpty()) continue;

            // 比对：检查是否有任何声明地址与任何房产坐落匹配
            // 注意用纯地址值比对，declaredAddresses 带「字段名: 」前缀会让包含判断永远不成立
            boolean hasMatch = false;
            for (String declared : declaredRawValues) {
                String normalizedDeclared = normalizeAddress(declared);
                for (String loc : propLocations) {
                    String normalizedLoc = normalizeAddress(loc);
                    // 检查是否包含关系（地址可能是子串关系）
                    if (!normalizedDeclared.isEmpty() && !normalizedLoc.isEmpty()
                            && (normalizedDeclared.contains(normalizedLoc) || normalizedLoc.contains(normalizedDeclared))) {
                        hasMatch = true;
                        break;
                    }
                }
                if (hasMatch) break;
            }

            if (!hasMatch) {
                AddressInconsistency inconsistency = new AddressInconsistency(personName);
                inconsistency.declaredAddresses = declaredAddresses;
                inconsistency.propertyLocations = propLocations;
                inconsistency.declaredSources = declaredSources;
                inconsistencies.add(inconsistency);
            }
        }

        return inconsistencies;
    }

    // ==================== 综合分析结果 ====================

    public static class AddressCollisionAnalysisResult {
        public List<AddressCollisionResult> collisions = new ArrayList<>();
        public List<RelationshipInfo> relationships = new ArrayList<>();
    }
}
