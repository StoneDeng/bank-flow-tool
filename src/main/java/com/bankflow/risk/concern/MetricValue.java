package com.bankflow.risk.concern;

import java.math.BigDecimal;

public class MetricValue {
    private final String name;
    private final BigDecimal numericValue;
    private final String textValue;
    private final String unit;
    private final String sourceField;

    private MetricValue(String name, BigDecimal numericValue, String textValue,
                        String unit, String sourceField) {
        this.name = name;
        this.numericValue = numericValue;
        this.textValue = textValue;
        this.unit = unit;
        this.sourceField = sourceField;
    }

    public static MetricValue number(String name, BigDecimal value, String unit, String sourceField) {
        return new MetricValue(name, value, null, unit, sourceField);
    }

    public static MetricValue text(String name, String value, String sourceField) {
        return new MetricValue(name, null, value != null ? value : "", "", sourceField);
    }

    public String getName() {
        return name;
    }

    public BigDecimal getNumericValue() {
        return numericValue;
    }

    public String getTextValue() {
        return textValue;
    }

    public String getUnit() {
        return unit;
    }

    public String getSourceField() {
        return sourceField;
    }

    public String getDisplayValue() {
        if (numericValue != null) {
            return numericValue.toPlainString() + (unit == null || unit.isEmpty() ? "" : unit);
        }
        return textValue == null ? "" : textValue;
    }
}
