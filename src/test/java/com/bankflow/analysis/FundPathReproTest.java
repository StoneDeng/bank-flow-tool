package com.bankflow.analysis;

import com.bankflow.io.ExcelReaderImpl;

import java.io.File;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 用真实案件数据复现"资金流向追踪重复链"问题：
 * 张君坦案件中截图出现两条上游相同的链（赵保越 → 张振清 →【张君坦】→ 北京唯逸 / 赵保越 → 张振清 →【张君坦】）
 * 本测试加载真实流水，执行 analyzeFullChain 并打印全部链路结构与字段，用于定位去重失效根因。
 */
public class FundPathReproTest {

    private static final String CASE_DIR =
            "C:/Users/David/Desktop/老金/大数据/国监查【2026】第039251号/国监查【2026】第039251号/银行业金融机构交易流水（定向查询）";

    public static void main(String[] args) throws Exception {
        List<String> headers = Arrays.asList(
                "名称,反馈单位,查询卡号,本方账号,本方卡号,交易类型,借贷标志,币种,交易金额,交易余额,交易时间,交易对方名称,交易对方账号,交易对方账号开户行,交易摘要,交易网点名称,现金标志,商户名称,交易柜员号,备注,曾用账号"
                        .split(","));

        ExcelReaderImpl reader = new ExcelReaderImpl();
        List<List<String>> data = new ArrayList<>();
        data.add(headers);

        File dir = new File(CASE_DIR);
        File[] files = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".xlsx") && n.contains("交易流水"));
        if (files == null || files.length == 0) {
            System.out.println("[REPRO] 未找到数据文件: " + CASE_DIR);
            return;
        }
        int totalRows = 0;
        for (File f : files) {
            List<List<String>> rows = reader.readSingleFile(f.getAbsolutePath(), headers);
            data.addAll(rows);
            totalRows += rows.size();
        }
        System.out.println("[REPRO] 文件数: " + files.length + ", 数据行数: " + totalRows);

        FundFlowAnalyzer analyzer = new FundFlowAnalyzer();
        analyzer.init(headers);
        List<FundFlowAnalyzer.FundPath> paths =
                analyzer.analyzeFullChain(data, "张君坦", 3, new BigDecimal("100000"));

        DateTimeFormatter tf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        System.out.println("[REPRO] ===== 总链数: " + paths.size() + " =====");
        int i = 0;
        for (FundFlowAnalyzer.FundPath p : paths) {
            i++;
            System.out.println("[REPRO] ---- 链" + i + " ----");
            System.out.println("[REPRO]   desc=" + p.getPathDescription());
            System.out.println("[REPRO]   stitched=" + p.isStitched() + " pooled=" + p.isPooled()
                    + " circular=" + p.isCircular() + " direction=" + p.getDirection()
                    + " risk=" + p.getRiskLevel());
            System.out.println("[REPRO]   anchor=" + p.getAnchorAmount() + " outflow=" + p.getOutflowAmount());
            System.out.println("[REPRO]   upReason=" + p.getUpstreamTerminationReason()
                    + " downReason=" + p.getDownstreamTerminationReason()
                    + " termReason=" + p.getTerminationReason());
            for (FundFlowAnalyzer.Transaction t : p.getSteps()) {
                System.out.println("[REPRO]     step id=" + t.id + " | " + t.name + " → " + t.counterparty
                        + " | " + t.debitCredit + " " + t.amount
                        + " | " + (t.time != null ? t.time.format(tf) : "null")
                        + " | acct=" + t.account + " | cpAcct=" + t.counterpartyAccount);
            }
        }
    }
}
