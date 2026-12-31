package com.dbdesk.core;

import com.dbdesk.core.SqlTables.TK;
import com.dbdesk.core.SqlTables.Tok;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 문장 하나를 단어로 나누고, 어느 단어가 테이블·별칭·컬럼 자리에 있는지 찾는다.
 * 틀린 곳 찾기(SqlChecker)와 색칠하기(SqlColorizer)가 같이 쓴다.
 */
class SqlWords {

    static Set<String> set(String words) {
        return new HashSet<>(Arrays.asList(words.split(" ")));
    }

    /** 이름이 아닌 단어: 세 DB 의 키워드, 타입, 괄호 없이 쓰는 함수와 가짜 컬럼. 이 단어는 없는 컬럼으로 보지 않는다. */
    static final Set<String> KNOWN = set("ABORT ABSOLUTE ACCESS ACCESSIBLE ACTION ADD ADMIN AFTER AGAINST AGGREGATE ALGORITHM ALL ALTER "
            + "ALWAYS ANALYSE ANALYZE AND ANY APPLY ARRAY AS ASC ASENSITIVE ASYMMETRIC AT AUDIT AUTHORIZATION AUTO_INCREMENT AUTONOMOUS_TRANSACTION "
            + "BACKUP BACKWARD BEFORE BEGIN BERNOULLI BETWEEN BFILE BIGINT BIGSERIAL BINARY BINARY_DOUBLE BINARY_FLOAT BINARY_INTEGER BIT BLOB "
            + "BLOCK BODY BOOL BOOLEAN BOTH BREADTH BTREE BUFFER BULK BY BYTE BYTEA CACHE CALL CALLED CASCADE CASCADED CASE CAST CATALOG CENTURY "
            + "CHAIN CHANGE CHAR CHARACTER CHARSET CHECK CHECKSUM CIDR CLOB CLOSE CLUSTER COLLATE COLLATION COLLECT COLUMN COLUMN_VALUE COLUMNS "
            + "COMMENT COMMIT COMMITTED COMPRESS CONCURRENTLY CONDITION CONFLICT CONNECT CONNECT_BY_ISCYCLE CONNECT_BY_ISLEAF CONNECT_BY_ROOT "
            + "CONNECTION CONSTRAINT CONSTRAINTS CONTAINS CONTENT CONTINUE CONVERT COPY COST CREATE CROSS CSV CTID CMIN CMAX CUBE CURRENT "
            + "CURRENT_CATALOG CURRENT_DATE CURRENT_ROLE CURRENT_SCHEMA CURRENT_TIME CURRENT_TIMESTAMP CURRENT_USER CURRVAL CURSOR CYCLE DATABASE "
            + "DATABASES DATE DATETIME DAY DAYS DAY_HOUR DAY_MICROSECOND DAY_MINUTE DAY_SECOND DBTIMEZONE DEC DECADE DECIMAL DECLARE DEFAULT "
            + "DEFAULTS DEFERRABLE DEFERRED DEFINER DELAYED DELETE DELETING DELIMITER DENSE DENSE_RANK DEPTH DESC DESCRIBE DETERMINISTIC DIMENSION "
            + "DISABLE DISCARD DISTINCT DISTINCTROW DIV DO DOCUMENT DOMAIN DOUBLE DOW DOY DROP DUAL DUMPFILE DUPLICATE DYNAMIC EACH ELSE ELSEIF "
            + "ELSIF EMPTY ENABLE ENCLOSED ENCODING END ENGINE ENUM EPOCH ERRORS ESCAPE ESCAPED EVENT EVERY EXCEPT EXCEPTION EXCHANGE EXCLUDE "
            + "EXCLUDED EXCLUDING EXCLUSIVE EXEC EXECUTE EXISTS EXIT EXPANSION EXPLAIN EXTENDED EXTENSION EXTERNAL EXTRACT FALSE FAST FETCH FIELDS "
            + "FILTER FINAL FIRST FIXED FLASHBACK FLOAT FLOAT4 FLOAT8 FLUSH FOLLOWING FOLLOWS FOR FORCE FOREIGN FORMAT FORWARD FREEZE FROM FULL "
            + "FULLTEXT FUNCTION GENERATED GET GLOBAL GRANT GROUP GROUPING GROUPS HANDLER HASH HAVING HEADER HIGH_PRIORITY HOLD HOUR "
            + "HOUR_MICROSECOND HOUR_MINUTE HOUR_SECOND IDENTIFIED IDENTITY IF IGNORE ILIKE IMMEDIATE IMMUTABLE IMPORT IN INCLUDE INCLUDING "
            + "INCREMENT INDEX INDEXES INET INFILE INFINITE INHERIT INHERITS INITIAL INITIALLY INNER INOUT INSENSITIVE INSERT INSERTING INSTEAD "
            + "INT INT1 INT2 INT3 INT4 INT8 INTEGER INTERSECT INTERVAL INTO INVISIBLE INVOKER IS ISNULL ISODOW ISOLATION ISOYEAR ITERATE "
            + "ITERATION_NUMBER JOIN JSON JSONB KEEP KEY KEYS KILL LANGUAGE LARGE LAST LATERAL LEADING LEAVE LEFT LESS LEVEL LIKE LIKE2 LIKE4 "
            + "LIKEC LIMIT LINEAR LINES LINK LISTEN LOAD LOCAL LOCALTIME LOCALTIMESTAMP LOCK LOCKED LOGGED LOGGING LONG LONGBLOB LONGTEXT LOOP "
            + "LOW_PRIORITY MATCH MATCHED MATCH_RECOGNIZE MATERIALIZED MAXVALUE MEASURES MEDIUMBLOB MEDIUMINT MEDIUMTEXT MEMBER MERGE MICROSECOND "
            + "MICROSECONDS MILLENNIUM MILLISECOND MILLISECONDS MINUS MINUTE MINUTE_MICROSECOND MINUTE_SECOND MINVALUE MOD MODE MODEL MODIFIES "
            + "MODIFY MONEY MONTH MOVE MULTISET NATIONAL NATURAL NAV NCHAR NCLOB NEW NEXT NEXTVAL NFC NFD NFKC NFKD NO NOCACHE NOCOPY NOCYCLE "
            + "NOLOGGING NONE NORMALIZE NOT NOTHING NOTNULL NOWAIT NULL NULLS NUMBER NUMERIC NVARCHAR NVARCHAR2 OBJECT OF OFF OFFSET OID OIDS OLD "
            + "ON ONLINE ONLY OPEN OPERATOR OPTIMIZE OPTION OPTIONALLY OPTIONS OR ORA_ROWSCN ORDER ORDINALITY OTHERS OUT OUTER OUTFILE OVER "
            + "OVERFLOW OVERLAPS OVERLAY OVERRIDING OWNER PACKAGE PARALLEL PARTIAL PARTITION PARTITIONS PASSING PATH PATTERN PERCENT PERIOD PIVOT "
            + "PLACING PLAN PLS_INTEGER POSITION PRECEDES PRECEDING PRECISION PREPARE PRESERVE PRIMARY PRIOR PRIVILEGES PROCEDURE PUBLIC PURGE "
            + "QUALIFY QUARTER QUERY QUICK RANGE RAW READ READS READ_WRITE REAL RECURSIVE REF REFERENCE REFERENCES REFERENCING REFRESH REGCLASS "
            + "REGEXP REGPROC REGTYPE RELATIVE RELEASE RENAME REPEAT REPEATABLE REPLACE REQUIRE RESET RESPECT RESTART RESTRICT RETURN RETURNING "
            + "RETURNS REVOKE RIGHT RLIKE ROLLBACK ROLLUP ROW ROWID ROWNUM ROWS RULES SAMPLE SAVEPOINT SCHEMA SCHEMAS SCN SCROLL SEARCH SECOND "
            + "SECONDS SECOND_MICROSECOND SECURITY SELECT SENSITIVE SEPARATOR SEQUENCE SEQUENTIAL SERIAL SERIALIZABLE SESSION SESSIONTIMEZONE "
            + "SESSION_USER SET SETOF SETS SHARE SHOW SIBLINGS SIGNAL SIGNED SIMILAR SIMPLE SINGLE SIZE SKIP SLOW SMALLINT SMALLSERIAL SNAPSHOT "
            + "SOME SOUNDS SPATIAL SPECIFIC SQL SQLCODE SQLERRM SQL_BIG_RESULT SQL_BUFFER_RESULT SQL_CACHE SQL_CALC_FOUND_ROWS SQL_NO_CACHE "
            + "SQL_SMALL_RESULT START STARTING STATEMENT STATISTICS STORAGE STORED STRAIGHT_JOIN STRICT SUBMULTISET SUBPARTITION SUBSET SYMMETRIC "
            + "SYNONYM SYSDATE SYSTEM SYSTEM_TIME SYSTEM_USER SYSTIMESTAMP TABLE TABLEOID TABLES TABLESAMPLE TABLESPACE TEMP TEMPORARY TERMINATED "
            + "TEXT THAN THEN TIES TIME TIMESTAMP TIMESTAMPTZ TIMETZ TIMEZONE TIMEZONE_ABBR TIMEZONE_HOUR TIMEZONE_MINUTE TIMEZONE_REGION "
            + "TINYBLOB TINYINT TINYTEXT TO TOP TRAILING TRANSACTION TREAT TRIGGER TRIM TRUE TRUNCATE TSQUERY TSVECTOR TYPE UID UNBOUNDED "
            + "UNCOMMITTED UNDER UNION UNIQUE UNKNOWN UNLIMITED UNLOCK UNLOGGED UNNEST UNPIVOT UNSIGNED UNTIL UPDATE UPDATED UPDATING UPSERT "
            + "UROWID USAGE USE USER USING UTC_DATE UTC_TIME UTC_TIMESTAMP UUID VACUUM VALIDATE VALUE VALUES VARBINARY VARBIT VARCHAR VARCHAR2 "
            + "VARCHARACTER VARIADIC VARYING VERBOSE VERSIONS VERSIONS_ENDSCN VERSIONS_ENDTIME VERSIONS_OPERATION VERSIONS_STARTSCN "
            + "VERSIONS_STARTTIME VERSIONS_XID VIEW VIRTUAL VISIBLE VOLATILE WAIT WEEK WHEN WHERE WHILE WINDOW WITH WITHIN WITHOUT WORK WRITE XID "
            + "XMAX XMIN XML XMLTYPE XOR YEAR YEAR_MONTH ZEROFILL ZONE");

