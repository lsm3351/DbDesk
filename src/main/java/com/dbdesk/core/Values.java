package com.dbdesk.core;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.sql.Blob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.SimpleDateFormat;

/** ResultSet 값 읽기와 화면/파일용 문자열 변환. */
public final class Values {
    private Values() {
    }

    /** 바이너리 값 표시용. 큰 Oracle BLOB 은 앞부분만 들어 있다. */
    public static final class Binary {
        public final byte[] bytes;
        /** DB 에 있는 값의 전체 길이. */
        public final long length;

        Binary(byte[] bytes) {
            this(bytes, bytes.length);
        }

        Binary(byte[] bytes, long length) {
            this.bytes = bytes;
            this.length = length;
        }

        /** 앞부분만 받아서 SQL 로 옮길 수 없는지. */
        public boolean partial() {
            return bytes.length < length;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("0x");
            int n = Math.min(bytes.length, 32);
            for (int i = 0; i < n; i++) sb.append(String.format("%02X", bytes[i]));
            if (length > n) sb.append("… (").append(length).append(" bytes)");
            return sb.toString();
        }
    }

    /** 이보다 큰 Oracle BLOB 은 앞부분만 받는다. HEXTORAW('...') 로 적을 수 있는 최대 크기 (문자열 4000자). */
    private static final int BLOB_FULL = 2000;
    private static final int BLOB_HEAD = 32;

    /** Oracle BLOB: 화면에는 앞 32바이트만 나오므로 파일을 통째로 내려받지 않는다. */
    private static Binary readBlob(ResultSet rs, int i) throws SQLException {
        Blob b = rs.getBlob(i);
        if (b == null) return null;
        long len = b.length();
        byte[] head = len == 0 ? new byte[0] : b.getBytes(1, len <= BLOB_FULL ? (int) len : BLOB_HEAD);
        try {
            // 함수가 만든 임시 BLOB 만 풀어 준다 (보통 BLOB 에 free 를 부르면 서버와 한 번 더 주고받는다)
            Method m = Class.forName("oracle.jdbc.OracleBlob", false, b.getClass().getClassLoader()).getMethod("isTemporary");
            if (Boolean.TRUE.equals(m.invoke(b))) b.free();
        } catch (ReflectiveOperationException | SQLException | RuntimeException ignored) {
            // 접속을 끊을 때 풀린다
        }
        return new Binary(head == null ? new byte[0] : head, len);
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
                if (db == DbType.ORACLE) return readBlob(rs, i);
                // 다른 DB 는 행과 함께 값 전체가 이미 와 있다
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

    /** 앞부분만 받은 큰 BLOB 값인지. */
    public static boolean partial(Object v) {
        return v instanceof Binary && ((Binary) v).partial();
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
            if (((Binary) v).partial()) return "NULL /* BLOB " + ((Binary) v).length + " bytes 생략 */";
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
