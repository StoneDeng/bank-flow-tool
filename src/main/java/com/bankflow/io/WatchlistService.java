package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 案件级关注名单（人名/单位）持久化：保存在案件根目录下的 {@code 关注名单.json}。
 * <p>
 * 名单用于履历时间轴统计"与关注对象往来笔数/金额"，切换案件时自动读取。
 */
public final class WatchlistService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(WatchlistService.class);
    private static final String FILE_NAME = "关注名单.json";
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final Type LIST_TYPE = new TypeToken<List<String>>() { }.getType();

    /** 案件目录来源：默认委托 AnnotationService，可注入替换（测试/多案件） */
    private static volatile CaseDirProvider caseDirProvider = AnnotationService.DEFAULT_PROVIDER;

    private WatchlistService() {
    }

    /** 注入案件目录提供者；传 null 恢复默认实现 */
    public static void setCaseDirProvider(CaseDirProvider provider) {
        caseDirProvider = provider != null ? provider : AnnotationService.DEFAULT_PROVIDER;
    }

    /** 读取当前案件关注名单；无案件目录或文件不存在时返回空列表 */
    public static synchronized List<String> load() {
        Path file = filePath();
        if (file == null || !Files.exists(file)) return new ArrayList<>();
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            List<String> list = GSON.fromJson(json, LIST_TYPE);
            List<String> cleaned = new ArrayList<>();
            if (list != null) {
                for (String raw : list) {
                    if (raw == null) continue;
                    String value = raw.trim();
                    if (!value.isEmpty() && !cleaned.contains(value)) cleaned.add(value);
                }
            }
            return cleaned;
        } catch (Exception e) {
            log.warn("读取关注名单失败：" + file + " - " + e.getMessage());
            return new ArrayList<>();
        }
    }

    /** 保存当前案件关注名单（自动去空白、去重、去空行） */
    public static synchronized void save(Collection<String> watchlist) {
        Path file = filePath();
        if (file == null) {
            log.warn("案件目录未知，无法保存关注名单");
            return;
        }
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        if (watchlist != null) {
            for (String raw : watchlist) {
                if (raw == null) continue;
                String value = raw.trim();
                if (!value.isEmpty()) cleaned.add(value);
            }
        }
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(new ArrayList<>(cleaned), LIST_TYPE),
                    StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            log.warn("保存关注名单失败：" + file + " - " + e.getMessage());
        }
    }

    private static Path filePath() {
        Path caseDir = caseDirProvider.getCaseDir();
        return caseDir != null ? caseDir.resolve(FILE_NAME) : null;
    }
}