    /** 바로 뒤에 값이나 컬럼이 와야 하는 단어. 이 뒤에 있는 모르는 단어만 컬럼으로 보고 확인한다. */
    static final Set<String> BEFORE_VALUE = set("SELECT DISTINCT DISTINCTROW UNIQUE ALL WHERE AND OR NOT ON BY HAVING SET WHEN THEN ELSE CASE "
            + "BETWEEN LIKE ILIKE RLIKE REGEXP IN PRIOR RETURNING DIV XOR ESCAPE CONNECT_BY_ROOT STRAIGHT_JOIN SQL_CALC_FOUND_ROWS SQL_NO_CACHE "
            + "INTERVAL");

    /** 값으로 끝나는 단어 (뒤에 별칭이나 연산자가 온다). */
    static final Set<String> VALUE_WORDS = set("NULL TRUE FALSE END SYSDATE SYSTIMESTAMP ROWNUM LEVEL USER CURRENT_DATE CURRENT_TIME "
            + "CURRENT_TIMESTAMP LOCALTIMESTAMP ROWID");

    /** FROM 절 등에 나온 테이블. */
    static final class Ref {
        String schema;
        String name;
        String alias;
        Tok tok;
        /** WITH 로 만든 이름 등 컬럼을 알 수 없는 것. */
        boolean derived;
        Frame frame;
    }

