package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.Education;
import com.bankflow.model.PersonnelRecord.FamilyMember;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import com.bankflow.util.BankFlowLogger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 人事档案解析结果缓存：按案件保存在案件根目录下的 {@code 人事档案缓存.json}。
 * <p>
 * 解析一次后切人员/重启可直接恢复；手工纠正的内容也写回缓存。
 * YearMonth 不直接序列化（Gson 不支持），缓存里只存起止时间原文，读取时用
 * {@link PersonnelInfoParser#parsePeriod(String)} 重建。
 */
public final class PersonnelCacheService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(PersonnelCacheService.class);
    private static final String FILE_NAME = "人事档案缓存.json";
    private static final Pattern WS_PATTERN = Pattern.compile("[\\s\\u3000\\u200B\\u200C\\u200D\\uFEFF]+");
    private static final DateTimeFormatter SAVE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final Type CACHE_TYPE = new TypeToken<Map<String, CachedRecord>>() { }.getType();

    /** 案件目录来源：默认委托 AnnotationService，可注入替换（测试/多案件） */
    private static volatile CaseDirProvider caseDirProvider = AnnotationService.DEFAULT_PROVIDER;

    /** 注入案件目录提供者；传 null 恢复默认实现 */
    public static void setCaseDirProvider(CaseDirProvider provider) {
        caseDirProvider = provider != null ? provider : AnnotationService.DEFAULT_PROVIDER;
    }

    private PersonnelCacheService() {}

    /** 读取当前案件下指定人员的档案缓存；不存在或读取失败返回 null */
    public static synchronized PersonnelRecord load(String targetName) {
        return load(targetName, null);
    }

    /**
     * 读取当前案件下指定人员的档案缓存（优先按“姓名+身份证号”匹配）。
     * 兼容旧版本仅以姓名为 key 的缓存。
     */
    public static synchronized PersonnelRecord load(String targetName, String idCard) {
        Path file = cachePath();
        if (file == null || !Files.exists(file)) return null;
        String nameKey = cacheKey(targetName);
        if (nameKey.isEmpty()) return null;
        String idKey = cacheKey(idCard);
        try {
            long readT0 = System.nanoTime();
            String json = Files.readString(file, StandardCharsets.UTF_8);
            long readMs = (System.nanoTime() - readT0) / 1_000_000;
            long fileBytes = -1L;
            try {
                fileBytes = Files.size(file);
            } catch (Exception ignoredSize) {
                // 仅用于日志，取不到大小不影响读取流程
            }
            long parseT0 = System.nanoTime();
            Map<String, CachedRecord> cache = GSON.fromJson(json, CACHE_TYPE);
            long parseMs = (System.nanoTime() - parseT0) / 1_000_000;
            com.bankflow.util.TimingLogger.record("click.personnel.load", readMs + parseMs,
                    "read=" + readMs + "ms bytes=" + fileBytes + " parse=" + parseMs + "ms records="
                            + (cache == null ? 0 : cache.size()) + " target=" + targetName);
            if (cache == null || cache.isEmpty()) return null;

            CachedRecord cached = null;
            if (!idKey.isEmpty()) {
                cached = cache.get(compositeKey(nameKey, idKey));
            }
            if (cached == null) {
                // 同名候选取「最近保存」的那条：手工改过身份证号后旧 key 仍留在缓存里，
                // 若按遍历顺序取第一条，切换人员或重启后会读到旧档案，表现为"保存没成功"
                for (CachedRecord value : cache.values()) {
                    if (value == null || !nameKey.equals(cacheKey(value.name))) continue;
                    if (!idKey.isEmpty() && !idKey.equals(cacheKey(value.idCard))) continue;
                    if (cached == null || savedAtOf(value).compareTo(savedAtOf(cached)) >= 0) {
                        cached = value;
                    }
                }
            }
            if (cached == null && !idKey.isEmpty()) {
                // 档案里手工纠正过身份证号时，调用方（如时间碰撞，用的是工商登记的旧号码）按号查不到，
                // 退化为同名取最近保存，避免"档案明明在却显示未上传"
                for (CachedRecord value : cache.values()) {
                    if (value == null || !nameKey.equals(cacheKey(value.name))) continue;
                    if (cached == null || savedAtOf(value).compareTo(savedAtOf(cached)) >= 0) {
                        cached = value;
                    }
                }
            }
            return cached != null ? toRecord(cached) : null;
        } catch (Exception e) {
            log.warn("读取人事档案缓存失败：" + file + " - " + e.getMessage());
            return null;
        }
    }

    /**
     * 保存档案解析结果。
     *
     * @param edited true 表示经过手工纠正
     * @return 是否成功写入缓存（调用方可据此提示用户，避免点了保存却没落盘还无感知）
     */
    public static synchronized boolean save(PersonnelRecord record, String sourceFile, boolean edited) {
        if (record == null) return false;
        Path file = cachePath();
        if (file == null) {
            log.warn("案件目录未知，无法缓存人事档案：" + record.getName());
            return false;
        }
        String key = cacheKey(record.getName());
        String idKey = cacheKey(record.getIdCard());
        if (key.isEmpty()) return false;
        // 有身份证号时按“姓名+身份证号”落盘，避免同案同名不同人相互覆盖
        if (!idKey.isEmpty()) {
            key = compositeKey(key, idKey);
        }

        try {
            Map<String, CachedRecord> cache = readCache(file);
            CachedRecord cached = fromRecord(record);
            cached.sourceFile = sourceFile != null ? sourceFile : "";
            cached.savedAt = LocalDateTime.now().format(SAVE_TIME);
            cached.edited = edited;
            // 迁移旧缓存：写入复合 key 后移除同人的姓名-only 记录，避免下次优先读到旧档案
            String legacyKey = cacheKey(record.getName());
            if (!idKey.isEmpty() && !legacyKey.equals(key)) {
                CachedRecord legacy = cache.get(legacyKey);
                if (legacy != null && cacheKey(legacy.idCard).isEmpty()) {
                    cache.remove(legacyKey);
                }
            }
            cache.put(key, cached);
            writeCache(file, cache);
            return true;
        } catch (Exception e) {
            log.warn("保存人事档案缓存失败：" + file + " - " + e.getMessage());
            return false;
        }
    }

    // ==================== 内部实现 ====================

    private static Path cachePath() {
        Path caseDir = caseDirProvider.getCaseDir();
        if (caseDir == null) return null;
        // 案件目录可能被设为单个 Excel 文件（如"银行批量查询"只选一个文件），取其所在目录
        if (!Files.isDirectory(caseDir)) {
            caseDir = caseDir.getParent();
            if (caseDir == null) return null;
        }
        return caseDir.resolve(FILE_NAME);
    }

    /** 缓存记录的保存时间；为空（旧版本缓存）按最早处理 */
    private static String savedAtOf(CachedRecord cached) {
        return cached.savedAt != null ? cached.savedAt : "";
    }

    private static Map<String, CachedRecord> readCache(Path file) {
        if (!Files.exists(file)) return new LinkedHashMap<>();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, CachedRecord> cache = GSON.fromJson(json, CACHE_TYPE);
            return cache != null ? cache : new LinkedHashMap<>();
        } catch (Exception e) {
            log.warn("人事档案缓存损坏，将重建：" + file + " - " + e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    private static void writeCache(Path file, Map<String, CachedRecord> cache) throws IOException {
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);

        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, GSON.toJson(cache, CACHE_TYPE), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static String cacheKey(String name) {
        if (name == null) return "";
        return WS_PATTERN.matcher(name.trim()).replaceAll("");
    }

    /** 复合 key：姓名#身份证号；无身份证号时退化为姓名 */
    private static String compositeKey(String nameKey, String idKey) {
        return idKey == null || idKey.isEmpty() ? nameKey : nameKey + "#" + idKey;
    }

    private static PersonnelRecord toRecord(CachedRecord cached) {
        PersonnelRecord record = new PersonnelRecord();
        record.setName(cached.name);
        record.setIdCard(cached.idCard);
        record.setGender(cached.gender);
        record.setBirthDate(cached.birthDate);
        record.setEthnicity(cached.ethnicity);
        record.setNativePlace(cached.nativePlace);
        record.setBirthPlace(cached.birthPlace);
        record.setPoliticalStatus(cached.politicalStatus);
        record.setWorkStartDate(cached.workStartDate);
        record.setJoinBankDate(cached.joinBankDate);
        record.setCurrentUnit(cached.currentUnit);
        record.setCurrentPosition(cached.currentPosition);
        record.setPositionLevel(cached.positionLevel);
        record.setProfessionalTitle(cached.professionalTitle);
        record.setHomeAddress(cached.homeAddress);
        record.setEmployeeNo(cached.employeeNo);
        record.setReportDate(cached.reportDate);

        if (cached.educations != null) {
            for (String[] row : cached.educations) {
                if (row == null) continue;
                Education e = new Education();
                e.level = part(row, 0);
                e.degree = part(row, 1);
                e.school = part(row, 2);
                record.getEducations().add(e);
            }
        }
        if (cached.resumeEntries != null) {
            for (String[] row : cached.resumeEntries) {
                if (row == null) continue;
                ResumeEntry e = new ResumeEntry();
                e.periodText = part(row, 0);
                e.unit = part(row, 1);
                e.position = part(row, 2);
                e.rawText = part(row, 3);
                PersonnelInfoParser.Period period = PersonnelInfoParser.parsePeriod(e.periodText);
                if (period != null) {
                    e.start = period.start;
                    e.end = period.end;
                    e.ongoing = period.ongoing;
                }
                record.getResumeEntries().add(e);
            }
        }
        if (cached.familyMembers != null) {
            for (String[] row : cached.familyMembers) {
                if (row == null) continue;
                FamilyMember m = new FamilyMember();
                m.relation = part(row, 0);
                m.name = part(row, 1);
                m.gender = part(row, 2);
                m.birth = part(row, 3);
                m.politicalStatus = part(row, 4);
                m.unitAndPosition = part(row, 5);
                record.getFamilyMembers().add(m);
            }
        }
        return record;
    }

    private static CachedRecord fromRecord(PersonnelRecord record) {
        CachedRecord cached = new CachedRecord();
        cached.name = record.getName();
        cached.idCard = record.getIdCard();
        cached.gender = record.getGender();
        cached.birthDate = record.getBirthDate();
        cached.ethnicity = record.getEthnicity();
        cached.nativePlace = record.getNativePlace();
        cached.birthPlace = record.getBirthPlace();
        cached.politicalStatus = record.getPoliticalStatus();
        cached.workStartDate = record.getWorkStartDate();
        cached.joinBankDate = record.getJoinBankDate();
        cached.currentUnit = record.getCurrentUnit();
        cached.currentPosition = record.getCurrentPosition();
        cached.positionLevel = record.getPositionLevel();
        cached.professionalTitle = record.getProfessionalTitle();
        cached.homeAddress = record.getHomeAddress();
        cached.employeeNo = record.getEmployeeNo();
        cached.reportDate = record.getReportDate();

        cached.educations = new ArrayList<>();
        for (Education e : record.getEducations()) {
            cached.educations.add(new String[]{e.level, e.degree, e.school});
        }
        cached.resumeEntries = new ArrayList<>();
        for (ResumeEntry e : record.getResumeEntries()) {
            cached.resumeEntries.add(new String[]{e.periodText, e.unit, e.position, e.rawText});
        }
        cached.familyMembers = new ArrayList<>();
        for (FamilyMember m : record.getFamilyMembers()) {
            cached.familyMembers.add(new String[]{m.relation, m.name, m.gender,
                    m.birth, m.politicalStatus, m.unitAndPosition});
        }
        return cached;
    }

    private static String part(String[] row, int index) {
        return index >= 0 && index < row.length && row[index] != null ? row[index] : "";
    }

    /** JSON 结构（只存可序列化字段） */
    private static class CachedRecord {
        String name = "";
        String idCard = "";
        String gender = "";
        String birthDate = "";
        String ethnicity = "";
        String nativePlace = "";
        String birthPlace = "";
        String politicalStatus = "";
        String workStartDate = "";
        String joinBankDate = "";
        String currentUnit = "";
        String currentPosition = "";
        String positionLevel = "";
        String professionalTitle = "";
        String homeAddress = "";
        String employeeNo = "";
        String reportDate = "";
        List<String[]> educations = new ArrayList<>();
        List<String[]> resumeEntries = new ArrayList<>();
        List<String[]> familyMembers = new ArrayList<>();
        String sourceFile = "";
        String savedAt = "";
        boolean edited;
    }
}
