package com.bankflow.io.multisource;

import com.bankflow.model.DataSourceKey;
import com.bankflow.model.PersonInfo;
import com.bankflow.model.RelationshipInfo;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * 数据源解析器接口
 * 每个数据源类型（银行流水、同车违章等）实现此接口
 */
public interface DataSourceParser {

    /**
     * 数据源标识：采集状态、界面取数、规则判断统一按此枚举归类，
     * 不再由调用方按解析器类型反推字符串。
     */
    DataSourceKey getKey();

    /**
     * 绑定本轮分析的解析上下文：支持按文件缓存的解析器共用同一份缓存，
     * 生命周期随每轮分析的上下文结束，无需手工清理静态缓存。
     */
    default void bind(DataSourceParseContext context) {
    }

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

    /**
     * 解析目录，提取关系列表。
     * 默认不产出关系；支持关系提取的解析器覆盖此方法。
     */
    default List<RelationshipInfo> parseRelationships(File directory) {
        return Collections.emptyList();
    }

    /**
     * 单次解析：同一批文件只打开一次，同时产出人物与关系。
     * 默认实现分两次调用（人物、关系），支持合并解析的解析器应覆盖此方法以保证每个文件只解析一次。
     */
    default ParseResult parseAll(File directory) {
        return new ParseResult(parse(directory), parseRelationships(directory));
    }

    /** 单次解析结果 */
    final class ParseResult {
        private final List<PersonInfo> persons;
        private final List<RelationshipInfo> relationships;

        public ParseResult(List<PersonInfo> persons, List<RelationshipInfo> relationships) {
            this.persons = persons;
            this.relationships = relationships;
        }

        public List<PersonInfo> getPersons() {
            return persons;
        }

        public List<RelationshipInfo> getRelationships() {
            return relationships;
        }
    }
}