    /** 괄호 하나의 안쪽 (맨 바깥도 하나). */
    static final class Frame {
        final Frame parent;
        boolean inFrom;
        boolean query;       // SELECT 나 DELETE 가 나온 괄호 (EXTRACT(YEAR FROM x) 의 FROM 과 가른다)
        boolean insert;
        boolean skip;        // 인덱스/파티션 이름 등 컬럼이 아닌 것
        boolean define;      // WITH x (a, b) 처럼 이름을 새로 만드는 괄호

        Frame(Frame parent) {
            this.parent = parent;
        }

        /** 이 자리가 속한 조회 (함수 괄호 등이면 그 바깥의 조회). */
        Frame scope() {
            Frame f = this;
            while (!f.query && f.parent != null) f = f.parent;
            return f;
        }
    }

    static final Tok NONE = new Tok(TK.OTHER, "", 0, 0);

    static String up(String s) {
        return s.toUpperCase(Locale.ROOT);
    }

    final SqlSplitter.Stmt s;
    final DbType db;
    final List<Tok> toks;
    final int n;

    final List<Ref> refs = new ArrayList<>();
    final Set<String> defined = new HashSet<>();   // 별칭, WITH 이름 등 이 문장이 만든 이름
    final Set<String> ctes = new HashSet<>();
    final Set<String> subAliases = new HashSet<>(); // 하위 조회에 붙인 별칭
    final Set<Integer> done = new HashSet<>();     // 이름 검사에서 뺄 토큰
    final Set<Integer> defineParens = new HashSet<>();
    final Set<Integer> joinParens = new HashSet<>();
    boolean opaque;                                // 컬럼을 알 수 없는 테이블이 있음
    final Set<Integer> tableToks = new HashSet<>(); // 테이블 이름 (스키마 포함)
    final Set<Integer> skipped = new HashSet<>();   // 인덱스, 파티션 이름 등
    final Frame[] frames;                           // 토큰마다 들어 있는 괄호
    private Frame cur;

