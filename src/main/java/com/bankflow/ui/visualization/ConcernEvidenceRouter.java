package com.bankflow.ui.visualization;

import com.bankflow.risk.concern.EvidenceRef;
import com.bankflow.risk.concern.EvidenceType;

import java.time.YearMonth;
import java.util.Map;

/**
 * 关注点证据路由解析：只把 {@link EvidenceRef} 的 filters 解析成页面跳转参数，不持有任何 UI。
 * 规则层写什么过滤条件，这里就原样解析，避免各页签各自猜测、丢掉方向/年份/期间。
 */
public final class ConcernEvidenceRouter {

    private ConcernEvidenceRouter() {
    }

    public static final class Route {
        public final EvidenceType type;
        public final String person;
        public final String sourceKey;
        public final String anomalyType;
        public final Integer year;
        public final String direction;
        public final String counterparty;
        public final YearMonth startMonth;
        public final YearMonth endMonth;

        private Route(EvidenceRef evidence, String person, String anomalyType, Integer year,
                      String direction, String counterparty, YearMonth startMonth, YearMonth endMonth) {
            this.type = evidence.getType();
            this.sourceKey = evidence.getSourceKey();
            this.person = person;
            this.anomalyType = anomalyType;
            this.year = year;
            this.direction = direction;
            this.counterparty = counterparty;
            this.startMonth = startMonth;
            this.endMonth = endMonth;
        }
    }

    public static Route parse(EvidenceRef evidence, String fallbackPerson) {
        if (evidence == null) return null;
        Map<String, Object> filters = evidence.getFilters();
        String person = evidence.getTargetPerson();
        if (person == null || person.trim().isEmpty()) {
            person = fallbackPerson;
        }
        Integer year = parseYear(filters.get("year"));
        if (year == null) {
            year = parseYear(filters.get("coverageStartYear"));
        }
        return new Route(evidence, person,
                text(filters.get("anomalyType")),
                year,
                text(filters.get("direction")),
                text(filters.get("counterparty")),
                parseYearMonth(filters.get("burstStart")),
                parseYearMonth(filters.get("burstEnd")));
    }

    private static String text(Object value) {
        if (value == null) return null;
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static Integer parseYear(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        String text = text(value);
        if (text == null) return null;
        try {
            return Integer.parseInt(text.length() >= 4 ? text.substring(0, 4) : text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static YearMonth parseYearMonth(Object value) {
        String text = text(value);
        if (text == null || text.length() < 7) return null;
        try {
            return YearMonth.parse(text.substring(0, 7));
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
