package com.bankflow.io;

import com.bankflow.config.ConfigUtils;
import com.bankflow.util.BankFlowLogger;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 数据缓存服务 - 将解析后的Excel数据缓存为本地二进制文件
 * <p>
 * 首次加载：Excel解析 → 写入缓存（缓存头记录源文件快照）
 * 再次加载：缓存头里的源文件快照与当前目录一致 → 直接读取（跳过Excel解析，提速5~10倍）
 * <p>
 * 失效策略：不再比较“缓存文件自身时间 vs 源文件时间”，而是比对缓存头记录的源文件快照
 * （相对名 + 大小 + mtime）。快照不一致（新增/删除/改写源文件）即失效。
 * <p>
 * 缓存 key：由目录内 Excel 文件清单指纹（名+大小+mtime）计算，不再使用绝对路径，
 * 案件目录移动/改名后仍可命中；缓存文件统一放在案件根目录下的 {@code .bankflow_cache}。
 */
public class DataCacheService {

    private static final BankFlowLogger log = BankFlowLogger.getLogger(DataCacheService.class);
    private static final String CACHE_DIR_NAME = ".bankflow_cache";
    private static final String CACHE_FILE_PREFIX = "parsed_";
    /** 旧版缓存文件名：V3 起不再命中，写入成功后直接清掉 */
    private static final String LEGACY_CACHE_FILE = "parsed_data.bin";
    /** 每个缓存目录最多保留的解析缓存数（含本次刚写入的那个） */
    private static final int MAX_CACHE_FILES = 2;
    private static final int MAGIC = 0x42464C43; // "BFLC" (BankFlowCache)
    /** V3: 缓存头改为源文件快照（名+大小+mtime），key 改为文件清单指纹，不再依赖绝对路径 */
    private static final int VERSION = 3;

    /**
     * 尝试从缓存加载数据
     * @param inputPaths 数据源路径列表（用于定位缓存目录、采集源文件快照）
     * @return 缓存的数据，null表示无有效缓存
     */
    public List<List<String>> loadFromCache(List<String> inputPaths) {
        List<String> currentSnapshot = snapshotSources(inputPaths);
        File cacheFile = resolveCacheFile(inputPaths, currentSnapshot);
        if (cacheFile == null || !cacheFile.exists()) {
            return null;
        }

        List<List<String>> data;
        long start = System.currentTimeMillis();
        try {
            data = readCache(cacheFile, currentSnapshot);
        } catch (SnapshotChangedException e) {
            log.info("[Cache] 源文件快照已变化（新增/删除/修改），缓存失效，将重新解析");
            cacheFile.delete();
            return null;
        } catch (Exception e) {
            log.warning("[Cache] 缓存读取失败，回退到Excel解析: " + e.getMessage());
            cacheFile.delete();
            return null;
        }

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
    }

