package com.bankflow.model;

/**
 * 单个数据源的采集状态。
 * 用于区分“查过但没有”和“根本没采到”，避免把未采集/解析失败渲染成“未发现”。
 */
public class DataSourceStatus {

    /** 数据源状态 */
    public enum State {
        COLLECTED("已采集，有数据"),
        COLLECTED_EMPTY("已采集，无记录"),
        NOT_COLLECTED("未采集"),
        PARSE_FAILED("解析失败");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    private final String key;
    private final String label;
    private State state;
    private int fileCount;
    private int rowCount;
    private String detail = "";

    public DataSourceStatus(String key, String label) {
        this.key = key;
        this.label = label;
        this.state = State.NOT_COLLECTED;
    }

    public static DataSourceStatus collected(String key, String label, int files, int rows) {
        DataSourceStatus s = new DataSourceStatus(key, label);
        s.fileCount = Math.max(files, 0);
        s.rowCount = Math.max(rows, 0);
        s.state = s.rowCount > 0 ? State.COLLECTED : State.COLLECTED_EMPTY;
        return s;
    }

    public static DataSourceStatus notCollected(String key, String label, String detail) {
        DataSourceStatus s = new DataSourceStatus(key, label);
        s.state = State.NOT_COLLECTED;
        s.detail = detail != null ? detail : "";
        return s;
    }

    public static DataSourceStatus parseFailed(String key, String label, int files, String message) {
        DataSourceStatus s = new DataSourceStatus(key, label);
        s.fileCount = Math.max(files, 0);
        s.state = State.PARSE_FAILED;
        s.detail = message != null ? message : "";
        return s;
    }

    /**
     * 合并同一数据源的多批次结果。
     * 优先级：有数据 > 解析失败 > 已采集为空 > 未采集；任一解析失败且无数据时保留失败状态。
     */
    public void merge(DataSourceStatus other) {
        if (other == null) return;
        this.fileCount += other.fileCount;
        this.rowCount += other.rowCount;
        if (other.state == State.COLLECTED || this.state == State.COLLECTED) {
            this.state = this.rowCount > 0 ? State.COLLECTED : State.COLLECTED_EMPTY;
        } else if (other.state == State.PARSE_FAILED || this.state == State.PARSE_FAILED) {
            this.state = State.PARSE_FAILED;
        } else if (other.state == State.COLLECTED_EMPTY || this.state == State.COLLECTED_EMPTY) {
            this.state = State.COLLECTED_EMPTY;
        } else {
            this.state = State.NOT_COLLECTED;
        }
        if (other.detail != null && !other.detail.isEmpty()) {
            this.detail = this.detail.isEmpty() ? other.detail : this.detail + "；" + other.detail;
        }
    }

    public String getKey() {
        return key;
    }

    public String getLabel() {
        return label;
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }

    public int getFileCount() {
        return fileCount;
    }

    public int getRowCount() {
        return rowCount;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail != null ? detail : "";
    }

    /** 是否存在可判断的数据（有数据或确认采集为空） */
    public boolean isJudgable() {
        return state == State.COLLECTED || state == State.COLLECTED_EMPTY;
    }

    @Override
    public String toString() {
        return label + "：" + state.getLabel()
                + (fileCount > 0 || rowCount > 0 ? "（文件 " + fileCount + "，记录 " + rowCount + "）" : "")
                + (detail.isEmpty() ? "" : " - " + detail);
    }
}