    SqlWords(SqlSplitter.Stmt s, DbType db) {
        this.s = s;
        this.db = db;
        this.toks = SqlTables.lex(s.sql, db);
        this.n = toks.size();
        this.frames = new Frame[n];
    }

    Tok at(int i) {
        return i >= 0 && i < n ? toks.get(i) : NONE;
    }

    /** 첫 단어 (대문자). 단어로 시작하지 않으면 null ({call ...}, @파일 등은 보지 않는다). */
    String first() {
        int i = 0;
        while (at(i).sym('(')) i++;
        return at(i).kind == TK.WORD ? up(at(i).text) : null;
    }

    boolean known(Tok k) {
        return k.kind == TK.WORD && KNOWN.contains(up(k.text));
    }

    boolean number(Tok k) {
        return k.kind == TK.WORD && Character.isDigit(k.text.charAt(0));
    }

    /** 문자열 (MariaDB 는 큰따옴표도 문자열). */
    boolean string(Tok k) {
        return k.kind == TK.OTHER && k.text.equals("'")
                || k.kind == TK.QUOTED && db == DbType.MARIADB && s.sql.charAt(k.pos) == '"';
    }

    boolean valueEnd(int i) {
        Tok k = at(i);
        if (k == NONE) return false;
        if (k.kind == TK.QUOTED || string(k) || k.sym(')') || k.text.equals("]") || k.text.equals("?")) return true;
        if (k.text.equals("*")) return at(i - 1).word("SELECT") || at(i - 1).sym(',') || at(i - 1).sym('.') || at(i - 1).word("DISTINCT");
        return k.kind == TK.WORD && (!known(k) || VALUE_WORDS.contains(up(k.text)));
    }

    boolean valueStart(int i) {
        Tok k = at(i);
        if (k == NONE) return false;
        if (k.kind == TK.QUOTED || string(k) || k.text.equals("?")) return true;
        return k.kind == TK.WORD && (!known(k) || VALUE_WORDS.contains(up(k.text)) && !k.word("END")
                || k.word("NOT") || k.word("EXISTS") || k.word("CASE") || k.word("DATE") || k.word("INTERVAL"));
    }

