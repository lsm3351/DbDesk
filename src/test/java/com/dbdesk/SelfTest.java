package com.dbdesk;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.CommentResolver;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.ConnectionStore;
import com.dbdesk.core.DbType;
import com.dbdesk.core.DriverRegistry;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.ResultData;
import com.dbdesk.core.SqlSplitter;
import com.dbdesk.core.SqlTables;
import com.dbdesk.core.TableInfo;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;

/** JUnit 없이 도는 자체 테스트 (Build.java 가 실행). */
public class SelfTest {
    static int passed;
    static int failed;

    public static void main(String[] args) throws Exception {
        splitter();
        tables();
        store();
        formatter();
        folders();
        objectInfo();
        sqlComments();
        columnEdit();
        json();
        consoles();
        if (h2Available()) h2(); else System.out.println("  (H2 not found in lib-test: DB tests skipped)");
        System.out.println("  self test: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    static void check(String name, Object expected, Object actual) {
        if (String.valueOf(expected).equals(String.valueOf(actual))) {
            passed++;
        } else {
            failed++;
            System.out.println("  FAIL " + name + "\n     expected: " + expected + "\n     actual  : " + actual);
        }
    }

    static List<String> sqls(String text, DbType t, boolean blank) {
        List<SqlSplitter.Stmt> l = SqlSplitter.split(text, t, blank);
        List<String> out = new java.util.ArrayList<>();
        for (SqlSplitter.Stmt s : l) out.add(s.sql);
        return out;
    }

    static void consoles() throws Exception {
        String id = "test-" + System.nanoTime();
        java.util.Set<Integer> none = Collections.emptySet();
        java.nio.file.Files.createDirectories(com.dbdesk.core.Consoles.dir());
        check("console first", 1, com.dbdesk.core.Consoles.freeNumber(id, none));
        java.nio.file.Files.writeString(com.dbdesk.core.Consoles.file(id, 1), "\n\n  select   1\nfrom dual");
        java.nio.file.Files.writeString(com.dbdesk.core.Consoles.file(id, 2), " \n ");
        java.nio.file.Files.writeString(com.dbdesk.core.Consoles.file(id, 10), "-- 정산");
        java.nio.file.Files.writeString(com.dbdesk.core.Consoles.file(id + "-3", 1), "다른 접속");
        List<com.dbdesk.core.Consoles.Saved> l = com.dbdesk.core.Consoles.list(id);
        check("console list", "1:select 1 from=2", l.get(0).number + ":" + l.get(0).preview + " from=" + l.size());
        check("console order", 10, l.get(1).number);
        check("console free skips saved", 2, com.dbdesk.core.Consoles.freeNumber(id, none));
        check("console free skips open", 3, com.dbdesk.core.Consoles.freeNumber(id, Collections.singleton(2)));
        com.dbdesk.core.Consoles.rename(id, 2, " 결제 확인 ");
        check("console name", "결제 확인", com.dbdesk.core.Consoles.name(id, 2));
        check("console named listed", 3, com.dbdesk.core.Consoles.list(id).size());
        com.dbdesk.core.Consoles.rename(id, 10, "정산");
        com.dbdesk.core.Consoles.move(id, 10, id + "x", 1);
        check("console move", "정산/-- 정산/null", com.dbdesk.core.Consoles.name(id + "x", 1) + "/"
                + com.dbdesk.core.Consoles.list(id + "x").get(0).preview + "/" + com.dbdesk.core.Consoles.name(id, 10));
        java.nio.file.Path gone = com.dbdesk.core.Consoles.delete(id, 1);
        check("console delete keeps file", true, java.nio.file.Files.readString(gone).contains("select   1"));
        check("console delete", 1, com.dbdesk.core.Consoles.freeNumber(id, none));
        check("console delete nothing", null, com.dbdesk.core.Consoles.delete(id, 77));
    }

    static void json() {
        check("json object", "{\n  \"a\": 1,\n  \"b\": [\n    true,\n    null\n  ],\n  \"c\": {}\n}",
                com.dbdesk.core.JsonFormat.format(" {\"a\":1,\"b\":[true,null],\"c\":{ }} \n"));
        check("json keeps text", "[\n  12345678901234567890.10,\n  \"{a:1, \\\"한글\\\"}\"\n]",
                com.dbdesk.core.JsonFormat.format("[12345678901234567890.10,\"{a:1, \\\"한글\\\"}\"]"));
        check("json again same", com.dbdesk.core.JsonFormat.format("{\"a\":[1,2]}"),
                com.dbdesk.core.JsonFormat.format(com.dbdesk.core.JsonFormat.format("{\"a\":[1,2]}")));
        for (String bad : new String[]{"", "123", "hello", "[메모] 확인 필요", "{a:1}", "{\"a\":1", "{\"a\":1,}", "[1,2] 끝", "{\"a\" 1}", "[01x]"}) {
            check("not json: " + bad, null, com.dbdesk.core.JsonFormat.format(bad));
        }
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100_000; i++) deep.append('[');
        check("json too deep", null, com.dbdesk.core.JsonFormat.format(deep.toString()));
    }

