package com.bankflow.io.multisource;

import com.bankflow.model.CounterpartyRelation;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CounterpartyExtractorTest {

    private static final List<String> HEADERS = Arrays.asList(
            "名称", "交易对方名称", "交易金额", "借贷标志", "交易时间");

    @Test
    void keepsPersonLikeNamesIncludingAnonymizedAndEthnicNames() {
        Map<String, List<CounterpartyRelation>> result = extract(
                row("3号", "1号"),
                row("3号", "员工1"),
                row("3号", "张三"),
                row("3号", "阿依古丽·买买提"),
                row("3号", "北京信息职业技术学院"));

        Set<String> names = namesOf(result, "3号");
        assertTrue(names.contains("1号"), "匿名化主体名应保留");
        assertTrue(names.contains("员工1"), "字母数字混合名应保留");
        assertTrue(names.contains("张三"), "普通中文名应保留");
        assertTrue(names.contains("阿依古丽·买买提"), "带间隔号的少数民族姓名应保留");
        assertTrue(names.contains("北京信息职业技术学院"), "机构名应按机构类型保留");
    }

    @Test
    void dropsAccountFormatsSummaryNoiseAndEmptyNames() {
        Map<String, List<CounterpartyRelation>> result = extract(
                row("3号", "6222 0202 0002 6600 123"),
                row("3号", "123456789012345678"),
                row("3号", "转账"),
                row("3号", "消费"),
                row("3号", ""));

        assertTrue(result.isEmpty(), "纯卡号、摘要词和空名称不应进入关联人结果");
    }

    @Test
    void keepsUnknownTypeInsteadOfDroppingIt() {
        Map<String, List<CounterpartyRelation>> result = extract(
                row("3号", "北京(特殊)单位"));

        Set<String> names = namesOf(result, "3号");
        assertTrue(names.contains("北京(特殊)单位"), "判不准的名称应落入未知类型并保留");
    }

    @Test
    void subjectNamesBypassValidation() {
        Map<String, List<CounterpartyRelation>> withoutSubject = extract(
                row("3号", "中国建设银行"));
        assertTrue(withoutSubject.isEmpty(), "银行关键词名称默认应过滤");

        Map<String, List<CounterpartyRelation>> withSubject = extract(
                Collections.singleton("中国建设银行"),
                row("3号", "中国建设银行"));
        assertTrue(namesOf(withSubject, "3号").contains("中国建设银行"),
                "已确认的本方主体应直接放行");
    }

    @Test
    void normalizesWhitespaceForHolderAndCounterpartyKeys() {
        Map<String, List<CounterpartyRelation>> result = extract(
                row(" 张\u00a0 三 ", "李\u3000 四"));

        assertTrue(result.containsKey("张 三"), "账户持有人 key 应折叠空格");
        Set<String> names = namesOf(result, "张 三");
        assertTrue(names.contains("李 四"), "交易对方名称应折叠空格");
    }

    // ==================== 长度与机构识别边界 ====================

    @Test
    void dropsOverlongConcatenatedNames() {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            longName.append('一');
        }
        assertTrue(extract(row("3号", longName.toString())).isEmpty(),
                "超过 50 字的拼接串应按噪音丢弃");
    }

    @Test
    void keepsLongNamesWithoutOrgKeywordAsUnknownType() {
        // 13 字、无机构关键词：超出个人名 12 字上限但判不准，应归未知类型保留
        String name = "张三李四王五赵六钱七孙八周";
        Set<String> names = namesOf(extract(row("3号", name)), "3号");
        assertTrue(names.contains(name), "13 字非机构名应作为未知类型保留");
    }

    @Test
    void keepsOrganizationByKeyword() {
        Set<String> names = namesOf(extract(row("3号", "北京华信物业管理有限责任公司")), "3号");
        assertTrue(names.contains("北京华信物业管理有限责任公司"), "含「有限/公司」的名称应按机构保留");
    }

    // ==================== 金额与方向累计 ====================

    @Test
    void negativeAmountIsAccumulatedAsAbsoluteValue() {
        List<CounterpartyRelation> relations = extract(
                Arrays.asList("3号", "李四", "-100.50", "出", "2024-01-01")).get("3号");

        assertNotNull(relations);
        CounterpartyRelation relation = relations.get(0);
        assertEquals(100.50, relation.getTotalAmount(), 0.001, "负数金额应按绝对值累计");
        assertEquals(100.50, relation.getOutAmount(), 0.001, "按借贷标志计入转出");
        assertEquals(0.0, relation.getInAmount(), 0.001);
        assertEquals("转出", relation.getDirection());
    }

    @Test
    void aggregatesSameCounterpartyAcrossRowsAndNormalizesTime() {
        List<List<String>> data = new ArrayList<>();
        data.add(HEADERS);
        data.add(Arrays.asList("3号", "李四", "100.00", "出", "2024/01/05 12:30:45"));
        data.add(Arrays.asList("3号", "李四", "200.00", "进", "2024-01-01 08:00:00"));

        Map<String, List<CounterpartyRelation>> result =
                new CounterpartyExtractor().extract(data, HEADERS, Collections.<String>emptySet());

        List<CounterpartyRelation> relations = result.get("3号");
        assertNotNull(relations);
        assertEquals(1, relations.size(), "同一交易对方应合并为一条关系");
        CounterpartyRelation relation = relations.get(0);
        assertEquals(2, relation.getTxCount());
        assertEquals(300.00, relation.getTotalAmount(), 0.001);
        assertEquals(200.00, relation.getInAmount(), 0.001);
        assertEquals(100.00, relation.getOutAmount(), 0.001);
        assertEquals("双向", relation.getDirection());
        assertEquals("2024-01-01", relation.getFirstTime(), "首次时间应归一化为 yyyy-MM-dd");
        assertEquals("2024-01-05", relation.getLastTime(), "末次时间应归一化为 yyyy-MM-dd");
    }

    @Test
    void returnsEmptyWhenRequiredColumnsMissing() {
        List<String> headers = Arrays.asList("名称", "交易金额");
        List<List<String>> data = new ArrayList<>();
        data.add(headers);
        data.add(Arrays.asList("3号", "100.00"));

        assertTrue(new CounterpartyExtractor().extract(data, headers,
                Collections.<String>emptySet()).isEmpty(), "缺少交易对方列时应返回空结果");
    }

    @Test
    void returnsEmptyForHeaderOnlyOrNullInput() {
        List<List<String>> headerOnly = new ArrayList<>();
        headerOnly.add(HEADERS);
        assertTrue(new CounterpartyExtractor().extract(headerOnly, HEADERS,
                Collections.<String>emptySet()).isEmpty(), "只有表头时应返回空结果");
        assertTrue(new CounterpartyExtractor().extract(null, HEADERS,
                Collections.<String>emptySet()).isEmpty(), "null 数据不应抛异常");
        assertTrue(new CounterpartyExtractor().extract(headerOnly, null,
                Collections.<String>emptySet()).isEmpty(), "null 表头不应抛异常");
    }

    @SafeVarargs
    private static Map<String, List<CounterpartyRelation>> extract(List<String>... rows) {
        return extract(Collections.<String>emptySet(), rows);
    }

    @SafeVarargs
    private static Map<String, List<CounterpartyRelation>> extract(Set<String> subjects, List<String>... rows) {
        List<List<String>> data = new ArrayList<>();
        data.add(HEADERS);
        data.addAll(Arrays.asList(rows));
        return new CounterpartyExtractor().extract(data, HEADERS, subjects);
    }

    private static List<String> row(String holder, String counterparty) {
        return Arrays.asList(holder, counterparty, "100.00", "出", "2024-01-01");
    }

    private static Set<String> namesOf(Map<String, List<CounterpartyRelation>> result, String holder) {
        List<CounterpartyRelation> relations = result.get(holder);
        if (relations == null) return Collections.emptySet();
        Set<String> names = new LinkedHashSet<>();
        for (CounterpartyRelation relation : relations) {
            names.add(relation.getToPerson());
        }
        return names;
    }
}
