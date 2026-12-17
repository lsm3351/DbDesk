package com.dbdesk.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** 테이블 컬럼. */
public final class ColumnInfo {
    public final String name;
    public final String typeName;
    public final int size;
    public final int scale;
    public final boolean nullable;
    public final boolean pk;
    public final String comment;

    private static final Set<String> SIZED = new HashSet<>(Arrays.asList(
            "CHAR", "NCHAR", "VARCHAR", "VARCHAR2", "NVARCHAR", "NVARCHAR2", "RAW", "BINARY", "VARBINARY",
            "BPCHAR", "CHARACTER", "CHARACTER VARYING", "BIT", "NUMBER", "NUMERIC", "DECIMAL", "FLOAT"));
    private static final Set<String> SCALED = new HashSet<>(Arrays.asList("NUMBER", "NUMERIC", "DECIMAL"));

    public ColumnInfo(String name, String typeName, int size, int scale, boolean nullable, boolean pk, String comment) {
        this.name = name;
        this.typeName = typeName == null ? "" : typeName;
        this.size = size;
        this.scale = scale;
        this.nullable = nullable;
        this.pk = pk;
        this.comment = comment == null ? "" : comment.trim();
    }

    /** VARCHAR2(100), NUMBER(10,2) 형태. */
    public String typeDisplay() {
        String t = typeName;
        if (t.contains("(")) return t;
        String u = t.toUpperCase(Locale.ROOT);
        if (!SIZED.contains(u) || size <= 0 || size > 100000) return t;
        if (SCALED.contains(u) && scale > 0 && scale != 127) return t + "(" + size + "," + scale + ")";
        return t + "(" + size + ")";
    }

    @Override
    public String toString() {
        return name;
    }
}
