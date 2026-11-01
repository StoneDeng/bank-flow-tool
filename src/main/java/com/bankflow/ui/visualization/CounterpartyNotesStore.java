package com.bankflow.ui.visualization;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 办案备注持久化存储
 * 以 JSON 文件保存，key = "目标人员|关联人"，value = 备注内容
 * 文件位置：用户主目录/.bankflow/notes/counterparty_notes.json
 */
public class CounterpartyNotesStore {
    private static final Path STORE_PATH = Paths.get(
        System.getProperty("user.home"), ".bankflow", "notes", "counterparty_notes.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static Map<String, String> cache; // 懒加载缓存

    private CounterpartyNotesStore() {}

    private static Map<String, String> load() {
        if (cache != null) return cache;
        cache = new LinkedHashMap<>();
        try {
            if (Files.exists(STORE_PATH)) {
                String json = Files.readString(STORE_PATH, StandardCharsets.UTF_8);
                Map<String, String> loaded = GSON.fromJson(json,
                    new TypeToken<Map<String, String>>(){}.getType());
                if (loaded != null) cache.putAll(loaded);
            }
        } catch (Exception e) {
            System.err.println("[CounterpartyNotesStore] 加载备注失败: " + e.getMessage());
        }
        return cache;
    }

    private static void save() {
        try {
            Files.createDirectories(STORE_PATH.getParent());
            Files.writeString(STORE_PATH, GSON.toJson(cache), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[CounterpartyNotesStore] 保存备注失败: " + e.getMessage());
        }
    }

    /** 读取备注 */
    public static String get(String targetPerson, String counterparty) {
        return load().get(key(targetPerson, counterparty));
    }

    /** 保存备注（空串视为删除） */
    public static void put(String targetPerson, String counterparty, String note) {
        String k = key(targetPerson, counterparty);
        Map<String, String> store = load();
        if (note == null || note.isEmpty()) {
            store.remove(k);
        } else {
            store.put(k, note);
        }
        save();
    }

    private static String key(String targetPerson, String counterparty) {
        return (targetPerson == null ? "" : targetPerson.trim()) + "|" +
               (counterparty == null ? "" : counterparty.trim());
    }
}
