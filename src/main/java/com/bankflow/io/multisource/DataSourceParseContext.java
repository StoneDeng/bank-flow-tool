package com.bankflow.io.multisource;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 单轮分析的解析缓存上下文。
 *
 * 生命周期绑定到一次分析 run：CaseScanner 每轮新建一个实例并 bind 给所有解析器，
 * 同一批文件在一轮内只物理解析一次；新一轮开始时直接换新实例，
 * 不再依赖 MultiSourceIntegrationService 手工调用 clearCache() 的时序。
 */
public final class DataSourceParseContext {

    /** 缓存装载器（允许抛出解析异常，由解析器沿用原有异常处理） */
    public interface Loader<T> {
        T load() throws Exception;
    }

    private final ConcurrentHashMap<String, Object> values = new ConcurrentHashMap<>(16);

    /**
     * 按 key 取缓存值；未命中时执行 loader 并放入缓存。
     * key 由解析器自行加前缀，保证不同解析器的同名文件互不覆盖。
     */
    @SuppressWarnings("unchecked")
    public <T> T getOrLoad(String key, Loader<T> loader) throws Exception {
        Object cached = values.get(key);
        if (cached != null) return (T) cached;
        T loaded = loader.load();
        Object previous = values.putIfAbsent(key, loaded);
        return previous != null ? (T) previous : loaded;
    }
}
