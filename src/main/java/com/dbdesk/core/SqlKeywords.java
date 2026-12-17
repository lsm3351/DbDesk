package com.dbdesk.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** SQL 키워드 목록 (자동완성, 식별자 따옴표 판단, 별칭 판단에 사용). */
public final class SqlKeywords {
    private SqlKeywords() {
    }

    /** 식별자로 쓰면 따옴표가 필요한 단어 (세 DB 공통으로 흔한 것). */
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "BETWEEN", "BY", "CASE", "CHECK", "COLUMN", "COMMENT",
            "CONNECT", "CONSTRAINT", "CREATE", "CROSS", "CURRENT", "DATE", "DEFAULT", "DELETE", "DESC", "DISTINCT",
            "DROP", "ELSE", "END", "EXCEPT", "EXISTS", "FETCH", "FOR", "FOREIGN", "FROM", "FULL", "GRANT", "GROUP",
            "HAVING", "IN", "INDEX", "INNER", "INSERT", "INTERSECT", "INTO", "IS", "JOIN", "KEY", "LEFT", "LEVEL",
            "LIKE", "LIMIT", "MINUS", "NATURAL", "NOT", "NULL", "NUMBER", "OF", "OFFSET", "ON", "OR", "ORDER",
            "OUTER", "PRIMARY", "PRIOR", "REFERENCES", "RIGHT", "ROW", "ROWNUM", "ROWS", "SELECT", "SET", "SIZE",
            "START", "TABLE", "THEN", "TO", "UNION", "UNIQUE", "UPDATE", "USER", "USING", "VALUES", "VIEW", "WHEN",
            "WHERE", "WITH"));

    /** FROM 절에서 테이블 뒤에 와도 별칭이 아닌 단어. */
    private static final Set<String> NOT_ALIAS = new HashSet<>(Arrays.asList(
            "WHERE", "GROUP", "ORDER", "HAVING", "UNION", "INTERSECT", "MINUS", "EXCEPT", "JOIN", "INNER", "LEFT",
            "RIGHT", "FULL", "OUTER", "CROSS", "NATURAL", "ON", "USING", "LIMIT", "OFFSET", "FETCH", "FOR", "CONNECT",
            "START", "WINDOW", "RETURNING", "SET", "VALUES", "SELECT", "PARTITION", "SAMPLE", "PIVOT", "UNPIVOT",
            "LATERAL", "AS", "WITH", "STRAIGHT_JOIN", "FORCE", "IGNORE", "USE", "WHEN", "THEN", "ELSE", "END", "AND",
            "OR", "NOT", "MODEL", "QUALIFY", "TABLESAMPLE", "APPLY", "LOCK", "INTO", "DEFAULT", "BY", "ONLY"));

    /** 자동완성 키워드와 함수. */
    public static final List<String> COMPLETION = Collections.unmodifiableList(Arrays.asList(
            "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "NULL", "IS NULL", "IS NOT NULL", "IN", "EXISTS",
            "BETWEEN", "LIKE", "AS", "DISTINCT", "GROUP BY", "ORDER BY", "HAVING", "ASC", "DESC", "UNION",
            "UNION ALL", "INTERSECT", "MINUS", "EXCEPT", "JOIN", "INNER JOIN", "LEFT JOIN", "LEFT OUTER JOIN",
            "RIGHT JOIN", "FULL OUTER JOIN", "CROSS JOIN", "ON", "USING", "CASE", "WHEN", "THEN", "ELSE", "END",
            "INSERT INTO", "VALUES", "UPDATE", "SET", "DELETE FROM", "MERGE INTO", "WHEN MATCHED THEN",
            "WHEN NOT MATCHED THEN", "CREATE TABLE", "CREATE INDEX", "CREATE VIEW", "CREATE OR REPLACE VIEW",
            "ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE", "ADD", "MODIFY", "COLUMN", "PRIMARY KEY", "FOREIGN KEY",
            "REFERENCES", "CONSTRAINT", "DEFAULT", "UNIQUE", "CHECK", "COMMENT ON TABLE", "COMMENT ON COLUMN",
            "COMMIT", "ROLLBACK", "GRANT", "REVOKE", "WITH", "RECURSIVE", "OVER", "PARTITION BY", "ROWS", "RANGE",
            "LIMIT", "OFFSET", "FETCH FIRST", "ROWS ONLY", "FOR UPDATE", "NOWAIT", "CONNECT BY", "START WITH",
            "PRIOR", "LEVEL", "ROWNUM", "ROWID", "DUAL", "SYSDATE", "SYSTIMESTAMP", "CURRENT_DATE",
            "CURRENT_TIMESTAMP", "NOW()", "COUNT(*)", "COUNT", "SUM", "AVG", "MIN", "MAX", "NVL", "NVL2", "DECODE",
            "COALESCE", "NULLIF", "IFNULL", "TO_CHAR", "TO_DATE", "TO_NUMBER", "TO_TIMESTAMP", "CAST", "CONVERT",
            "EXTRACT", "SUBSTR", "SUBSTRING", "INSTR", "LENGTH", "TRIM", "LTRIM", "RTRIM", "LPAD", "RPAD", "UPPER",
            "LOWER", "REPLACE", "CONCAT", "ROUND", "TRUNC", "FLOOR", "CEIL", "ABS", "MOD", "ROW_NUMBER()", "RANK()",
            "DENSE_RANK()", "LAG", "LEAD", "LISTAGG", "STRING_AGG", "GROUP_CONCAT", "DATE_FORMAT", "STR_TO_DATE",
            "DATE_ADD", "DATE_SUB", "ADD_MONTHS", "MONTHS_BETWEEN", "LAST_DAY", "REGEXP_LIKE", "REGEXP_REPLACE",
            "REGEXP_SUBSTR", "EXPLAIN", "EXPLAIN PLAN FOR", "SHOW TABLES", "DESC", "VARCHAR2", "VARCHAR", "NUMBER",
            "INTEGER", "BIGINT", "DECIMAL", "NUMERIC", "CHAR", "DATE", "TIMESTAMP", "CLOB", "BLOB", "TEXT",
            "BOOLEAN", "SERIAL", "NOT NULL"));

    public static boolean isReserved(String word) {
        return RESERVED.contains(word.toUpperCase(Locale.ROOT));
    }

    public static boolean isNotAlias(String word) {
        String u = word.toUpperCase(Locale.ROOT);
        return NOT_ALIAS.contains(u) || RESERVED.contains(u);
    }
}
