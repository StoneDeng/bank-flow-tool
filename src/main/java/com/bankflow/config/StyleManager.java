package com.bankflow.config;

import org.apache.poi.ss.usermodel.*;

/**
 * Excel样式管理器
 * 统一管理和缓存Excel样式，避免重复创建
 */
public class StyleManager {

    private final Workbook workbook;
    private final ExportConfig config;
    
    // 缓存样式对象
    private CellStyle titleStyle;
    private CellStyle headerStyle;
    private CellStyle dataStyle;
    private CellStyle moneyStyle;
    private CellStyle dateStyle;

    public StyleManager(Workbook workbook, ExportConfig config) {
        this.workbook = workbook;
        this.config = config;
    }

    /**
     * 获取标题样式
     */
    public CellStyle getTitleStyle() {
        if (titleStyle == null) {
            titleStyle = createTitleStyle();
        }
        return titleStyle;
    }

    /**
     * 获取表头样式
     */
    public CellStyle getHeaderStyle() {
        if (headerStyle == null) {
            headerStyle = createHeaderStyle();
        }
        return headerStyle;
    }

    /**
     * 获取数据单元格样式
     */
    public CellStyle getDataStyle() {
        if (dataStyle == null) {
            dataStyle = createDataStyle();
        }
        return dataStyle;
    }

    /**
     * 获取金额样式（数值格式）
     */
    public CellStyle getMoneyStyle() {
        if (moneyStyle == null) {
            moneyStyle = createMoneyStyle();
        }
        return moneyStyle;
    }

    /**
     * 获取日期样式
     */
    public CellStyle getDateStyle() {
        if (dateStyle == null) {
            dateStyle = createDateStyle();
        }
        return dateStyle;
    }

    /**
     * 创建标题样式
     */
    private CellStyle createTitleStyle() {
        CellStyle style = workbook.createCellStyle();
        
        Font font = workbook.createFont();
        font.setBold(config.isBoldTitle());
        font.setFontHeightInPoints(config.getTitleFontSize());
        style.setFont(font);
        
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(config.getVerticalAlignment());
        
        style.setFillForegroundColor(hexToColor(config.getTitleBackgroundColor()));
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        
        style.setBorderTop(config.getBorderStyle());
        style.setBorderBottom(config.getBorderStyle());
        style.setBorderLeft(config.getBorderStyle());
        style.setBorderRight(config.getBorderStyle());
        
        return style;
    }

    /**
     * 创建表头样式
     */
    private CellStyle createHeaderStyle() {
        CellStyle style = workbook.createCellStyle();
        
        Font font = workbook.createFont();
        font.setBold(config.isBoldHeader());
        font.setFontHeightInPoints(config.getHeaderFontSize());
        style.setFont(font);
        
        style.setAlignment(config.getHeaderAlignment());
        style.setVerticalAlignment(config.getVerticalAlignment());
        
        style.setFillForegroundColor(hexToColor(config.getHeaderBackgroundColor()));
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        
        style.setBorderTop(config.getBorderStyle());
        style.setBorderBottom(config.getBorderStyle());
        style.setBorderLeft(config.getBorderStyle());
        style.setBorderRight(config.getBorderStyle());
        
        return style;
    }

    /**
     * 创建数据单元格样式
     */
    private CellStyle createDataStyle() {
        CellStyle style = workbook.createCellStyle();
        
        Font font = workbook.createFont();
        font.setFontHeightInPoints(config.getDataFontSize());
        style.setFont(font);
        
        style.setAlignment(config.getDataAlignment());
        style.setVerticalAlignment(config.getVerticalAlignment());
        
        style.setBorderTop(config.getBorderStyle());
        style.setBorderBottom(config.getBorderStyle());
        style.setBorderLeft(config.getBorderStyle());
        style.setBorderRight(config.getBorderStyle());
        
        return style;
    }

