package com.bankflow;

import com.bankflow.io.CCBBatchQueryParser;
import java.util.*;

public class TestReadCCB {
    public static void main(String[] args) {
        String filePath = "c:/Users/David/Desktop/test/批量查询结果_建行test.xlsx";
        
        // 标准表头（与 application.properties target.headers 一致）
        List<String> targetHeaders = Arrays.asList(
            "名称", "反馈单位", "查询卡号", "本方账号", "本方卡号",
            "交易类型", "借贷标志", "币种", "交易金额", "交易余额",
            "交易时间", "交易对方名称", "交易对方账号", "交易对方账号开户行",
            "交易摘要", "交易网点名称", "现金标志", "商户名称", "交易柜员号",
            "备注", "曾用账号"
        );
        
        try {
            System.out.println("=== 开始解析建行批量查询文件 ===");
            List<List<String>> result = CCBBatchQueryParser.parse(filePath, targetHeaders);
            
            System.out.println("解析完成，总行数: " + result.size());
            System.out.println("表头: " + result.get(0));
            
            // 打印前20行数据
            System.out.println("\n=== 前20行数据 ===");
            for (int i = 1; i < Math.min(21, result.size()); i++) {
                List<String> row = result.get(i);
                System.out.println("Row " + i + ":");
                System.out.println("  名称: " + row.get(0));
                System.out.println("  本方卡号: " + row.get(4));
                System.out.println("  交易时间: " + row.get(10));
                System.out.println("  交易金额: " + row.get(8));
                System.out.println("  借贷标志: " + row.get(6));
                System.out.println("  交易对方名称: " + row.get(11));
                System.out.println("  交易摘要: " + row.get(14));
                System.out.println("  备注: " + row.get(19));
                System.out.println();
            }
            
            // 统计不同名称
            Set<String> names = new LinkedHashSet<>();
            for (int i = 1; i < result.size(); i++) {
                String name = result.get(i).get(0);
                if (name != null && !name.isEmpty()) {
                    names.add(name);
                }
            }
            System.out.println("=== 统计 ===");
            System.out.println("数据行数: " + (result.size() - 1));
            System.out.println("不同客户数: " + names.size());
            System.out.println("客户列表: " + names);
            
        } catch (Exception e) {
            System.out.println("解析失败: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