    /** WITH x (a, b) AS (...) 와 WINDOW w AS (...) 의 이름. */
    void ctes() {
        Deque<Integer> st = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            Tok k = toks.get(i);
            if (k.sym('(')) {
                st.push(i);
                continue;
            }
            int open = k.sym(')') && !st.isEmpty() ? st.pop() : -1;
            if (!at(i + 1).word("AS")) continue;
            int j = i + 2;
            if (at(j).word("NOT")) j++;
            if (at(j).word("MATERIALIZED")) j++;
            if (!at(j).sym('(')) continue;
            int name = open > 0 ? open - 1 : i;
            Tok nm = at(name);
            if (nm.kind != TK.QUOTED && (nm.kind != TK.WORD || known(nm))) continue;
            ctes.add(up(nm.text));
            defined.add(up(nm.text));
            if (open > 0) defineParens.add(open);
        }
    }

    void tables(String verb) {
        Deque<Frame> st = new ArrayDeque<>();
        Frame f = new Frame(null);
        f.insert = verb.equals("INSERT") || verb.equals("MERGE") || verb.equals("REPLACE");
        if (f.insert && !verb.equals("MERGE")) {
            int j = 1;
            while (at(j).word("LOW_PRIORITY") || at(j).word("DELAYED") || at(j).word("HIGH_PRIORITY") || at(j).word("IGNORE")
                    || at(j).word("ALL") || at(j).word("FIRST")) j++;
            if (!at(j).word("INTO") && !at(j).word("WHEN")) opaque = true; // INTO 를 뺀 INSERT
        }
        for (int i = 0; i < n; i++) {
            Tok k = toks.get(i);
            Tok p = at(i - 1);
            Tok x = at(i + 1);
            cur = frames[i] = f;
            if (k.sym('(')) {
                st.push(f);
                Frame g = new Frame(f);
                g.skip = f.skip || skipParen(i);
                g.define = defineParens.contains(i);
                if (joinParens.contains(i)) g.inFrom = true;
                cur = f = g;
                if (g.inFrom) i = table(i + 1, false) - 1;
                continue;
            }
            if (k.sym(')')) {
                if (!st.isEmpty()) f = st.pop();
                continue;
            }
            if (f.skip || f.define) {
                done.add(i);
                if (f.skip) skipped.add(i);
                if (f.define) defined.add(up(k.text));
                continue;
            }
            if (k.sym(',') && f.inFrom) {
                i = table(i + 1, false) - 1;
                continue;
            }
            if (k.kind != TK.WORD || p.sym('.') || x.sym('.')) continue;
            switch (up(k.text)) {
                case "SELECT":
                    f.query = true;
                    f.insert = false;
                    f.inFrom = false;
                    break;
                case "DELETE":
                    f.query = true;
                    break;
                case "FROM":
                    if (!f.query || p.word("DISTINCT")) break; // EXTRACT(YEAR FROM x), IS DISTINCT FROM
                    f.inFrom = true;
                    i = table(i + 1, false) - 1;
                    break;
                case "JOIN": case "APPLY":
                    i = table(i + 1, false) - 1;
                    break;
                case "STRAIGHT_JOIN":
                    if (f.inFrom) i = table(i + 1, false) - 1;
                    break;
                case "UPDATE":
                    if (p != NONE && !p.sym(')') && !p.sym('(')) break; // FOR UPDATE, ON DUPLICATE KEY UPDATE, THEN UPDATE
                    while (at(i + 1).word("LOW_PRIORITY") || at(i + 1).word("IGNORE")) i++;
                    f.inFrom = true;
                    f.query = true; // PG: UPDATE a SET ... FROM b
                    i = table(i + 1, true) - 1;
                    break;
                case "INSERT": case "MERGE":
                    if (p.sym('(') || p.sym(')')) f.insert = true; // WITH 안이나 뒤의 INSERT
                    break;
                case "INTO":
                    if (f.insert) i = table(i + 1, true) - 1;
                    else done.add(i + 1); // SELECT INTO 변수/새 테이블
                    break;
                case "USING":
                    if (st.isEmpty() && (verb.equals("MERGE") || verb.equals("DELETE")) && (!x.sym('(') || queryAt(i + 1))) {
                        if (verb.equals("DELETE")) f.inFrom = true;
                        i = table(i + 1, false) - 1;
                    }
                    break;
                case "INDEX": case "KEY":
                    if (x.word("FOR")) opaque = true; // USE INDEX FOR JOIN (...)
                    break;
                case "RETURNING":
                    f.insert = false;
                    f.inFrom = false;
                    break;
                case "WHERE": case "GROUP": case "ORDER": case "HAVING": case "UNION": case "INTERSECT": case "MINUS": case "EXCEPT":
                case "CONNECT": case "START": case "LIMIT": case "OFFSET": case "FETCH": case "FOR": case "WINDOW": case "SET": case "VALUES":
                    f.inFrom = false;
                    break;
                default:
                    break;
            }
        }
    }

    /** 괄호 안이 컬럼이 아닌 이름들인지: 인덱스 힌트, 파티션, 시퀀스 함수, XML 함수. */
    boolean skipParen(int i) {
        Tok p = at(i - 1);
        if (p.kind != TK.WORD || at(i - 2).sym('.')) return false;
        String u = up(p.text);
        return u.equals("INDEX") || u.equals("KEY") || u.equals("PARTITION") || u.equals("SUBPARTITION")
                || u.equals("NEXTVAL") || u.equals("LASTVAL") || u.equals("SETVAL") || u.equals("CURRVAL") || u.startsWith("XML");
    }

    /** i 의 괄호(들) 안이 하위 조회인지. */
    boolean queryAt(int i) {
        while (at(i).sym('(')) i++;
        return at(i).word("SELECT") || at(i).word("WITH") || at(i).word("VALUES") || at(i).word("TABLE");
    }

    /** i 에서 테이블 하나를 읽고 다음 위치를 돌려준다. target 은 넣거나 바꿀 테이블 (뒤의 괄호가 컬럼 목록). */
    int table(int i, boolean target) {
        while (at(i).word("ONLY") || at(i).word("LATERAL")) i++;
        Tok k = at(i);
        if (k.sym('(')) {
            if (!queryAt(i)) joinParens.add(i); // FROM (a JOIN b ON ...)
            return i;
        }
        if (k.kind != TK.QUOTED && (k.kind != TK.WORD || SqlKeywords.isNotAlias(k.text) || number(k)) || string(k)) {
            opaque = true;
            return i;
        }
        int j = i;
        done.add(j);
        while (at(j + 1).sym('.') && (at(j + 2).kind == TK.WORD || at(j + 2).kind == TK.QUOTED)) {
            j += 2;
            done.add(j);
        }
        Ref r = new Ref();
        r.tok = toks.get(j);
        r.name = r.tok.text;
        r.schema = j > i ? at(j - 2).text : null;
        if (r.schema != null && at(j - 2).kind == TK.WORD) r.schema = db.normalize(r.schema, false);
        j++;
        if (at(j).sym('(') && !target || at(j).text.equals("@") || at(j).text.equals("$") || at(j).text.equals("{") || at(j).text.equals("&")) {
            opaque = true; // 함수, DB 링크, 치환 변수
            while (at(j).text.equals("@") || at(j - 1).text.equals("@") || at(j).sym('.') || at(j - 1).sym('.')) done.add(j++);
        } else {
            r.derived = r.schema == null && ctes.contains(up(r.name));
            r.frame = cur;
            refs.add(r);
            for (int t = i; t < j; t += 2) tableToks.add(t);
        }
        if (at(j).word("PARTITION") && at(j + 1).sym('(')) { // FROM t PARTITION (p0) x
            int e = j + 1;
            while (e < n && !at(e).sym(')')) done.add(e++);
            j = e + 1;
        }
        if (at(j).word("AS")) j++;
        Tok a = at(j);
        if (a.kind == TK.QUOTED || a.kind == TK.WORD && !SqlKeywords.isNotAlias(a.text)) {
            r.alias = a.text;
            defined.add(up(a.text));
            done.add(j);
            j++;
        }
        defined.add(up(r.name));
        return j;
    }

    void defineList(int open) {
        for (int j = open + 1; j < n && !at(j).sym(')'); j++) {
            defined.add(up(at(j).text));
            done.add(j);
        }
    }

    /** 앞 토큰으로 보아 값이나 컬럼이 오는 자리인지. */
    boolean valueSlot(int i) {
        Tok p = at(i - 1);
        if (p.sym('(') || p.sym(',')) return true;
        if (p.kind == TK.OTHER) return p != NONE && "=<>+-*/|".contains(p.text);
        if (p.word("SET") && (at(i - 2).word("CHARACTER") || at(i - 2).word("CHAR"))) return false;
        return p.kind == TK.WORD && !at(i - 2).sym('.') && BEFORE_VALUE.contains(up(p.text));
    }

    /** 컬럼이 아닌 것: 함수 호출, DATE '...' 같은 리터럴 앞말, 이름 => 값, EXTRACT(EPOCH FROM ...). */
    boolean callOrLabel(int i) {
        Tok x = at(i + 1);
        Tok y = at(i + 2);
        if (x.sym('(')) return !y.text.equals("+"); // (+) 는 Oracle 아우터 조인
        if (string(x) || x.text.equals("{") || x.text.equals("$") || x.text.equals("&") || x.text.equals("%")) return true;
        if (x.text.equals("=") && y.text.equals(">") && x.end == y.pos || x.text.equals(":")) return true;
        return x.word("FROM") && at(i - 1).sym('(');
    }
}
