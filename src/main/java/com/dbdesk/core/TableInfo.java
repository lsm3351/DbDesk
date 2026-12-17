package com.dbdesk.core;

/** 테이블 또는 뷰. */
public final class TableInfo {
    public final String schema;
    public final String name;
    /** TABLE 또는 VIEW */
    public final String type;
    public final String comment;

    public TableInfo(String schema, String name, String type, String comment) {
        this.schema = schema;
        this.name = name;
        this.type = type == null ? "TABLE" : type;
        this.comment = comment == null ? "" : comment.trim();
    }

    public boolean isView() {
        return "VIEW".equals(type);
    }

    @Override
    public String toString() {
        return name;
    }
}
