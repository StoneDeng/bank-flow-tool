package com.bankflow.io;

import java.nio.file.Path;

/**
 * 案件目录提供者（io 层端口）。
 * <p>
 * 关注名单、人事档案缓存、交易分类手动调整等案件级文件只需要"当前案件目录在哪"，
 * 不应反向依赖标注服务。默认实现由 {@code AnnotationService.DEFAULT_PROVIDER} 提供，
 * 测试或多案件场景可通过各服务的 {@code setCaseDirProvider(...)} 注入。
 * 返回 {@code null} 表示尚未设置案件目录，调用方按"不落盘、读空"处理。
 */
public interface CaseDirProvider {

    Path getCaseDir();
}
