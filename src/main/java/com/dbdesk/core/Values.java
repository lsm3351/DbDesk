package com.dbdesk.core;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;

/** ResultSet 값 읽기와 화면/파일용 문자열 변환. */
public final class Values {
    private Values() {
    }

    /** 바이너리 값 표시용. */
    public static final class Binary {
        public final byte[] bytes;

        Binary(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("0x");
            int n = Math.min(bytes.length, 32);
            for (int i = 0; i < n; i++) sb.append(String.format("%02X", bytes[i]));
            if (bytes.length > n) sb.append("… (").append(bytes.length).append(" bytes)");
            return sb.toString();
        }
    }

    public static Object read(ResultSet rs, int i, int sqlType, DbType db) throws SQLException {
        Object v;
        switch (sqlType) {
            case Types.DATE:
                // Oracle DATE 에는 시각이 들어 있다
                v = db == DbType.ORACLE ? rs.getTimestamp(i) : rs.getDate(i);
                break;
            case Types.TIMESTAMP:
                v = rs.getTimestamp(i);
                break;
            case Types.TIME:
                v = rs.getString(i);
                break;
            case Types.TIMESTAMP_WITH_TIMEZONE:
            case -101: // Oracle TIMESTAMP WITH TIME ZONE
            case -102: // Oracle TIMESTAMP WITH LOCAL TIME ZONE
                v = rs.getString(i);
                break;
            case Types.CLOB:
            case Types.NCLOB:
            case Types.LONGVARCHAR:
            case Types.LONGNVARCHAR:
            case Types.SQLXML:
                v = rs.getString(i);
                break;
            case Types.BLOB:
            case Types.BINARY:
            case Types.VARBINARY:
            case Types.LONGVARBINARY: {
                byte[] b = rs.getBytes(i);
                v = b == null ? null : new Binary(b);
                break;
            }
            case Types.ARRAY:
            case Types.STRUCT:
            case Types.OTHER:
            case Types.ROWID:
                v = rs.getString(i);
                break;
            default:
                v = rs.getObject(i);
                if (v != null && v.getClass().getName().startsWith("oracle.")) v = rs.getString(i);
                break;
        }
        return rs.wasNull() ? null : v;
    }

    private static final ThreadLocal<SimpleDateFormat> TS = ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));
    private static final ThreadLocal<SimpleDateFormat> DT = ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));

    /** 전체 값 문자열 (복사, 내보내기). null 은 null 로 돌려준다. */
    public static String text(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp) {
            Timestamp t = (Timestamp) v;
            String s = TS.get().format(t);
            int nanos = t.getNanos();
            if (nanos != 0) {
                String f = String.format("%09d", nanos).replaceAll("0+$", "");
                s += "." + f;
            }
            return s;
        }
        if (v instanceof java.sql.Date) return DT.get().format((java.sql.Date) v);
        if (v instanceof BigDecimal) return ((BigDecimal) v).toPlainString();
        if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            return BigDecimal.valueOf(d).toPlainString();
        }
        if (v instanceof byte[]) return new Binary((byte[]) v).toString();
        return v.toString();
    }

    public static boolean isNumber(Object v) {
        return v instanceof Number;
    }

    /** SQL 리터럴 (INSERT 문 복사용). */
    public static String literal(Object v, DbType db) {
        if (v == null) return "NULL";
        if (v instanceof Number) return text(v);
        if (v instanceof Boolean) return db == DbType.ORACLE ? (((Boolean) v) ? "1" : "0") : v.toString().toUpperCase();
        if (v instanceof Timestamp) {
            String s = text(v);
            if (db == DbType.ORACLE) {
                return s.length() > 19 ? "TO_TIMESTAMP('" + s + "', 'YYYY-MM-DD HH24:MI:SS.FF')"
                        : "TO_DATE('" + s + "', 'YYYY-MM-DD HH24:MI:SS')";
            }
            return "'" + s + "'";
        }
        if (v instanceof java.sql.Date) {
            return db == DbType.ORACLE ? "DATE '" + text(v) + "'" : "'" + text(v) + "'";
        }
        if (v instanceof Binary) {
            StringBuilder sb = new StringBuilder();
            for (byte b : ((Binary) v).bytes) sb.append(String.format("%02X", b));
            if (db == DbType.ORACLE) return "HEXTORAW('" + sb + "')";
            if (db == DbType.POSTGRESQL) return "'\\x" + sb + "'::bytea";
            return "X'" + sb + "'";
        }
        String s = v.toString();
        if (db == DbType.MARIADB) s = s.replace("\\", "\\\\"); // MariaDB 는 문자열 안의 \ 를 이스케이프로 읽는다
        return "'" + s.replace("'", "''") + "'";
    }
}