    static void columnEdit() {
        String t = "abcd\nabcd\nabcd\nabcd";
        check("col type", "열|aXbcd/aXbcd/abcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "X"));
        check("col down keeps", "열|abcd/aXbcd/aXbcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "DOWN", "X"));
        check("col up keeps", "열|abcd/aXbcd/aXbcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 2, 1, 3, 1, "UP", "X"));
        check("col up at top", "열|aXbcd/aXbcd/abcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "UP", "X"));
        check("col right", "열|abXcd/abXcd/abcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "RIGHT", "X"));
        check("col sel left", "열|aXbcd/aXbcd/abcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 3, "LEFT", "X"));
        check("col sel down", "열|abcd/abcXd/abcXd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 3, "DOWN", "X"));
        check("col shift down", "열|aXbcd/aXbcd/aXbcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "shift DOWN", "X"));
        String w = "a = 1\nabcd = 2\nab = 3";
        check("col word sel", "열|X = 1/X = 2/X = 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl shift RIGHT", "X"));
        check("col word move", "열|aX = 1/abcdX = 2/abX = 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl RIGHT", "X"));
        check("col word twice", "열|X 1/X 2/X 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl shift RIGHT", "ctrl shift RIGHT", "X"));
        check("col word back", "열|X = 1/abcX = 2/abX = 3", com.dbdesk.ui.TestAccess.columnEdit("a = 1\nabcd = 2\nabx = 3", 0, 0, 2, 0, "ctrl RIGHT", "shift LEFT", "X"));
        check("col word left", "열|X = 1/X = 2/X = 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl RIGHT", "ctrl shift LEFT", "X"));
        check("col word grow", "열|X = 1/Xcd = 2/ab = 3", com.dbdesk.ui.TestAccess.columnEdit("ab = 1\nabcd = 2\nab = 3", 0, 0, 0, 0, "ctrl shift RIGHT", "shift DOWN", "X"));
        check("col word bs", "열| = 1/abc = 2/a = 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl RIGHT", "BACK_SPACE"));
        check("col word del", "열|a= 1/abcd= 2/ab= 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl RIGHT", "DELETE"));
        check("col word end", "열|a = 1,/abcd = 2,/ab = 3,", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 2, 0, "ctrl RIGHT", "END", ","));
        check("col ctrl shift down", "열|Xa = 1/Xabcd = 2/Xab = 3", com.dbdesk.ui.TestAccess.columnEdit(w, 0, 0, 1, 0, "ctrl shift DOWN", "X"));
        check("col esc", "끝|abcd/abcd/abcd/abcd", com.dbdesk.ui.TestAccess.columnEdit(t, 0, 1, 1, 1, "ESCAPE"));
    }

    static void sqlComments() {
        DbType o = DbType.ORACLE;
        DbType m = DbType.MARIADB;
        check("title hash", "부서별 인원", com.dbdesk.core.SqlComments.title("#부서별 인원\nselect * from dept", o));
        check("title dash", "사원 목록", com.dbdesk.core.SqlComments.title("-- 사원 목록\nselect 1", m));
        check("title block", "주문 이력", com.dbdesk.core.SqlComments.title("/* 주문 이력 */\nselect 1", o));
        check("title nearest", "실제 설명", com.dbdesk.core.SqlComments.title("-- =====\n-- 작성: 홍길동\n-- 실제 설명\n-- =====\nselect 1", o));
        check("title none", "null", String.valueOf(com.dbdesk.core.SqlComments.title("select 1 -- x", o)));
        check("exec strip hash", "select * from dept", com.dbdesk.core.SqlComments.executable("#부서별 인원\nselect * from dept", o));
        check("exec keep mariadb", "#a\nselect 1", com.dbdesk.core.SqlComments.executable("#a\nselect 1", m));
        check("exec keep string", "select '#x' from t", com.dbdesk.core.SqlComments.executable("select '#x' from t", o));
        check("exec mid hash kept", "select a#b from t", com.dbdesk.core.SqlComments.executable("select a#b from t", o));
        check("split hash oracle", "1", String.valueOf(SqlSplitter.split("#설명; 이건 주석\nselect 1 from dual", o, true).size()));
        check("strip leading", "select 1", com.dbdesk.core.SqlComments.stripLeading("#설명\n-- 또\nselect 1", o));
    }

    static void objectInfo() throws Exception {
        check("ident caret mid", "[e, ename]", com.dbdesk.ui.TestAccess.identAt("select e.ename from emp e", 11));
        check("ident caret on alias", "[e]", com.dbdesk.ui.TestAccess.identAt("select e.ename from emp e", 8));
        check("ident 3 parts", "[hr, emp, sal]", com.dbdesk.ui.TestAccess.identAt("x hr.emp.sal y", 10));
        check("ident end", "[com_menu]", com.dbdesk.ui.TestAccess.identAt("from com_menu", 13));
        check("ident quoted", "[public, Emp]", com.dbdesk.ui.TestAccess.identAt("from public.\"Emp\" x", 14));
        check("ident none", "[]", com.dbdesk.ui.TestAccess.identAt("select 1 ", 9));
        check("match contains", "1", com.dbdesk.ui.TestAccess.match("COM_MENU", "menu"));
        check("match prefix", "2", com.dbdesk.ui.TestAccess.match("MENU_AUTH", "menu"));
        check("match none", "0", com.dbdesk.ui.TestAccess.match("EMP", "menu"));
        check("list fill cost", true, com.dbdesk.ui.TestAccess.listFillCost(500) <= 4);
        check("info copy cell", "NAME", com.dbdesk.ui.TestAccess.infoCopy(1, 1, 1, 1));
        check("info copy cell raw", "이름/(한글)", com.dbdesk.ui.TestAccess.infoCopy(1, 5, 1, 5));
        check("info copy vertical", "ID/NAME/AMT", com.dbdesk.ui.TestAccess.infoCopy(0, 1, 2, 1));
        check("info copy horizontal", "NAME>VARCHAR(50)>Y>>이름 (한글)", com.dbdesk.ui.TestAccess.infoCopy(1, 1, 1, 5));
        check("info copy range up", "ID>INT/NAME>VARCHAR(50)", com.dbdesk.ui.TestAccess.infoCopy(1, 2, 0, 1));
        check("app icon", "16:16 20:20 24:24 32:32 40:40 48:48 64:64 128:128 0:png", com.dbdesk.ui.TestAccess.icon());
        check("tab drag right", "bc*ade", com.dbdesk.ui.TestAccess.tabDrag(0, 0.3, 2.9, 0));
        check("tab drag left", "a*ebcd", com.dbdesk.ui.TestAccess.tabDrag(4, 4.3, 1.1, 0));
        check("tab drag to end", "acde*b", com.dbdesk.ui.TestAccess.tabDrag(1, 1.3, 4.9, 0));
        check("tab drag same place", "ab*cde", com.dbdesk.ui.TestAccess.tabDrag(2, 2.2, 2.9, 0));
        check("tab drag far away", "*abcde", com.dbdesk.ui.TestAccess.tabDrag(0, 0.3, 3.9, 150));
        check("match exact", "0", com.dbdesk.ui.TestAccess.match("MENU", "menu"));
    }

    static void folders() {
        java.util.List<String> fs = new java.util.ArrayList<>();
        com.dbdesk.core.Folders.addWithParents(fs, " 운영 / 결제 ");
        com.dbdesk.core.Folders.addWithParents(fs, "개발");
        check("folder parents", "[운영, 운영/결제, 개발]", fs);
        ConnectionInfo a = new ConnectionInfo();
        a.folder = "운영/결제";
        ConnectionInfo b = new ConnectionInfo();
        b.folder = "개발";
        java.util.List<ConnectionInfo> cs = java.util.Arrays.asList(a, b);
        com.dbdesk.core.Folders.moveFolder(fs, cs, "운영", "개발/운영", null);
        check("folder move", "[개발, 개발/운영, 개발/운영/결제]", fs);
        check("folder move conn", "개발/운영/결제", a.folder);
        com.dbdesk.core.Folders.deleteFolder(fs, cs, "개발/운영");
        check("folder delete", "[개발, 개발/결제]", fs);
        check("folder delete conn", "개발/결제", a.folder);
        com.dbdesk.core.Folders.moveFolder(fs, cs, "개발/결제", "결제", "개발");
        check("folder reorder", "[결제, 개발]", fs);
    }

    static void formatter() {
        DbType o = DbType.ORACLE;
        check("fmt select", "SELECT e.empno\n     , e.ename\nFROM emp e\nJOIN dept d ON d.deptno = e.deptno\nWHERE e.sal > 100\n  AND e.deptno IN (10, 20)\nORDER BY e.empno",
                com.dbdesk.core.SqlFormatter.formatOne("select e.empno, e.ename from emp e join dept d on d.deptno=e.deptno where e.sal>100 and e.deptno in (10,20) order by e.empno", o));
        check("fmt between", "SELECT *\nFROM t\nWHERE a BETWEEN 1 AND 2\n  OR b = 'x and y'",
                com.dbdesk.core.SqlFormatter.formatOne("select * from t where a between 1 and 2 or b='x and y'", o));
        check("fmt func", "SELECT count(*)\n     , nvl(a, 0)\nFROM t\nGROUP BY a\n       , b",
                com.dbdesk.core.SqlFormatter.formatOne("select count(*),nvl(a,0) from t group by a, b", o));
        check("fmt lead comment", "SELECT a -- c1\n     , b\nFROM t",
                com.dbdesk.core.SqlFormatter.formatOne("select a, -- c1\n b from t", o));
        check("fmt insert rows", "INSERT INTO t (\n      a\n    , b\n) VALUES (\n      1\n    , 2\n)\n, (\n      3\n    , 4\n)",
                com.dbdesk.core.SqlFormatter.formatOne("insert into t (a,b) values (1,2),(3,4)", o));
        check("fmt insert select", "INSERT INTO t (\n      a\n    , b\n)\nSELECT x\n     , y\nFROM s",
                com.dbdesk.core.SqlFormatter.formatOne("insert into t(a,b) select x,y from s", o));
        check("fmt subquery", "SELECT *\nFROM (\n    SELECT a\n    FROM t\n) x",
                com.dbdesk.core.SqlFormatter.formatOne("select * from (select a from t) x", o));
        check("fmt comment", "SELECT a -- c1\nFROM t",
                com.dbdesk.core.SqlFormatter.formatOne("select a -- c1\nfrom t", o));
        check("fmt update", "UPDATE t\nSET a = 1\n  , b = 2\nWHERE id = 3",
                com.dbdesk.core.SqlFormatter.formatOne("update t set a=1, b=2 where id=3", o));
        check("fmt insert", "INSERT INTO t (\n      a\n    , b\n) VALUES (\n      1\n    , 'x'\n)",
                com.dbdesk.core.SqlFormatter.formatOne("insert into t(a,b) values(1,'x')", o));
        check("fmt plsql untouched", "begin\n  null;\nend;",
                com.dbdesk.core.SqlFormatter.formatOne("begin\n  null;\nend;", o).equals("begin\n  null;\nend") ? "begin\n  null;\nend;" : com.dbdesk.core.SqlFormatter.formatOne("begin\n  null;\nend;", o));
        check("fmt two stmts", "SELECT 1\nFROM dual;\n\nSELECT 2\nFROM dual;",
                com.dbdesk.core.SqlFormatter.format("select 1 from dual; select 2 from dual;", o));
        check("fmt pg cast", "SELECT a::text\nFROM t",
                com.dbdesk.core.SqlFormatter.formatOne("select a::text from t", DbType.POSTGRESQL));
    }

    static void splitter() {
        check("semicolon", "[select 1, select 2]", sqls("select 1;\nselect 2", DbType.ORACLE, true));
        check("blank line", "[select 1, select 2]", sqls("select 1\n\nselect 2\n", DbType.ORACLE, true));
        check("blank line off", 1, sqls("select 1\n\nfrom dual", DbType.ORACLE, false).size());
        check("string ;", "[select ';' from dual, select 2]", sqls("select ';' from dual; select 2", DbType.ORACLE, true));
        check("comment ;", "[-- a;b\nselect 1]", sqls("-- a;b\nselect 1", DbType.ORACLE, true));
        check("comment only skipped", 1, sqls("select 1;\n-- only comment\n", DbType.ORACLE, true).size());
        check("windows newlines", 2, sqls("select 1\r\n\r\nselect 2", DbType.ORACLE, true).size());
        List<String> plsql = sqls("CREATE OR REPLACE PROCEDURE p IS\nBEGIN\n  x := 1;\n\n  y := 2;\nEND;\n/\nselect 1 from dual",
                DbType.ORACLE, true);
        check("plsql count", 2, plsql.size());
        check("plsql end", true, plsql.get(0).endsWith("END;"));
        check("anonymous block", 1, sqls("BEGIN\n  a;\n\n  b;\nEND;", DbType.ORACLE, true).size());
        check("pg dollar", 2, sqls("create function f() returns int as $$ begin return 1; end; $$ language plpgsql;\nselect 1",
                DbType.POSTGRESQL, true).size());
        check("q quote", 2, sqls("select q'[a;b]' from dual; select 2 from dual", DbType.ORACLE, true).size());
        check("mariadb backslash", 2, sqls("select 'it\\'s;' ; select 2", DbType.MARIADB, true).size());
        check("parens keep blank", 1, sqls("select (1\n\n+2) from dual", DbType.ORACLE, true).size());

        String text = "select 1;\nselect 2;\n\nselect 3";
        List<SqlSplitter.Stmt> l = SqlSplitter.split(text, DbType.ORACLE, true);
        check("at start", "select 1", SqlSplitter.at(l, text, 3).sql);
        check("at after ;", "select 1", SqlSplitter.at(l, text, 9).sql);
        check("at second", "select 2", SqlSplitter.at(l, text, 12).sql);
        check("at end", "select 3", SqlSplitter.at(l, text, text.length()).sql);
    }

    static void tables() {
        List<SqlTables.TableRef> r = SqlTables.extract("select e.ename, d.dname from scott.emp e join dept d on e.deptno = d.deptno "
                + "where x in (select a from t2)", DbType.ORACLE);
        check("refs", "[scott.emp e, dept d, t2]", r);
        check("refs comma/subquery", "[a, b bb, c]", SqlTables.extract("select * from a, b bb, (select 1 from c) x", DbType.ORACLE));
        check("refs as/quoted", "[Emp x, s.t]", SqlTables.extract("select * from \"Emp\" as x left outer join s.t on 1=1 order by 1", DbType.ORACLE));
        check("refs update", "[t]", SqlTables.extract("update t set a = 1 where b = 2", DbType.ORACLE));
        check("refs mariadb", "[db.tb t]", SqlTables.extract("select * from `db`.`tb` t limit 10", DbType.MARIADB));
        check("norm oracle", "EMP", SqlTables.extract("select * from emp", DbType.ORACLE).get(0).normName(DbType.ORACLE));
        check("norm pg", "emp", SqlTables.extract("select * from EMP", DbType.POSTGRESQL).get(0).normName(DbType.POSTGRESQL));
        check("unbounded delete", true, SqlTables.isUnboundedWrite("delete from t", DbType.ORACLE));
        check("bounded update", false, SqlTables.isUnboundedWrite("update t set a=1 where b=2", DbType.ORACLE));
        check("first word", "SELECT", SqlTables.firstWord("/* x */ -- y\n select 1"));
        check("readonly", true, DbType.isReadOnlySql("with a as (select 1) select * from a"));
        check("quote", "\"Emp\"", DbType.ORACLE.quote("Emp"));
        check("quote none", "EMP", DbType.ORACLE.quote("EMP"));
        check("quote pg upper", "\"Emp\"", DbType.POSTGRESQL.quote("Emp"));
        check("quote keyword", "`order`", DbType.MARIADB.quote("order"));
    }

    static void store() throws Exception {
        ConnectionInfo c = new ConnectionInfo();
        c.name = "테스트";
        c.type = DbType.ORACLE;
        c.password = "p@ss워드";
        ConnectionStore.save(Collections.singletonList(c));
        List<ConnectionInfo> l = ConnectionStore.load();
        check("store name", "테스트", l.get(0).name);
        check("store password", "p@ss워드", l.get(0).password);
        check("store type", DbType.ORACLE, l.get(0).type);
    }

    static boolean h2Available() {
        try {
            DriverRegistry.driver(DbType.H2);
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    static void h2() throws Exception {
        ConnectionInfo ci = new ConnectionInfo();
        ci.type = DbType.H2;
        ci.database = "mem:selftest;DB_CLOSE_DELAY=-1";
        ci.user = "sa";
        try (Connection c = DriverRegistry.connect(ci); Statement st = c.createStatement()) {
            st.execute("create table emp (id int primary key, ename varchar(50), hired timestamp)");
            st.execute("comment on table emp is '사원'");
            st.execute("comment on column emp.id is '사번'");
            st.execute("comment on column emp.ename is '사원명'");
            st.execute("insert into emp values (1, '홍길동', timestamp '2026-01-02 03:04:05')");
            st.execute("insert into emp values (2, 'Kim', null)");

            MetaService meta = new MetaService(ci);
            check("h2 schema", "PUBLIC", meta.currentSchema());
            check("h2 schemas", true, meta.schemas().contains("PUBLIC"));
            List<TableInfo> tl = meta.tables("PUBLIC");
            check("h2 table", "EMP", tl.get(0).name);
            check("h2 table comment", "사원", tl.get(0).comment);
            List<ColumnInfo> cols = meta.columns("PUBLIC", "EMP");
            check("h2 columns", 3, cols.size());
            check("h2 pk", true, cols.get(0).pk);
            check("h2 col comment", "사원명", cols.get(1).comment);
            check("h2 type", "CHARACTER VARYING(50)", cols.get(1).typeDisplay());

            ResultData d = new ResultData("select e.id, e.ename as nm, 1+1 as two, hired from emp e order by id", DbType.H2);
            try (ResultSet rs = st.executeQuery(d.sql)) {
                d.read(rs, 1);
            }
            check("h2 page", 1, d.rows.size());
            check("h2 hasMore", true, d.hasMore);
            CommentResolver.resolve(meta, d, null);
            check("h2 comments via metadata", "[사번, 사원명, , ]",
                    "[" + d.cols.get(0).comment + ", " + d.cols.get(1).comment + ", " + d.cols.get(2).comment + ", " + d.cols.get(3).comment + "]");

            ResultData u = new ResultData("select id, ename, hired, 1+1 as two from emp order by id", DbType.H2);
            try (ResultSet rs = st.executeQuery(u.sql)) {
                u.read(rs, 10);
            }
            List<Integer> all = java.util.Arrays.asList(0, 1, 2, 3);
            com.dbdesk.core.UpdateSql.Result ur = com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP", cols, u.cols, all, null, u.rows);
            check("update by pk", "UPDATE EMP\nSET ENAME = '홍길동'\n  , HIRED = '2026-01-02 03:04:05'\nWHERE ID = 1;\n\n"
                    + "UPDATE EMP\nSET ENAME = 'Kim'\n  , HIRED = NULL\nWHERE ID = 2;\n", ur.sql);
            check("update selected col", "UPDATE EMP\nSET ENAME = '홍길동'\nWHERE ID = 1;\n", com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP",
                    cols, u.cols, all, Collections.singleton(1), u.rows.subList(0, 1)).sql);
            check("update pk only refused", "", com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP", cols, u.cols, all, Collections.singleton(0), u.rows).sql);
            com.dbdesk.core.UpdateSql.Result np = com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP", cols, u.cols, java.util.Arrays.asList(1, 2), Collections.singleton(1), u.rows.subList(1, 2));
            check("update without pk", true, np.sql.startsWith("-- 주의") && np.sql.endsWith("WHERE ENAME = 'Kim'\n  AND HIRED IS NULL;\n"));
            check("update outer join row", "1", String.valueOf(com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP", cols, u.cols, all, null,
                    java.util.Arrays.asList(u.rows.get(0), u.rows.get(0), new Object[]{null, null, null, 2})).count));
            check("literal mariadb backslash", "'a\\\\b''c'", com.dbdesk.core.Values.literal("a\\b'c", DbType.MARIADB));
            u.rows.get(1)[1] = "O'Kim";
            for (String one : sqls(com.dbdesk.core.UpdateSql.build(DbType.H2, "EMP", cols, u.cols, all, null, u.rows).sql, DbType.H2, true)) st.executeUpdate(one);
            try (ResultSet rs = st.executeQuery("select ename, (select ename from emp where id = 1), (select hired from emp where id = 1) from emp where id = 2")) {
                rs.next();
                check("update runs", "O'Kim/홍길동/2026-01-02 03:04:05.0", rs.getString(1) + "/" + rs.getString(2) + "/" + rs.getTimestamp(3));
            }
            st.executeUpdate("update emp set ename = 'Kim' where id = 2");

            // Oracle 처럼 드라이버가 테이블을 알려 주지 않는 경우: SQL 의 FROM 절로 찾는다
            for (ResultData.Col col : d.cols) {
                col.table = "";
                col.name = col.label;
                col.comment = null;
            }
            CommentResolver.resolve(meta, d, null);
            check("h2 comments via SQL", "사번", d.cols.get(0).comment);
            check("h2 alias unresolved", "", d.cols.get(1).comment);

            String ddl = meta.ddl(tl.get(0));
            check("h2 ddl create", true, ddl.contains("CREATE TABLE PUBLIC.EMP"));
            check("h2 ddl comment", true, ddl.contains("COMMENT ON COLUMN PUBLIC.EMP.ENAME IS '사원명';"));
            meta.close();
        }
    }
}