    /**
     * 将解析后的数据写入缓存
     * @param inputPaths 数据源路径列表
     * @param data 解析后的完整数据（含表头行）
     */
    public void saveToCache(List<String> inputPaths, List<List<String>> data) {
        if (data == null || data.size() <= 1) return;

        List<String> snapshot = snapshotSources(inputPaths);
        if (snapshot.isEmpty()) return;
        File cacheFile = resolveCacheFile(inputPaths, snapshot);
        if (cacheFile == null) return;

        try {
            File cacheDir = cacheFile.getParentFile();
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }

            long start = System.currentTimeMillis();
            serialize(cacheFile, data, snapshot);
            long elapsed = System.currentTimeMillis() - start;
            log.info("[Cache] 缓存已写入: " + cacheFile.getAbsolutePath()
                    + " (" + (data.size() - 1) + "行, " + snapshot.size() + "个源文件, " + elapsed + "ms)");

            // 有界化：同一目录只留最近 MAX_CACHE_FILES 个，写失败/删失败都不影响本次保存
            evictOldCaches(cacheDir, cacheFile);
        } catch (Exception e) {
            log.warning("[Cache] 缓存写入失败（不影响正常流程）: " + e.getMessage());
        }
    }

    /**
     * 缓存淘汰：同一目录内只保留最近写入的 {@link #MAX_CACHE_FILES} 个解析缓存，
     * 本次刚写入的 {@code current} 始终保留；旧版遗留的 parsed_data.bin 直接删除。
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
        File cacheFile = resolveCacheFile(inputPaths, snapshotSources(inputPaths));
        if (cacheFile != null && cacheFile.exists()) {
            cacheFile.delete();
            log.info("[Cache] 缓存已清除");
        }
    }

    // ─────────────── 内部方法 ───────────────

    /**
     * 解析缓存文件路径：key 由源文件清单指纹（名+大小+mtime）计算，与绝对路径无关；
     * 缓存统一放在首个输入路径所属案件根目录下的 .bankflow_cache。
     */
    private File resolveCacheFile(List<String> inputPaths, List<String> snapshot) {
        if (inputPaths == null || inputPaths.isEmpty()) return null;
        String hash = fingerprint(snapshot);
        File first = new File(inputPaths.get(0));
        // 大数据查询传入的是 <案件根>/银行业金融机构交易流水（定向查询），缓存放案件根，避免污染源数据目录
        File baseDir = first.getParentFile();
        if (baseDir == null) baseDir = first;
        return new File(baseDir, CACHE_DIR_NAME + File.separator + CACHE_FILE_PREFIX + hash + ".bin");
    }

    /**
     * 采集源文件快照：每个 Excel 记一条「相对名|大小|mtime」，排序后既作为缓存 key 的输入，
     * 也写入缓存头用于失效比对。只看文件名/大小/时间，不看绝对路径，目录搬家不影响命中。
     */
    private static List<String> snapshotSources(List<String> inputPaths) {
        List<String> entries = new ArrayList<>();
        if (inputPaths == null) return entries;
        for (String path : inputPaths) {
            if (path == null || path.isEmpty()) continue;
            File f = new File(path);
            if (f.isDirectory()) {
                collectExcelEntries(f, f, entries);
            } else if (f.isFile() && isCacheableExcel(f)) {
                entries.add(entryOf(f.getName(), f));
            }
        }
        Collections.sort(entries);
        return entries;
    }

    /** 递归收集目录下的 Excel 文件快照（跳过缓存目录与 Excel 临时锁文件） */
    private static void collectExcelEntries(File root, File dir, List<String> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                // 跳过缓存目录本身，避免把缓存文件算进源快照
                if (CACHE_DIR_NAME.equals(child.getName())) continue;
                collectExcelEntries(root, child, out);
            } else if (isCacheableExcel(child)) {
                out.add(entryOf(root.toURI().relativize(child.toURI()).getPath(), child));
            }
        }
    }

    /** 与 ExcelReaderImpl 的扫描口径保持一致：跳过 ~$ 锁文件、.bak 与隐藏文件 */
    private static boolean isCacheableExcel(File file) {
        String name = file.getName();
        if (name.startsWith("~$") || name.startsWith(".")) return false;
        String lower = name.toLowerCase();
        return lower.endsWith(".xlsx") || lower.endsWith(".xls");
    }

    private static String entryOf(String name, File file) {
        return name + "|" + file.length() + "|" + file.lastModified();
    }

    /** 源文件清单 → SHA-256 前 16 位 hex，作为批次组合的稳定指纹（内容变化即换 key） */
    private static String fingerprint(List<String> entries) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (String entry : entries) {
                md.update(entry.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0x00); // 条目分隔符
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) { // 前 8 字节 = 16 hex 字符，足够区分
                sb.append(String.format("%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            // 兜底：hash 不可用时用清单拼接的 hashCode（安全但碰撞概率略高）
            return Integer.toHexString(entries.hashCode());
        }
    }

    /** 缓存头里的源文件快照与当前目录不一致时抛出，用于区分“失效”与“读坏了” */
    private static final class SnapshotChangedException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * 读取缓存：先校验魔数、版本与源文件快照，全部一致才继续反序列化数据行。
     */
    private List<List<String>> readCache(File file, List<String> expectedSnapshot)
            throws IOException, SnapshotChangedException {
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
            List<String> cachedSnapshot = readStringList(dis);
            if (!expectedSnapshot.equals(cachedSnapshot)) {
                throw new SnapshotChangedException();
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

    /**
     * 序列化数据到二进制文件
     * 格式: [magic][version][快照条数][快照...][rowCount][colCount][cell lengths + data]...
     */
    private void serialize(File file, List<List<String>> data, List<String> snapshot) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(file), 64 * 1024))) {
            dos.writeInt(MAGIC);
            dos.writeInt(VERSION);
            writeStringList(dos, snapshot);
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

    private static void writeStringList(DataOutputStream dos, List<String> values) throws IOException {
        dos.writeInt(values.size());
        for (String value : values) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            dos.writeInt(bytes.length);
            dos.write(bytes);
        }
    }

    private static List<String> readStringList(DataInputStream dis) throws IOException {
        int count = dis.readInt();
        List<String> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int len = dis.readInt();
            byte[] bytes = new byte[len];
            dis.readFully(bytes);
            values.add(new String(bytes, StandardCharsets.UTF_8));
        }
        return values;
    }
}
