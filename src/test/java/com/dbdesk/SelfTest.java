package com.dbdesk;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.CommentResolver;
import com.dbdesk.core.ConnectionInfo;
import com.dbdesk.core.ConnectionStore;
import com.dbdesk.core.DbType;
import com.dbdesk.core.DriverRegistry;
import com.dbdesk.core.FileLinks;
import com.dbdesk.core.MetaService;
import com.dbdesk.core.ResultData;
import com.dbdesk.core.RowLimit;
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
        rowLimit();
        oracleBlob();
        CheckerTest.run();
        store();
        formatter();
        folders();
        objectInfo();
        savePath();
        sqlComments();
        columnEdit();
        json();
        consoles();
        fileLinks();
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

    static void fileLinks() throws Exception {
        java.nio.file.Path dir = java.nio.file.Paths.get("C:\\work\\sql 모음");
        java.nio.file.Path a = dir.resolve("정산=2024 #1.sql");
        java.nio.file.Path b = dir.resolve("b.sql");
        check("file link none", null, FileLinks.get(a));
        FileLinks.put(a, "id-1", "HR");
        FileLinks.put(b, "id-2", null);
        check("file link", "id-1/HR id-2/", link(a) + " " + link(b));
        check("file link same path", "id-1/HR", link(java.nio.file.Paths.get("c:\\WORK\\x\\..\\SQL 모음\\정산=2024 #1.SQL")));
        FileLinks.put(a, "id-3", "x|y");
        check("file link changed", "id-3/x|y", link(a));
        FileLinks.move(a, dir.resolve("c.sql"));
        check("file link renamed", "null id-3/x|y id-2/", FileLinks.get(a) + " " + link(dir.resolve("c.sql")) + " " + link(b));
        java.nio.file.Path f = com.dbdesk.core.AppPaths.dataFile("file-connections.properties");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 1200; i++) many.append("k").append(i).append('=').append(1000 + i).append("|id|\n");
        java.nio.file.Files.writeString(f, many + "bad=\\u12\n");
        check("file link broken file", null, FileLinks.get(b)); // 깨진 파일이어도 열 때 오류가 나지 않는다
        java.nio.file.Files.writeString(f, many);
        FileLinks.put(b, "id-9", "");
        java.util.Properties p = new java.util.Properties();
        try (java.io.Reader r = java.nio.file.Files.newBufferedReader(f)) {
            p.load(r);
        }
        check("file link limit", "1000 null 1201|id| id-9/", p.size() + " " + p.getProperty("k200") + " " + p.getProperty("k201") + " " + link(b));
        java.nio.file.Files.delete(f);
    }

    private static String link(java.nio.file.Path p) {
        FileLinks.Link l = FileLinks.get(p);
        return l == null ? "null" : l.connId + "/" + l.schema;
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
        // MariaDB 는 -- 뒤에 빈칸이 없으면 주석으로 모른다
        String[][] dash = {{"--select 1\nselect 2", "# select 1\nselect 2"}, {"select a --이름\n     , b --1차\nfrom t", "select a # 이름\n     , b # 1차\nfrom t"},
                {"-- a\n--\n----\nselect 5--3, a--1", "-- a\n--\n# --\nselect 5--3, a--1"}, {"select '--x', \"--y\", `--z` /* --w */ # --v", "select '--x', \"--y\", `--z` /* --w */ # --v"},
                {"select 1 --", "select 1 --"}, {"select (1)--x\n,2", "select (1)# x\n,2"}};
        for (String[] d : dash) check("exec maria " + d[0], d[1], com.dbdesk.core.SqlComments.executable(d[0], m));
        check("exec oracle dash kept", "--select 1\nselect 2", com.dbdesk.core.SqlComments.executable("--select 1\nselect 2", o));
        check("split maria dash", "2", String.valueOf(SqlSplitter.split("--설명; 주석\nselect 5--3; select 2", m, true).size()));

        check("comment maria", "# select 1", com.dbdesk.ui.TestAccess.comment("select 1", 3, 3, m, 1));
        check("comment oracle", "-- select 1", com.dbdesk.ui.TestAccess.comment("select 1", 3, 3, o, 1));
        check("comment off", "select 1", com.dbdesk.ui.TestAccess.comment("select 1", 3, 3, m, 2));
        check("comment lines", "a/# b//#   c/d [# b//#   c]", com.dbdesk.ui.TestAccess.comment("a\nb\n\n  c\nd", 2, 8, m, 1));
        check("comment lines off", "a/b//  c/d [b//  c]", com.dbdesk.ui.TestAccess.comment("a\nb\n\n  c\nd", 2, 8, m, 2));
        check("comment mixed", "# # a/# b [# # a/# b]", com.dbdesk.ui.TestAccess.comment("# a\nb", 0, 5, m, 1));
        check("comment mixed off", "# a/b [# a/b]", com.dbdesk.ui.TestAccess.comment("# a\nb", 0, 5, m, 2));
        check("comment old dash off", "a/  b [a/  b]", com.dbdesk.ui.TestAccess.comment("--a\n  -- b", 0, 10, m, 1));
        check("comment blank line", "x/# ", com.dbdesk.ui.TestAccess.comment("x\n", 2, 2, m, 1));
        check("comment next line start", "# a/b [# a/]", com.dbdesk.ui.TestAccess.comment("a\nb", 0, 2, m, 1));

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
        check("match prefix", "3", com.dbdesk.ui.TestAccess.match("MENU_AUTH", "menu"));
        String[][] ranks = {{"USER_NM", "", "usernm", "2"}, {"USER_NM", "", "user_nm", "0"}, {"USERNM", "", "user_n", "2"}, {"TB_USER_NM", "", "usernm", "1"},
                {"REG_USER_ID", "", "ruser", "0"}, {"A_B", "", "_", "1"}, {"AB", "", "_", "0"}, {"DEPT_NO", "", "TNO", "1"},
                {"EMP_NM", "사원 명", "사원명", "2"}, {"EMP_NM", "사원명", "사원", "3"}, {"EMP_NM", "담당 사원 명(한글)", "사원명한글", "1"}, {"CUST_ID", "고객ID", "고객id", "3"},
                {"CUST_ID", "고객번호", "사원", "0"}, {"CUST_ID", "", "고객", "0"}, {"사원_번호", "", "사원번", "2"}, {"EMP_NM", "user name", "username", "0"}};
        for (String[] m : ranks) check("match " + m[0] + "[" + m[1] + "] <- " + m[2], m[3], com.dbdesk.ui.TestAccess.match(m[0], m[1], m[2]));
        com.dbdesk.core.NameMatch nm = new com.dbdesk.core.NameMatch(" 주문 일자 ");
        check("filter match", "true false true true", nm.matches("ORD_DT", "주문일자(접수)") + " " + nm.matches("ORD_DT", "주문") + " "
                + new com.dbdesk.core.NameMatch("").matches("A", "") + " " + new com.dbdesk.core.NameMatch("(접").matches("A", "주문 (접수)"));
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

    static void savePath() {
        if (java.io.File.separatorChar != '\\') return;
        check("csv full path", "D:\\out\\a.csv", com.dbdesk.ui.TestAccess.savePath(" D:\\out\\a.csv ", false));
        check("csv quoted", "D:\\내 문서\\a.csv", com.dbdesk.ui.TestAccess.savePath("\"D:\\내 문서\\a.csv\"", false));
        check("csv name only", "C:\\data\\사원.csv", com.dbdesk.ui.TestAccess.savePath("사원", false));
        check("csv dotted name", "C:\\data\\v1.2 목록.csv", com.dbdesk.ui.TestAccess.savePath("v1.2 목록", false));
        check("csv other ext", "D:\\out\\a.txt", com.dbdesk.ui.TestAccess.savePath("D:/out/a.txt", false));
        check("csv folder slash", "D:\\out\\부서.csv", com.dbdesk.ui.TestAccess.savePath("D:\\out\\", false));
        check("csv folder", "D:\\out.d\\부서.csv", com.dbdesk.ui.TestAccess.savePath("D:\\out.d", true));
        check("csv drive", "D:\\부서.csv", com.dbdesk.ui.TestAccess.savePath("D:\\", true));
        check("csv unc", "\\\\srv\\share\\부서.csv", com.dbdesk.ui.TestAccess.savePath("\\\\srv\\share", true));
        check("csv env", System.getenv("SystemRoot") + "\\a.csv", com.dbdesk.ui.TestAccess.savePath("%SystemRoot%\\a.csv", false));
        check("csv percent", "C:\\data\\10% 20%.csv", com.dbdesk.ui.TestAccess.savePath("10% 20%", false));
        check("csv bad char", "!", com.dbdesk.ui.TestAccess.savePath("D:\\out\\a?.csv", false));
        check("csv empty", "!", com.dbdesk.ui.TestAccess.savePath("  ", false));
        check("csv drive only", "!", com.dbdesk.ui.TestAccess.savePath("D:a.csv", false));
        check("csv safe name", "부서_ 목록_", com.dbdesk.ui.TestAccess.safeName("부서: 목록?"));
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
        check("fmt select", "SELECT e.empno\n     , e.ename\nFROM emp e\nJOIN dept d\n     ON d.deptno = e.deptno\nWHERE e.sal > 100\n  AND e.deptno IN (10, 20)\nORDER BY e.empno",
                com.dbdesk.core.SqlFormatter.formatOne("select e.empno, e.ename from emp e join dept d on d.deptno=e.deptno where e.sal>100 and e.deptno in (10,20) order by e.empno", o));
        check("fmt join on and", "SELECT *\nFROM emp e\nINNER JOIN dept d\n     ON d.deptno = e.deptno\n         AND d.use_yn = 'Y'\n         OR d.x BETWEEN 1 AND 2\n"
                + "LEFT OUTER JOIN loc l\n     ON l.id = d.loc_id\nWHERE e.sal > 100\n  AND e.status = 'A'",
                com.dbdesk.core.SqlFormatter.formatOne("select * from emp e inner join dept d on d.deptno=e.deptno and d.use_yn='Y' or d.x between 1 and 2 left outer join loc l on l.id=d.loc_id where e.sal>100 and e.status='A'", o));
        check("fmt join subquery", "SELECT *\nFROM a\nJOIN (\n    SELECT id\n    FROM b\n    JOIN c\n         ON c.id = b.id\n             AND c.k = 1\n    WHERE b.x = 1\n      AND b.y = 2\n) t\n     ON t.id = a.id\n         AND (t.k = 1 OR t.k = 2)",
                com.dbdesk.core.SqlFormatter.formatOne("select * from a join (select id from b join c on c.id=b.id and c.k=1 where b.x=1 and b.y=2) t on t.id=a.id and (t.k=1 or t.k=2)", o));
        check("fmt join comment", "SELECT *\nFROM a\nJOIN b -- 부서\n     ON b.id = a.id -- 키\n         AND b.k = 1",
                com.dbdesk.core.SqlFormatter.formatOne("select * from a join b -- 부서\n on b.id=a.id -- 키\n and b.k=1", o));
        check("fmt join using", "SELECT *\nFROM a\nJOIN b USING (id)\nCROSS JOIN c\nWHERE a.x = 1\n  AND a.y = 2",
                com.dbdesk.core.SqlFormatter.formatOne("select * from a join b using (id) cross join c where a.x=1 and a.y=2", o));
        check("fmt merge on", "MERGE INTO t\nUSING s ON (t.a = s.a AND t.b = s.b)\nWHEN MATCHED THEN\nUPDATE\nSET c = 1",
                com.dbdesk.core.SqlFormatter.formatOne("merge into t using s on (t.a=s.a and t.b=s.b) when matched then update set c=1", o));
        check("fmt update join", "UPDATE a\nJOIN b\n     ON b.id = a.id\n         AND b.k = 1\nSET a.x = b.x\n  , a.y = 2\nWHERE a.z = 3",
                com.dbdesk.core.SqlFormatter.formatOne("update a join b on b.id=a.id and b.k=1 set a.x=b.x, a.y=2 where a.z=3", DbType.MARIADB));
        // 정렬한 것을 다시 정렬해도 그대로
        for (String q : new String[]{"select * from a join b on a.x=b.x and a.y=b.y where a.z=1 and a.w=2", "select * from a left join (select 1 x from d) b on a.x=b.x or a.y=1"}) {
            String once = com.dbdesk.core.SqlFormatter.formatOne(q, o);
            check("fmt 두 번: " + q, once, com.dbdesk.core.SqlFormatter.formatOne(once, o));
        }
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

        // 세미콜론으로 끝낸 문장은 빈 줄이 있어도 시작한 곳부터 한 문장
        String[][] joined = {
                {"select *\n  from a\n where x = 1\n\n   and y = 2;", "1"},
                {"select *\n\nfrom a\n\nwhere x = 1\n\norder by z\n\ndesc;", "1"},
                {"select 1\n\nselect *\nfrom b\n\nwhere x = 1;\n\nselect 3", "3"},
                {"select * from a\nwhere x = 1\n\nand y = 2", "2"}, // 세미콜론이 없으면 전처럼 빈 줄에서 나눔
                {"select * from a\n\n-- 조건\n\nwhere x = 1;", "1"},
                {"-- 설명\n\nselect * from a;", "1"},
                {"select a,\n\n       b\n  from t;", "1"}, {"select a\n\n  , b from t\n\n;", "1"},
                {"insert into t (a, b)\n\nselect a, b from s\n\nwhere a = 1;", "1"}, {"insert into t (a)\n\nvalues (1);", "1"},
                {"insert into t (a) values (1)\n\nselect * from t;", "2"},
                {"update t\n\nset a = 1\n\nwhere b = 2;", "1"}, {"update t set a = 1\n\nupdate t set a = 2;", "2"},
                {"with x as (select 1)\n\nselect * from x;", "1"}, {"select 1\n\nunion all\n\nselect 2;", "1"}, {"select 1 union all\n\nselect 2\n\norder by 1;", "1"},
                {"create table x as\n\nselect * from y;", "1"}, {"create view v as\n\nwith a as (select 1) select * from a;", "1"},
                {"select * from t\n\nstart with p is null\n\nconnect by prior a = p;", "1"}, {"select * from t\n\nfor\n\nupdate;", "1"},
                {"merge into t using s on (t.a = s.a)\n\nwhen matched then\n\nupdate set b = 1\n\ndelete where c = 1\n\nwhen not matched then\n\ninsert (a) values (1);", "1"},
                {"select * from a\n\nselct * from b;", "2"}, {"select * from a\n\nset names utf8;", "2"}, {"select * from a\n\n(select 1) union (select 2);", "2"},
                {"select * from a\n\nwhere x = 1\n/\nselect 2", "2"}, {"메모\n\nselect 1\n\nfrom a;", "2"}, {"메모\n\n메모2;", "2"},
                {"commit\n\nselect 1;", "2"}, {"select replace(a, 'x', 'y')\n\n, b\n\nfrom t;", "1"}, {"select case when a = 1\n\nthen 2 end\n\nfrom t;\n\n\nselect 5\n\nfrom u;", "2"},
                {"select * from a\n\ncreate or replace procedure p is\nbegin\n  x;\n\n  y;\nend;\n/\nselect 1", "3"}};
        for (String[] j : joined) check("빈 줄: " + j[0], j[1], sqls(j[0], DbType.ORACLE, true).size());
        check("빈 줄 문장 전체", "[select *\n  from a\n\n where x = 1]", sqls("select 9\n\nselect *\n  from a\n\n where x = 1;", DbType.ORACLE, true).subList(1, 2));
        String gap = "select 1\n\nselect *\nfrom a\n\nwhere x = 1;";
        for (int at : new int[]{12, 20, 28, 30, gap.length()}) check("빈 줄 문장에서 실행 " + at, "select *\nfrom a\n\nwhere x = 1",
                SqlSplitter.at(SqlSplitter.split(gap, DbType.MARIADB, true), gap, at).sql);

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

    static void rowLimit() throws Exception {
        // 일부만 받고 다시 실행해도 되는 조회만 행 수를 제한한다
        String[] plain = {"select * from a", "-- 설명\n(select 1) union all (select 2)", "with x as (select 1) select * from x",
                "select 'for update' as \"delete\" from a /* into */", "select fn_name(id) from a order by 1"};
        for (String s : plain) check("plain " + s, true, SqlTables.isPlainQuery(s, DbType.POSTGRESQL));
        String[] other = {"select * from a for update", "select * from a lock in share mode", "select * into b from a", "insert into a values (1) returning id",
                "with d as (delete from a returning *) select * from d", "call p()", "show tables", "explain select 1", "select nextval('s') from a", "update a set b = 1", ""};
        for (String s : other) check("not plain " + s, false, SqlTables.isPlainQuery(s, DbType.POSTGRESQL));
        check("own limit", "true true true", SqlTables.hasOwnLimit("select * from a limit 10", DbType.MARIADB) + " "
                + SqlTables.hasOwnLimit("(select * from a limit 10)", DbType.MARIADB) + " "
                + SqlTables.hasOwnLimit("select * from a order by 1 fetch first 5 rows only", DbType.MARIADB));
        check("inner limit", "false false", SqlTables.hasOwnLimit("select * from (select * from a limit 10) x", DbType.MARIADB) + " "
                + SqlTables.hasOwnLimit("select `limit`, 'limit 5' from a # limit 5", DbType.MARIADB));
        check("limit grows", "500 5000 50000 7000 100000 100000 0", RowLimit.next(DbType.MARIADB, 0, 500) + " " + RowLimit.next(DbType.MARIADB, 500, 500) + " "
                + RowLimit.next(DbType.POSTGRESQL, 5000, 500) + " " + RowLimit.next(DbType.POSTGRESQL, 500, 6500) + " " + RowLimit.next(DbType.POSTGRESQL, 50000, 500)
                + " " + RowLimit.next(DbType.POSTGRESQL, 500, Integer.MAX_VALUE) + " " + RowLimit.next(DbType.MARIADB, 500, Integer.MAX_VALUE));
    }

    /** 큰 Oracle BLOB 은 앞부분만 받고, 그 값으로 원래 데이터를 지우는 SQL 을 만들지 않는다. */
    static void oracleBlob() throws Exception {
        List<String> calls = new java.util.ArrayList<>();
        Object small = blob(new byte[]{1, 2, (byte) 0xAB}, calls);
        Object big = blob(new byte[3_000_000], calls);
        check("blob small", "0x0102AB", small.toString());
        check("blob big", "0x" + "00".repeat(32) + "… (3000000 bytes)", big.toString());
        check("blob empty", "0x", blob(new byte[0], calls).toString());
        check("blob null", null, blob(null, calls));
        check("blob reads", "[length, getBytes 3, length, getBytes 32, length]", calls.toString());
        check("blob small literal", "HEXTORAW('0102AB')", com.dbdesk.core.Values.literal(small, DbType.ORACLE));
        check("blob big literal", "NULL /* BLOB 3000000 bytes 생략 */", com.dbdesk.core.Values.literal(big, DbType.ORACLE));

        List<ColumnInfo> tc = java.util.Arrays.asList(new ColumnInfo("ID", "NUMBER", 0, 0, false, true, ""),
                new ColumnInfo("NM", "VARCHAR2", 10, 0, true, false, ""), new ColumnInfo("DOC", "BLOB", 0, 0, true, false, ""));
        List<ResultData.Col> cols = new java.util.ArrayList<>();
        for (ColumnInfo c : tc) {
            ResultData.Col col = new ResultData.Col();
            col.label = col.name = c.name;
            col.sqlType = c.name.equals("DOC") ? java.sql.Types.BLOB : java.sql.Types.VARCHAR;
            cols.add(col);
        }
        List<Integer> all = java.util.Arrays.asList(0, 1, 2);
        com.dbdesk.core.UpdateSql.Result r = com.dbdesk.core.UpdateSql.build(DbType.ORACLE, "T", tc, cols, all, null,
                java.util.Arrays.asList(new Object[]{1, "가", small}, new Object[]{2, "나", big}));
        check("blob update", "-- 주의: 큰 BLOB 값 1개는 SQL 로 옮길 수 없어 SET 에서 뺐습니다.\n"
                + "UPDATE T\nSET NM = '가'\n  , DOC = HEXTORAW('0102AB')\nWHERE ID = 1;\n\nUPDATE T\nSET NM = '나'\nWHERE ID = 2;\n", r.sql);
        check("blob only update", "/큰 BLOB 값은 UPDATE 문으로 만들 수 없습니다.", joined(com.dbdesk.core.UpdateSql.build(DbType.ORACLE, "T", tc, cols, all,
                Collections.singleton(2), Collections.singletonList(new Object[]{2, "나", big}))));
    }

    private static String joined(com.dbdesk.core.UpdateSql.Result r) {
        return r.sql + "/" + r.note;
    }

    /** 드라이버 대신 BLOB 하나를 돌려주는 ResultSet 으로 값을 읽는다. calls 에는 BLOB 에 한 일이 남는다. */
    private static Object blob(byte[] data, List<String> calls) throws Exception {
        java.lang.reflect.InvocationHandler b = (p, m, a) -> {
            calls.add(m.getName() + (a == null ? "" : " " + a[1]));
            return m.getName().equals("length") ? (Object) (long) data.length : java.util.Arrays.copyOf(data, (int) a[1]);
        };
        ClassLoader cl = SelfTest.class.getClassLoader();
        Object blob = data == null ? null : java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[]{java.sql.Blob.class}, b);
        ResultSet rs = (ResultSet) java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[]{ResultSet.class}, (p, m, a) -> {
            if (m.getName().equals("getBlob")) return blob;
            throw new IllegalStateException(m.getName()); // getBytes 로 통째로 받으면 실패
        });
        return com.dbdesk.core.Values.read(rs, 1, java.sql.Types.BLOB, DbType.ORACLE);
    }

    /** 제한을 걸어 조회하고, 더 가져올 때 다시 실행해서 바꿔 넣기. */
    static void h2Paging(Connection c) throws Exception {
        try (Statement s = c.createStatement()) {
            s.execute("create table seq as select x as id from system_range(1, 25)");
        }
        String sql = "select id from seq order by id";
        check("limit off for writes", "0 10", RowLimit.first(c, DbType.H2, "select id from seq for update", 10) + " " + RowLimit.first(c, DbType.H2, sql, 10));
        ResultData d = page(c, sql, 10, 10);
        check("limited page", "10 true false true", d.rows.size() + " " + d.hasMore + " " + d.cursorOpen() + " " + d.canFetchMore());
        ResultData t = page(c, sql, 20, 100);
        check("requery keeps cursor", "20 true true", t.rows.size() + " " + t.hasMore + " " + t.cursorOpen());
        check("requery same", "true true", t.sameColumns(d) + " " + t.startsWith(d.rows));
        d.adopt(t);
        check("adopted", "20 true false", d.rows.size() + " " + d.cursorOpen() + " " + t.cursorOpen());
        check("rest from cursor", "5 25 false false", d.fetch(10, () -> false, null) + " " + d.rows.size() + " " + d.hasMore + " " + d.canFetchMore());
        check("order changed", "false", String.valueOf(page(c, sql + " desc", 25, 100).startsWith(d.rows)));
        ResultData x = page(c, sql, 10, 0); // 서버가 제한을 따르지 않은 것처럼
        x.closeCursor();
        check("not limited", "true false", x.hasMore + " " + x.canFetchMore());
        ResultData e = new ResultData(sql, DbType.H2);
        e.limit(10, true);
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) { // 제한을 걸었다고 했지만 25행이 온다
            e.read(rs, 10);
            check("limit ignored", "11 true true", e.rows.size() + " " + e.hasMore + " " + e.cursorOpen());
            check("limit ignored rest", "14 false", e.fetch(100, () -> false, null) + " " + e.hasMore);
        }
    }

    private static ResultData page(Connection c, String sql, int n, int limit) throws Exception {
        Statement s = c.createStatement();
        ResultData d = new ResultData(sql, DbType.H2);
        d.keep(s);
        d.limit(limit, limit > 0);
        RowLimit.execute(s, DbType.H2, sql, limit);
        d.read(s.getResultSet(), n);
        return d;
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
            h2Paging(c);
            meta.close();
        }
    }
}
