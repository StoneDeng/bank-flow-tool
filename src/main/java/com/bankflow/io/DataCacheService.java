package com.bankflow.io;

import com.bankflow.config.ConfigUtils;
import com.bankflow.util.BankFlowLogger;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据缓存服务 - 将解析后的Excel数据缓存为本地二进制文件
 * <p>
 * 首次加载：Excel解析 → 写入缓存
 * 再次加载：检测缓存有效 → 直接读取（跳过Excel解析，提速5~10倍）
 * <p>
 * 缓存失效策略：源文件最新修改时间 > 缓存文件修改时间 → 重建缓存
 */
public class DataCacheService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(DataCacheService.class);
    private static final String CACHE_DIR_NAME = ".bankflow_cache";
    private static final String CACHE_FILE_PREFIX = "parsed_";
    /** V1 缓存文件名：V2 起不再命中，写入成功后直接清掉 */
    private static final String LEGACY_CACHE_FILE = "parsed_data.bin";
    /** 每个缓存目录最多保留的解析缓存数（含本次刚写入的那个） */
    private static final int MAX_CACHE_FILES = 2;
    private static final int MAGIC = 0x42464C43; // "BFLC" (BankFlowCache)
    private static final int VERSION = 2;         // V2: 缓存 key 含全路径 hash，不同批次组合互不冲突

    /**
     * 尝试从缓存加载数据
     * @param inputPaths 数据源路径列表（用于定位缓存目录和校验有效性）
     * @return 缓存的数据，null表示无有效缓存
     */
    public List<List<String>> loadFromCache(List<String> inputPaths) {
        File cacheFile = getCacheFile(inputPaths);
        if (cacheFile == null || !cacheFile.exists()) {
            return null;
        }

        // 校验缓存有效性：缓存文件必须比所有源文件更新
        if (!isCacheValid(cacheFile, inputPaths)) {
            log.info("[Cache] 缓存已过期（源文件有更新），将重新解析");
            cacheFile.delete();
            return null;
        }

        try {
            long start = System.currentTimeMillis();
            List<List<String>> data = deserialize(cacheFile);
            // 表头一致性校验：缓存数据的列结构由 target.headers 决定，
            // 配置变更后旧缓存必须失效，否则会按旧列结构展示且永久跳过Excel解析
            List<String> configured = ConfigUtils.getTargetHeaders();
            if (configured != null && !data.isEmpty() && !configured.equals(data.get(0))) {
                log.info("[Cache] 缓存表头与当前 target.headers 配置不一致，缓存失效，将重新解析");
                cacheFile.delete();
                return null;
            }
            long elapsed = System.currentTimeMillis() - start;
            log.info("[Cache] 缓存命中，加载 " + (data.size() - 1) + " 行数据，耗时 " + elapsed + "ms");
            return data;
        } catch (Exception e) {
            log.warning("[Cache] 缓存读取失败，回退到Excel解析: " + e.getMessage());
            cacheFile.delete();
            return null;
        }
    }

    /**
     * 将解析后的数据写入缓存
     * @param inputPaths 数据源路径列表
     * @param data 解析后的完整数据（含表头行）
     */
    public void saveToCache(List<String> inputPaths, List<List<String>> data) {
        if (data == null || data.size() <= 1) return;

        File cacheFile = getCacheFile(inputPaths);
        if (cacheFile == null) return;

        try {
            File cacheDir = cacheFile.getParentFile();
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }

            long start = System.currentTimeMillis();
            serialize(cacheFile, data);
            long elapsed = System.currentTimeMillis() - start;
            log.info("[Cache] 缓存已写入: " + cacheFile.getAbsolutePath()
                    + " (" + (data.size() - 1) + "行, " + elapsed + "ms)");

            // 有界化：同一目录只留最近 MAX_CACHE_FILES 个，写失败/删失败都不影响本次保存
            evictOldCaches(cacheDir, cacheFile);
        } catch (Exception e) {
            log.warning("[Cache] 缓存写入失败（不影响正常流程）: " + e.getMessage());
        }
    }

    /**
     * 缓存淘汰：同一目录内只保留最近写入的 {@link #MAX_CACHE_FILES} 个解析缓存，
     * 本次刚写入的 {@code current} 始终保留；V1 遗留的 parsed_data.bin 直接删除
     * （V2 的 key 已不会指向该文件名，留着永远不会命中）。
     * 删除失败只记日志，不让缓存保存失败。
     */
    private void evictOldCaches(File cacheDir, File current) {
        File[] files = cacheDir.listFiles();
        if (files == null) return;

        List<File> others = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile()) continue;
            // 刚写入的文件永远不参与淘汰
            if (current != null && f.getAbsoluteFile().equals(current.getAbsoluteFile())) continue;

            String name = f.getName();
            if (LEGACY_CACHE_FILE.equals(name)) {
                deleteQuietly(f);
            } else if (name.startsWith(CACHE_FILE_PREFIX) && name.endsWith(".bin")) {
                others.add(f);
            }
        }

        // 其余缓存按修改时间从新到旧，只补足到上限（当前文件已占 1 个）
        others.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        int keepOthers = Math.max(0, MAX_CACHE_FILES - 1);
        for (int i = keepOthers; i < others.size(); i++) {
            deleteQuietly(others.get(i));
        }
    }

    /** 淘汰单个文件：失败（占用/权限）只记日志，不抛出 */
    private void deleteQuietly(File file) {
        try {
            if (file.delete()) {
                log.info("[Cache] 已淘汰旧缓存: " + file.getAbsolutePath());
            } else {
                log.warning("[Cache] 旧缓存删除失败（占用或权限，不影响本次缓存）: " + file.getAbsolutePath());
            }
        } catch (Exception e) {
            log.warning("[Cache] 旧缓存删除异常（不影响本次缓存）: " + file.getAbsolutePath()
                    + " - " + e.getMessage());
        }
    }

    /**
     * 清除缓存
     */
    public void invalidateCache(List<String> inputPaths) {
        File cacheFile = getCacheFile(inputPaths);
        if (cacheFile != null && cacheFile.exists()) {
            cacheFile.delete();
            log.info("[Cache] 缓存已清除");
        }
    }

    // ─────────────── 内部方法 ───────────────

    /**
     * 获取缓存文件路径（基于所有输入路径的 hash，不同批次组合互不冲突）
     * 旧版 V1 缓存（文件名 parsed_data.bin）会因 VERSION=2 不匹配被自动失效重建，无需手动迁移
     */
    private File getCacheFile(List<String> inputPaths) {
        if (inputPaths == null || inputPaths.isEmpty()) return null;
        String hash = pathHash(inputPaths);
        // 缓存放在第一个目录下的统一 .bankflow_cache 子目录
        String firstPath = inputPaths.get(0);
        File first = new File(firstPath);
        File baseDir = first.isDirectory() ? first : first.getParentFile();
        if (baseDir == null) return null;
        return new File(baseDir, CACHE_DIR_NAME + File.separator + CACHE_FILE_PREFIX + hash + ".bin");
    }

    /** 所有路径排序后拼接 → SHA-256 → 前 16 位 hex，作为批次组合的稳定指纹 */
    private static String pathHash(List<String> paths) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            java.util.List<String> sorted = new java.util.ArrayList<>(paths);
            java.util.Collections.sort(sorted);
            for (String p : sorted) {
                md.update(p.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0x00); // 路径分隔符
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) { // 前 8 字节 = 16 hex 字符，足够区分
                sb.append(String.format("%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            // 兜底：hash 不可用时用路径拼接的 hashCode（安全但碰撞概率略高）
            return Integer.toHexString(java.util.Arrays.hashCode(paths.toArray()));
        }
    }

    /**
     * 校验缓存有效性：缓存文件的修改时间必须晚于所有源Excel文件（递归检查子目录）
     */
    private boolean isCacheValid(File cacheFile, List<String> inputPaths) {
        long cacheTime = cacheFile.lastModified();
        for (String path : inputPaths) {
            File f = new File(path);
            if (f.isFile()) {
                if (f.lastModified() > cacheTime) return false;
            } else if (f.isDirectory()) {
                if (hasNewerExcelFile(f, cacheTime)) return false;
            }
        }
        return true;
    }

    /**
     * 递归检查目录下是否有比 cacheTime 更新的 Excel 文件
     */
    private boolean hasNewerExcelFile(File dir, long cacheTime) {
        File[] children = dir.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (child.isDirectory()) {
                // 跳过缓存目录本身
                if (CACHE_DIR_NAME.equals(child.getName())) continue;
                if (hasNewerExcelFile(child, cacheTime)) return true;
            } else if (child.isFile()) {
                String name = child.getName().toLowerCase();
                if ((name.endsWith(".xlsx") || name.endsWith(".xls"))
                        && child.lastModified() > cacheTime) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 序列化数据到二进制文件
     * 格式: [magic][version][rowCount][colCount][cell lengths + data]...
     */
    private void serialize(File file, List<List<String>> data) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(file), 64 * 1024))) {
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);
            dos.writeInt(data.size());

            for (List<String> row : data) {
                dos.writeInt(row.size());
                for (String cell : row) {
                    if (cell == null) {
                        dos.writeInt(-1);
                    } else {
                        byte[] bytes = cell.getBytes(StandardCharsets.UTF_8);
                        dos.writeInt(bytes.length);
                        dos.write(bytes);
                    }
                }
            }
        }
    }

    /**
     * 从二进制文件反序列化数据
     */
    private List<List<String>> deserialize(File file) throws IOException {
        try (DataInputStream dis = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file), 64 * 1024))) {
            int magic = dis.readInt();
            if (magic != MAGIC) {
                throw new IOException("缓存文件格式不正确");
            }
            int version = dis.readInt();
            if (version != VERSION) {
                throw new IOException("缓存文件版本不兼容: " + version);
            }

            int rowCount = dis.readInt();
            List<List<String>> data = new ArrayList<>(rowCount);

            for (int r = 0; r < rowCount; r++) {
                int colCount = dis.readInt();
                List<String> row = new ArrayList<>(colCount);
                for (int c = 0; c < colCount; c++) {
                    int len = dis.readInt();
                    if (len == -1) {
                        row.add(null);
                    } else {
                        byte[] bytes = new byte[len];
                        dis.readFully(bytes);
                        row.add(new String(bytes, StandardCharsets.UTF_8));
                    }
                }
                data.add(row);
            }
            return data;
        }
    }
}
