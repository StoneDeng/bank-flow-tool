package com.bankflow.analysis;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 地址碰撞归一化测试。
 * 用例取自真实案卷（国监查【2026】第039251号）——同一处房子在征信/反洗钱/户籍/房产中
 * 有近十种写法，必须以「楼盘名 + 门牌数字序列」收敛，同时不同单元不能被误判。
 */
class AddressAnalyzerTest {

    private static final String KEY = "丰汇园|2-3-402";

    @Test
    void sameHouseDifferentWritingsConverge() {
        String[] writings = {
                "丰汇园2楼3门402",
                "丰汇园2楼3门402号",
                "北京市西城区丰汇园2楼3门402",
                "北京市西城区丰汇园2楼3门402号",
                "北京市北京市西城区丰汇园2楼3门402号",
                "北京市北京市西城区丰汇园小区2号楼3单元402",
                "北京市北京市辖区西城区器材胡同丰汇园小区2号楼3单元402",
                "中国西城区丰汇园2号3楼402",
                "西城区辟才胡同丰汇园2-3-402",
                "徐虹北京市西城区丰汇园小区二号楼三单元402室",
        };
        for (String w : writings) {
            assertEquals(KEY, AddressAnalyzer.canonicalAddressKey(w), "写法未收敛: " + w);
        }
    }

    @Test
    void differentUnitIsNotMerged() {
        // 2 号楼 4 层 3 单元 402 与 2 楼 3 门 402 是不同门牌，不能合并
        assertNotEquals(KEY, AddressAnalyzer.canonicalAddressKey("西城区丰汇园2号楼4层3单元402"));
        assertNotEquals(KEY, AddressAnalyzer.canonicalAddressKey("丰汇园3楼3门402"));
        assertNotEquals(KEY, AddressAnalyzer.canonicalAddressKey("丰台区三路居路88号院3号楼6层2单元603"));
        assertNotEquals(KEY, AddressAnalyzer.canonicalAddressKey("丰汇园2楼3门401"));
    }

    @Test
    void addressWithoutDoorNumberFallsBackToExactMatch() {
        assertEquals(AddressAnalyzer.canonicalAddressKey("某某村"),
                AddressAnalyzer.canonicalAddressKey("某某村"));
        assertNotEquals(AddressAnalyzer.canonicalAddressKey("某某村"),
                AddressAnalyzer.canonicalAddressKey("某某镇"));
    }

    @Test
    void consistencyCheckStillUsesContainmentMatching() {
        // 老的正串归一化仍被地址一致性校验使用，不能被破坏
        AddressAnalyzer analyzer = new AddressAnalyzer();
        List<com.bankflow.model.PropertyRecord> props = new ArrayList<>();
        com.bankflow.model.PropertyRecord p = new com.bankflow.model.PropertyRecord();
        p.setOwnerName("张三");
        p.setLocation("北京市丰汇园2楼3门402");
        props.add(p);

        java.util.Map<String, com.bankflow.model.PersonInfo> persons = new java.util.HashMap<>();
        com.bankflow.model.PersonInfo pi = new com.bankflow.model.PersonInfo("张三");
        pi.setAttribute("住宅地址", "丰汇园2楼3门402");
        persons.put("张三", pi);

        // 声明地址与房产坐落一致 → 不应产生不一致记录
        assertTrue(analyzer.checkAddressConsistency(persons, props).isEmpty());
    }

    @Test
    void differentPersonWritingsCollideInGrouping() {
        List<AddressAnalyzer.AddressEntry> entries = new ArrayList<>();
        entries.add(new AddressAnalyzer.AddressEntry("甲", "丰汇园2楼3门402", "银行账户信息", "住宅地址"));
        entries.add(new AddressAnalyzer.AddressEntry("乙", "北京市西城区丰汇园2楼3门402", "银行账户信息", "住宅地址"));
        entries.add(new AddressAnalyzer.AddressEntry("丙", "北京市西城区丰汇园2号楼4层3单元402", "自然资源部", "房产坐落"));

        AddressAnalyzer.AddressCollisionAnalysisResult result =
                new AddressAnalyzer().analyzeCollisionEntries(entries);

        assertEquals(1, result.collisions.size(), "应只识别出一处碰撞（甲+乙）");
        AddressAnalyzer.AddressCollisionResult collision = result.collisions.get(0);
        assertEquals(2, collision.personNames.size());
        assertTrue(collision.personNames.contains("甲"));
        assertTrue(collision.personNames.contains("乙"));
        assertFalse(collision.personNames.contains("丙"), "不同单元不应被算作同一地址");
    }

    @Test
    void singlePersonMultipleWritingsDoNotFormCollision() {
        List<AddressAnalyzer.AddressEntry> entries = new ArrayList<>();
        entries.add(new AddressAnalyzer.AddressEntry("张三", "丰汇园2楼3门402", "银行账户信息", "住宅地址"));
        entries.add(new AddressAnalyzer.AddressEntry("张三", "北京市西城区丰汇园2楼3门402", "征信", "通讯地址"));

        AddressAnalyzer.AddressCollisionAnalysisResult result =
                new AddressAnalyzer().analyzeCollisionEntries(entries);

        assertTrue(result.collisions.isEmpty(), "同一人的多种写法不能算碰撞");
    }
}
