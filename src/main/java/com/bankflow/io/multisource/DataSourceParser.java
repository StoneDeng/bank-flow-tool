package com.bankflow.io.multisource;

import com.bankflow.model.PersonInfo;

import java.io.File;
import java.util.List;

/**
 * 数据源解析器接口
 * 每个数据源类型（银行流水、同车违章等）实现此接口
 */
public interface DataSourceParser {
    
    /**
     * 获取数据源名称（用于显示）
     * @return 如 "银行流水"、"同车违章"
     */
    String getDataSourceName();
    
    /**
     * 判断是否可以解析该目录
     * @param directory 线索目录下的子目录
     * @return true表示该解析器可以处理此目录
     */
    boolean canParse(File directory);
    
    /**
     * 解析目录，提取人物列表
     * @param directory 数据源目录
     * @return 人物信息列表
     */
    List<PersonInfo> parse(File directory);
}