    /**
     * 创建金额样式
     */
    private CellStyle createMoneyStyle() {
        CellStyle style = createDataStyle();
        DataFormat format = workbook.createDataFormat();
        style.setDataFormat(format.getFormat("#,##0.00"));
        style.setAlignment(HorizontalAlignment.RIGHT);
        return style;
    }

    /**
     * 创建日期样式
     */
    private CellStyle createDateStyle() {
        CellStyle style = createDataStyle();
        DataFormat format = workbook.createDataFormat();
        style.setDataFormat(format.getFormat("yyyy-MM-dd HH:mm:ss"));
        return style;
    }

    /**
     * 十六进制颜色转POI颜色索引
     */
    private short hexToColor(String hexColor) {
        if (hexColor == null || hexColor.isEmpty()) {
            return IndexedColors.GREY_25_PERCENT.getIndex();
        }
        
        try {
            // 移除#号
            String cleanHex = hexColor.replace("#", "");
            
            // 解析RGB
            int r = Integer.parseInt(cleanHex.substring(0, 2), 16);
            int g = Integer.parseInt(cleanHex.substring(2, 4), 16);
            int b = Integer.parseInt(cleanHex.substring(4, 6), 16);
            
            // 使用预定义颜色查找最接近的匹配
            return findNearestColor(r, g, b);
            
        } catch (Exception e) {
            return IndexedColors.GREY_25_PERCENT.getIndex();
        }
    }

    /**
     * 查找最接近的预定义颜色
     */
    private short findNearestColor(int r, int g, int b) {
        // 使用预定义的颜色映射（POI 3.17兼容）
        ColorDistance[] colors = {
            new ColorDistance(IndexedColors.WHITE.getIndex(), 255, 255, 255),
            new ColorDistance(IndexedColors.GREY_25_PERCENT.getIndex(), 191, 191, 191),
            new ColorDistance(IndexedColors.GREY_50_PERCENT.getIndex(), 128, 128, 128),
            new ColorDistance(IndexedColors.LIGHT_BLUE.getIndex(), 173, 216, 230),
            new ColorDistance(IndexedColors.LIGHT_GREEN.getIndex(), 144, 238, 144),
            new ColorDistance(IndexedColors.LIGHT_YELLOW.getIndex(), 255, 255, 224),
            new ColorDistance(IndexedColors.LIGHT_ORANGE.getIndex(), 255, 200, 140),
            new ColorDistance(IndexedColors.CORAL.getIndex(), 255, 127, 127),
            new ColorDistance(IndexedColors.ROSE.getIndex(), 255, 153, 153),
            new ColorDistance(IndexedColors.SKY_BLUE.getIndex(), 135, 206, 235),
            new ColorDistance(IndexedColors.LAVENDER.getIndex(), 230, 230, 250),
            new ColorDistance(IndexedColors.TAN.getIndex(), 210, 180, 140),
            new ColorDistance(IndexedColors.SEA_GREEN.getIndex(), 46, 139, 87),
            new ColorDistance(IndexedColors.LEMON_CHIFFON.getIndex(), 255, 250, 205)
        };
        
        int minDistance = Integer.MAX_VALUE;
        short result = IndexedColors.GREY_25_PERCENT.getIndex();
        
        for (ColorDistance cd : colors) {
            int distance = Math.abs(r - cd.r) + Math.abs(g - cd.g) + Math.abs(b - cd.b);
            if (distance < minDistance) {
                minDistance = distance;
                result = cd.index;
            }
        }
        
        return result;
    }

    /**
     * 颜色距离辅助类
     */
    private static class ColorDistance {
        final short index;
        final int r, g, b;
        
        ColorDistance(short index, int r, int g, int b) {
            this.index = index;
            this.r = r;
            this.g = g;
            this.b = b;
        }
    }

    /**
     * 清理缓存（用于重置样式）
     */
    public void clearCache() {
        titleStyle = null;
        headerStyle = null;
        dataStyle = null;
        moneyStyle = null;
        dateStyle = null;
    }
}
