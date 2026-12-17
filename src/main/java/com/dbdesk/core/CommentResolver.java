package com.dbdesk.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 조회 결과 컬럼마다 테이블 컬럼 코멘트를 찾는다.
 * <ol>
 *   <li>드라이버가 원본 테이블을 알려 주면 (MariaDB, PostgreSQL, H2) 그 테이블의 코멘트</li>
 *   <li>모르면 (Oracle) SQL 의 FROM/JOIN 테이블들에서 같은 이름의 컬럼을 앞에서부터 찾는다</li>
 * </ol>
 */
public final class CommentResolver {
    private CommentResolver() {
    }

    public static void resolve(MetaService meta, ResultData data, String consoleSchema) {
        DbType t = meta.type();
        String def = consoleSchema;
        if (def == null || def.isEmpty()) {
            try {
                def = meta.currentSchema();
            } catch (Exception e) {
                def = "";
            }
        }
        List<SqlTables.TableRef> refs = SqlTables.extract(data.sql, t);
        List<String[]> candidates = new ArrayList<>();
        for (SqlTables.TableRef r : refs) {
            String s = r.normSchema(t);
            candidates.add(new String[]{s == null ? def : s, r.normName(t)});
        }

        for (ResultData.Col col : data.cols) {
            String key = col.name == null ? "" : col.name.toUpperCase(Locale.ROOT);
            String comment = null;
            String src = null;
            if (col.table != null && !col.table.isEmpty()) {
                String schema = col.schema;
                String table = col.table;
                for (SqlTables.TableRef r : refs) {
                    if (r.alias != null && r.alias.equalsIgnoreCase(table)) {
                        table = r.normName(t);
                        if (r.schema != null) schema = r.normSchema(t);
                        break;
                    }
                }
                if (schema == null || schema.isEmpty()) {
                    schema = def;
                    for (SqlTables.TableRef r : refs) {
                        if (r.schema != null && r.normName(t).equalsIgnoreCase(table)) {
                            schema = r.normSchema(t);
                            break;
                        }
                    }
                }
                Map<String, String> m = comments(meta, schema, table);
                if (!m.isEmpty()) {
                    comment = m.get(key);
                    src = table;
                }
            }
            if (comment == null) {
                for (String[] c : candidates) {
                    String v = comments(meta, c[0], c[1]).get(key);
                    if (v != null) {
                        comment = v;
                        src = c[1];
                        break;
                    }
                }
            }
            col.comment = comment == null ? "" : comment;
            col.sourceTable = src;
        }
    }

    private static Map<String, String> comments(MetaService meta, String schema, String table) {
        try {
            return meta.comments(schema, table);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }
}
