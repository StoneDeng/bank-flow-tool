package com.bankflow.analysis;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 法定节假日日历：按国务院办公厅历年放假通知维护放假区间与调休补班日。
 * <p>
 * 配置见 {@code src/main/resources/holiday-calendar.properties}：
 * <ul>
 *   <li>{@code H.<年份>.<序号>=名称|开始日期|结束日期} 放假区间（可跨月、跨年）</li>
 *   <li>{@code W.<年份>=日期,日期} 调休补班日（仅记录，不参与「节前三天」判定）</li>
 * </ul>
 * 判定口径：
 * <ul>
 *   <li>节假日：落在任一放假区间内；</li>
 *   <li>节前三天：放假开始日前推 3 个自然日（含跨月、跨年），期间即使是补班日也算；</li>
 *   <li>其他：以上都不属于；未配置年份的记录只判为其他，并由分析层给出「该年日历未配置」提示。</li>
 * </ul>
 * 逐日结果在 {@link #CACHE} 中缓存，分类只需在分析阶段做一次。
 */
public final class HolidayCalendar {

    /** 时间性质三态 */
    public enum TimeNature {
        HOLIDAY("节假日"),
        PRE_HOLIDAY("节前三天"),
        OTHER("其他");

        private final String label;

        TimeNature(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final String RESOURCE = "/holiday-calendar.properties";
    private static final Map<LocalDate, TimeNature> CACHE = new ConcurrentHashMap<>();
    private static final List<LocalDate[]> HOLIDAY_RANGES = new ArrayList<>();
    private static final Set<Integer> CONFIGURED_YEARS = new HashSet<>();

    static {
        load();
    }

    private HolidayCalendar() {
    }

    /** 交易日期的时间性质（结果缓存，重复调用不再重新遍历日历） */
    public static TimeNature classify(LocalDate date) {
        if (date == null) return TimeNature.OTHER;
        return CACHE.computeIfAbsent(date, HolidayCalendar::computeNature);
    }

    /** 该年份是否在日历配置范围内 */
    public static boolean isCoveredYear(int year) {
        return CONFIGURED_YEARS.contains(year);
    }

    private static TimeNature computeNature(LocalDate date) {
        for (LocalDate[] range : HOLIDAY_RANGES) {
            if (!date.isBefore(range[0]) && !date.isAfter(range[1])) {
                return TimeNature.HOLIDAY;
            }
        }
        for (LocalDate[] range : HOLIDAY_RANGES) {
            LocalDate start = range[0];
            LocalDate windowStart = start.minusDays(3);
            if (!date.isBefore(windowStart) && date.isBefore(start)) {
                return TimeNature.PRE_HOLIDAY;
            }
        }
        return TimeNature.OTHER;
    }

    private static void load() {
        Properties props = new Properties();
        try (InputStream in = HolidayCalendar.class.getResourceAsStream(RESOURCE)) {
            if (in == null) return;
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        } catch (Exception ignore) {
            return;
        }
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("H.")) {
                addHolidayRange(key, props.getProperty(key));
            } else if (key.startsWith("W.")) {
                addWorkdays(key);
            }
        }
        // 按开始日期排序，便于排查配置；判定结果与顺序无关
        HOLIDAY_RANGES.sort(Comparator.comparing((LocalDate[] r) -> r[0]));
    }

    private static void addHolidayRange(String key, String value) {
        if (value == null) return;
        String[] parts = value.split("\\|");
        if (parts.length < 3) return;
        try {
            LocalDate start = LocalDate.parse(parts[1].trim());
            LocalDate end = LocalDate.parse(parts[2].trim());
            if (start.isAfter(end)) return;
            HOLIDAY_RANGES.add(new LocalDate[]{start, end});
            String[] keyParts = key.split("\\.");
            if (keyParts.length >= 2) {
                CONFIGURED_YEARS.add(Integer.parseInt(keyParts[1]));
            }
        } catch (Exception ignore) {
            // 单条配置写错不影响其它年份
        }
    }

    private static void addWorkdays(String key) {
        String[] keyParts = key.split("\\.");
        if (keyParts.length < 2) return;
        try {
            CONFIGURED_YEARS.add(Integer.parseInt(keyParts[1]));
        } catch (Exception ignore) {
            // 年份写错时忽略该行
        }
    }

    /** 只读视图，供排查配置使用 */
    public static List<LocalDate[]> holidayRanges() {
        return Collections.unmodifiableList(HOLIDAY_RANGES);
    }
}
