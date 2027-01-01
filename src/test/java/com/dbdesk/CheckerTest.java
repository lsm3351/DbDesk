package com.dbdesk;

import com.dbdesk.core.ColumnInfo;
import com.dbdesk.core.DbType;
import com.dbdesk.core.SqlChecker;
import com.dbdesk.core.SqlColorizer;
import com.dbdesk.core.SqlErrors;
import com.dbdesk.core.SqlHints;
import com.dbdesk.core.SqlSplitter;
import com.dbdesk.core.TableInfo;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 입력 중 SQL 검사와 실행 오류 위치 찾기. 맞는 SQL 에 표시가 뜨지 않는 것이 가장 중요하다. */
class CheckerTest {

    /** 시험용 테이블. 여기 없는 테이블/객체는 "없음"으로 답하므로 실제보다 엄격하다. */
    private static final String[] TABLES = {
            "EMP: ID ENAME DEPTNO SAL HIRED MGR STATUS MEMO JSON_COL",
            "DEPT: DEPTNO DNAME LOC",
            "ORDERS: ORDER_ID CUST_ID AMT ORDER_DT QTY",
            "COM_MENU: MENU_ID MENU_NM UP_MENU_ID SORT_ORD USE_YN",
            "사원: 사번 이름 부서코드"};

    static final class Stub implements SqlChecker.Names {
        private static String[] find(String name) {
            for (String t : TABLES) {
                String[] p = t.split(": ");
                if (p[0].equalsIgnoreCase(name)) return p[1].split(" ");
            }
            return null;
        }

        public Boolean table(String schema, String name) {
            return find(name) != null;
        }

        public Set<String> columns(String schema, String name) {
            String[] c = find(name);
            return c == null ? null : new HashSet<>(Arrays.asList(c));
        }

        public boolean confirmed(String schema, String name, String column) {
            return true;
        }

        public Boolean object(String name) {
            return Arrays.asList("FN_TODAY", "PKG_CODE", "SEQ_EMP", "HR").contains(name.toUpperCase(Locale.ROOT));
        }

        public String similarTable(String schema, String name) {
            for (String t : TABLES) {
                String n = SqlChecker.near(name.toUpperCase(Locale.ROOT), t.split(": ")[0]);
                if (n != null) return n;
            }
            return null;
        }
    }

    /** 표시된 곳: "글자=설명" 을 | 로 이어 붙인 것. */
    static String marks(DbType t, String sql) {
        List<String> out = new ArrayList<>();
        for (SqlChecker.Problem p : SqlChecker.check(sql, SqlSplitter.split(sql, t, true), t, Collections.emptyList(), s -> new Stub())) {
            out.add(sql.substring(p.start, p.end) + " => " + p.message);
        }
        return String.join("|", out);
    }

    private static void good(DbType t, String... sqls) {
        for (String s : sqls) SelfTest.check(t + " 맞는 SQL: " + s, "", marks(t, s));
    }

    /** want: 표시돼야 하는 글자들 (| 로 구분). 설명은 보지 않는다. */
    private static void bad(DbType t, String sql, String want) {
        List<String> got = new ArrayList<>();
        String m = marks(t, sql);
        if (!m.isEmpty()) for (String x : m.split("\\|")) got.add(x.replaceAll("(?s) => .*$", ""));
        SelfTest.check(t + " 틀린 SQL: " + sql + "  [" + m + "]", want, String.join("|", got));
    }

    static void run() {
        common();
        oracle();
        maria();
        postgres();
        wrong();
        messages();
        errors();
        colors();
        hints();
    }

    private static final DbType[] ALL = {DbType.ORACLE, DbType.MARIADB, DbType.POSTGRESQL};

    private static void common() {
        for (DbType t : ALL) {
            good(t, "select * from emp",
                    "select e.id, e.ename as nm, e.sal * 12 yearly, 'x' || e.ename txt from emp e where e.deptno = 10 and e.sal >= 100 order by yearly desc, nm",
                    "SELECT id, ename\n     , sal\n  FROM emp\n WHERE 1=1\n   AND deptno IN (10, 20)\n   AND ename LIKE '%김%' -- 설명 'x\n   AND hired IS NOT NULL",
                    "select count(*) cnt, max(sal) total, deptno from emp group by deptno having count(*) > 1 order by cnt",
                    "select case when sal > 10 then 'a' when sal is null then 'b' else 'c' end grade from emp order by grade",
                    "select a.id, b.dname from emp a join dept b on a.deptno = b.deptno left outer join orders o on o.cust_id = a.id where o.amt is null",
                    "select a.id, c.amt from emp a inner join dept b on a.deptno = b.deptno, orders c where c.cust_id = a.id and amt > 0",
                    "select x.deptno, x.cnt from (select deptno, count(*) as cnt from emp group by deptno) x where x.cnt > 3 and cnt < 9",
                    "with x as (select deptno, sum(sal) s from emp group by deptno), y as (select * from x) select y.deptno, y.s, d.dname from y join dept d on d.deptno = y.deptno where s > 1",
                    "with x (d, total) as (select deptno, sum(sal) from emp group by deptno) select d, total from x order by total",
                    "select ename, (select dname from dept d where d.deptno = e.deptno) dn from emp e where exists (select 1 from orders o where o.cust_id = e.id)",
                    "select id from emp union all select deptno from dept union select order_id from orders order by 1",
                    "(select id from emp) union (select deptno from dept)",
                    "select row_number() over (partition by deptno order by sal desc) rn, sum(sal) over (order by id rows between unbounded preceding and current row) acc from emp",
                    "select sum(amt) over (partition by cust_id order by order_dt rows between 2 preceding and 1 following) from orders",
                    "select distinct deptno from emp where not (deptno = 1 or deptno = 2) and id not in (select mgr from emp where mgr is not null)",
                    "select extract(year from hired) y, extract(month from e.hired) m, trim(both ' ' from ename) t, cast(sal as decimal(10,2)) s from emp e",
                    "select coalesce(sal, 0) + 1.5 - .5 * 2e3, id from emp where sal between 1 and 100 and hired >= date '2024-01-01'",
                    "insert into emp (id, ename, deptno) values (1, '홍''길동', null)",
                    "insert into emp (id, ename) select deptno, dname from dept where deptno > 1",
                    "insert into emp values (1, 'a', 2, 3, null, null, 'Y', null, null)",
                    "update emp set ename = 'x', sal = sal * 1.1 where id = 1 and deptno = (select max(deptno) from dept)",
                    "delete from emp where id in (select cust_id from orders)",
                    "select e.id from hr.emp e", "select hr.emp.id, emp.ename from hr.emp",
                    "select 사번, 이름 as 성명 from 사원 where 부서코드 = '10' order by 성명",
                    "create table t1 (id int, nm varchar(10));\nselect * from t1;\ninsert into t1 values (1, 'a')",
                    "create table tmp_x as select * from emp;\nselect a.foo from tmp_x a",
                    "select fn_code_nm('A', status) nm, my_pkg.get_nm(id) from emp",
                    "commit", "drop table emp", "truncate table emp", "grant select on emp to scott", "alter table emp add (x int)",
                    "select a.id, b.id from (emp a join dept c on a.deptno = c.deptno) join emp b on a.id = b.mgr",
                    "select id\n  from emp\n where id = 1;\n\nselect deptno\n  from dept;",
                    "select /* 주석 ' ( */ id -- (\n from emp /* ) */",
                    "select id, /* x, */ ename from emp where ename = 'a, from'",
                    "select t.menu_id, t.menu_nm from com_menu t where t.use_yn = 'Y' order by t.sort_ord",
                    "merge into emp e using (select deptno, dname from dept) d on (e.deptno = d.deptno) when matched then update set e.ename = d.dname when not matched then insert (id, ename) values (1, d.dname)");
        }
    }

    private static void oracle() {
        good(DbType.ORACLE,
                "select e.id, d.dname from emp e, dept d where e.deptno = d.deptno(+) and d.loc(+) = 'x' and rownum <= 10",
                "select level, lpad(' ', level * 2) || menu_nm nm, sys_connect_by_path(menu_nm, '/') p, connect_by_isleaf leaf, connect_by_root menu_id rt from com_menu"
                        + " start with up_menu_id is null connect by nocycle prior menu_id = up_menu_id order siblings by sort_ord",
                "select * from (select a.*, rownum rn from (select * from emp order by id) a where rownum <= 20) where rn > 10",
                "select sysdate, systimestamp, user, uid, sysdate - 1 yesterday from dual",
                "select nvl(sal, 0), nvl2(mgr, 'Y', 'N') yn, decode(status, 'A', 1, 2) d, to_char(hired, 'YYYY-MM-DD') dt from emp",
                "select seq_emp.nextval from dual", "insert into emp (id) values (seq_emp.nextval)", "select seq_emp.currval, pkg_code.get(1) from dual",
                "select fn_today, id from emp", "select pkg_code.c_max from emp",
                "select listagg(ename, ',') within group (order by ename) names from emp group by deptno",
                "select max(sal) keep (dense_rank first order by hired desc nulls last) m from emp",
                "select /*+ index(e emp_ix1) */ id from emp e", "select id from emp partition (p2024) e where e.id = 1", "select e.id from emp sample (10) e",
                "select * from emp@link_a e where e.anything = 1", "select x.whatever from table(pkg_code.rows(1)) x", "select column_value from table(sys.odcinumberlist(1,2))",
                "select id from emp where hired > to_date('2024', 'YYYY') for update of sal nowait", "select id from emp for update skip locked", "select id from emp for update wait 5",
                "select id from emp minus select mgr from emp intersect select deptno from dept",
                "select * from (select deptno, status, sal from emp) pivot (sum(sal) for status in ('A' as a, 'B' as b)) where a > 1",
                "insert all into emp (id, ename) values (order_id, cust_id) into dept (deptno) values (qty) select order_id, cust_id, qty from orders",
                "insert into emp (id) values (:id)", "select id from emp where ename = :nm and deptno = :1", "select id from emp where deptno = &dept",
                "select q'[it's (ok]' x, n'한글' y, id from emp", "select timestamp '2024-01-01 00:00:00', interval '1' day, id from emp",
                "select id from emp order by id offset 10 rows fetch next 5 rows only", "select id from emp fetch first 10 rows with ties",
                "select xmlelement(name x, xmlattributes(id as k), ename).getclobval() from emp", "select xmlagg(xmlelement(e, ename || ',')).extract('//text()') from emp",
                "select regexp_substr(memo, '[^,]+', 1, level) from emp connect by level <= regexp_count(memo, ',') + 1",
                "select cast(id as varchar2(10 char)), cast(collect(ename) as sys.odcivarchar2list) from emp",
                "select e.id from emp e where (e.id, e.deptno) in (select id, deptno from emp)", "select grouping(deptno) g, deptno, sum(sal) from emp group by rollup(deptno), cube(status)",
                "select deptno from emp group by grouping sets ((deptno), ())", "select id from emp where rowid = chartorowid('AAA')", "select e.rowid, e.id from emp e",
                "select e.json_col.name from emp e", "select json_value(json_col, '$.a' returning number) v from emp", "select id from emp versions between scn minvalue and maxvalue",
                "select id from emp as of timestamp sysdate - 1", "select ratio_to_report(sal) over () r, ntile(4) over (order by sal) q from emp",
                "update (select e.sal, d.loc from emp e join dept d on e.deptno = d.deptno) set sal = 1 where loc = 'x'", "delete emp where id = 1", "delete emp e where e.id = 1",
                "select \"ID\", e.\"ENAME\" from emp e", "select 1 from emp e where e.id = any (select mgr from emp) and e.ename like 'a\\_%' escape '\\'",
                "begin\n  select id into v_id from emp where bad_col = p_id;\n  if v_id = 1 then null; end if;\nend;\n/",
                "create or replace procedure p1 (a in number) is\n  v number;\nbegin\n  update emp set nope = a;\nend;\n/\nselect id from emp",
                "declare v number; begin v := 1; end;\n/", "exec p1(1)", "select unique deptno from emp", "select id, sal \"급여\", ename \"이름 (한글)\" from emp order by \"급여\"",
                "select last_value(sal ignore nulls) over (order by id) lv, lag(sal, 1) over (order by id) from emp", "select id from emp where sal > all (select sal from emp) and mod(id, 2) = 0",
                "select id from emp cross apply (select 1 one from dual) z where z.one = 1", "select dummy_col from t_unknown@db1",
                "select to_char(sysdate, 'YYYY') yyyy from dual connect by level <= 3", "explain plan for select * from emp", "select id from emp e natural join dept d",
                "#부서 목록\nselect * from dept", "comment on table emp is '사원'");
    }

    private static void maria() {
        good(DbType.MARIADB,
                "select `id`, e.`ename` from `emp` e where `deptno` = 1 limit 10", "select id from emp limit 5, 10", "select id from emp order by id limit 10 offset 5",
                "select ifnull(sal, 0), if(sal > 1, 'a', 'b') f, concat(ename, \"x'(\") c, date_format(hired, '%Y-%m-%d') d from emp",
                "select group_concat(distinct ename order by ename desc separator ', ') names from emp group by deptno with rollup",
                "select date_add(hired, interval 1 day), hired + interval sal month, timestampdiff(month, hired, now()), now() - interval 1 hour from emp",
                "select timestampdiff(SQL_TSI_DAY, hired, now()), adddate(hired, interval '1 2' day_hour) from emp",
                "select @rn := @rn + 1 as rn, e.* from emp e, (select @rn := 0) r", "select @@version, @x, id from emp",
                "select convert(ename using utf8mb4), cast(id as char character set utf8), cast(sal as signed), convert(sal, unsigned integer), binary ename from emp",
                "select id from emp use index (ix_a, ix_b) where id = 1", "select id from emp force index (primary) ignore index for order by (ix_z)",
                "insert into emp (id, ename) values (1, 'a') on duplicate key update ename = values(ename), sal = sal + 1", "insert ignore into emp (id) values (1), (2)",
                "insert into emp set id = 1, ename = 'x'", "replace into emp (id, ename) values (1, 'x')", "insert into emp (id) values (1) returning id, ename",
                "update emp e join dept d on e.deptno = d.deptno set e.sal = 1, d.loc = 'x' where e.id = 1", "update emp e, dept d set e.sal = d.deptno where e.deptno = d.deptno",
                "delete e from emp e join dept d on e.deptno = d.deptno where d.loc = 'x'", "delete e, d from emp e inner join dept d using (deptno) where e.id = 1",
                "select 'it\\'s (ok', \"a\\\"b\", '\\\\', id from emp", "# 부서 (목록\nselect * from dept # it's\nwhere deptno = 1",
                "select ename collate utf8mb4_general_ci x, _utf8mb4'abc' y, x'1F' z, b'01' w from emp order by ename collate utf8mb4_bin",
                "select id from emp where match (ename, memo) against ('x' in boolean mode)", "select id from emp where ename regexp '^a' and memo rlike 'b' and sal div 2 = 1 and id mod 2 = 0",
                "select sql_calc_found_rows id from emp limit 1", "select straight_join e.id from emp e straight_join dept d on e.deptno = d.deptno",
                "show tables", "show create table emp", "desc emp", "use testdb", "set names utf8mb4", "explain select * from emp", "call sp_x(1, @o)",
                "select json_extract(json_col, '$.a'), json_col->'$.b', json_col->>'$.c' from emp", "select nextval(seq_a), lastval(seq_a), next value for seq_a from emp",
                "select id from emp where hired > '2024-01-01' lock in share mode", "select id from emp partition (p0, p1) where id = 1", "select field(status, 'A', 'B') f from emp order by field(status, 'B', 'A')",
                "select id, count(*) over w c from emp window w as (partition by deptno order by id)", "select char_length(ename) len, substring(ename from 1 for 2) s, position('a' in ename) p from emp",
                "select * from json_table('[1]', '$[*]' columns (a int path '$')) jt where a = 1", "select 1 where exists (select 1 from emp)", "select e.* , 1 x from emp e",
                "select trim(leading '0' from ename) t, get_format(date, 'USA') from emp", "select id from emp where (id, sal) in ((1, 2), (3, 4)) and ename <=> null",
                "create procedure p()\nbegin\n  select nope from emp;\nend\n/\nselect id from emp", "select id from emp where id = ? and ename = ?", "select dt from (select date(hired) dt from emp) x group by dt",
                "select date from (select 1 as date) x", "select e.id, e.level from emp e", "select sum(if(status = 'A', 1, 0)) as `활성 수` from emp having `활성 수` > 0",
                "with recursive t as (select 1 as n union all select n + 1 from t where n < 10) select n from t", "select * from emp procedure analyse()", "select id into @v from emp limit 1",
                "select id into outfile '/tmp/x' fields terminated by ',' enclosed by '\"' lines terminated by '\\n' from emp");
    }

    private static void postgres() {
        good(DbType.POSTGRESQL,
                "select id::text, ename::varchar(10), '2024-01-01'::date d, (sal)::numeric(10,2) from emp", "select id from emp where ename ilike '%a%' and memo ~* 'x' and ename !~ 'y' limit 10 offset 5",
                "select distinct on (deptno) deptno, ename from emp order by deptno, hired desc nulls last", "select string_agg(ename, ',' order by ename) filter (where sal > 1) s, array_agg(id) a from emp",
                "select json_col->'a', json_col->>'b', json_col#>'{a,b}', json_col @> '{\"a\":1}' from emp", "select e.json_col->>'x' as x from emp e where e.json_col ? 'k'",
                "select now() - interval '1 day', hired at time zone 'Asia/Seoul' t, current_date, extract(epoch from now()), date_trunc('month', hired) from emp",
                "insert into emp (id, ename) values (1, 'a') on conflict (id) do update set ename = excluded.ename, sal = emp.sal + 1 where emp.id = 1 returning id, ename",
                "insert into emp (id) values (1) on conflict on constraint pk_emp do nothing", "update emp e set sal = d.deptno from dept d where e.deptno = d.deptno returning e.id",
                "delete from emp e using dept d where e.deptno = d.deptno and d.loc = 'x'", "select * from generate_series(1, 10) g(n) where n > 3", "select g.n from generate_series(1, 10) as g(n)",
                "select t.a, b from (values (1, 'x'), (2, 'y')) as t(a, b) where a > 1", "select * from unnest(array[1,2]) with ordinality u(v, i) where v = 1",
                "select id from emp where id = any(array[1,2,3]) and ename = all('{a,b}')", "select e.id, l.x from emp e cross join lateral (select e.sal * 2 as x) l",
                "select id from emp where deptno is distinct from mgr and mgr is not distinct from 1", "select $$it's (ok$$ x, $a$b'$a$ y, E'a\\'b' z, id from emp",
                "select id from emp where hired between symmetric now() and now() and ename similar to 'a%'", "select count(*) filter (where status = 'A') a, sum(sal) over w from emp window w as (partition by deptno), w2 as (order by id)",
                "with d as (delete from emp where id = 1 returning *) select id from d", "with x as materialized (select id from emp) select id from x", "with recursive t(n) as (values (1) union all select n + 1 from t where n < 5) select n from t",
                "select e from emp e", "select ctid, xmin, tableoid::regclass, id from emp", "select emp.id, emp.* from emp", "select \"id\", \"ename\" from \"emp\"", "select from emp",
                "select * from emp tablesample system (10)", "select id from emp for no key update of emp skip locked", "select id from emp order by id fetch first 5 rows only", "select id from only emp",
                "select ename collate \"C\", position('a' in ename), substring(ename from 'a.*'), overlay(ename placing 'x' from 1 for 2) from emp", "select make_interval(days => 1), my_fn(a := 1, b := id) from emp",
                "select id from emp where to_tsvector(memo) @@ to_tsquery('a & b')", "select (e).id, row(id, ename) from emp e", "create function f() returns int as $$ select nope from emp $$ language sql",
                "select case status when 'A' then 1 else 0 end s from emp group by s", "copy emp to stdout", "vacuum emp", "do $$ begin perform 1; end $$", "select * into tmp_y from emp;\nselect id from tmp_y",
                "explain (analyze, buffers) select * from emp", "table emp", "values (1), (2)", "set search_path to a, b", "select max(id) from emp having max(id) > 1", "select 1 as order_no, id from emp order by order_no");
    }

    private static void wrong() {
        for (DbType t : ALL) {
            bad(t, "selct * from emp", "selct");
            bad(t, "select * form emp", "form");
            bad(t, "select id, ename fro emp where id = 1", "fro");
            bad(t, "select * from emp wher id = 1", "wher");
            bad(t, "select * from emp e wehre e.id = 1", "wehre");
            bad(t, "select deptno, count(*) from emp gruop by deptno", "gruop");
            bad(t, "select id from emp oder by id", "oder");
            bad(t, "select id from emp where id = 1 adn deptno = 2", "adn");
            bad(t, "select a.id from emp a left jion dept b on a.deptno = b.deptno", "jion");
            bad(t, "select a.id from emp a jion dept b on a.deptno = b.deptno", "jion");
            bad(t, "insert into emp (id) vlaues (1)", "vlaues");
            bad(t, "update emp st sal = 1", "");
            bad(t, "select id from emp where ename = 'abc and id = 1", "'abc and id = 1");
            bad(t, "select 'a from emp;\nselect id from emp where ename = 'b';\nselect 'c' from emp", "'a from emp;");
            bad(t, "select id /* 설명 from emp", "/* 설명 from emp");
            bad(t, "select count( id from emp", "(");
            bad(t, "select id) from emp", ")");
            bad(t, "select id from emp where id in (select id from emp\n\nselect 1 from dept", "(");
            bad(t, "select id, from emp", ",");
            bad(t, "select id,, ename from emp", ",");
            bad(t, "select id from emp where id = and deptno = 1", "=");
            bad(t, "select id from emp where sal >= order by id", ">=");
            bad(t, "select id from emp where", "");
            bad(t, "select id from emp where order by id", "where");
            bad(t, "select id from emp where id = 1 and order by id", "and");
            bad(t, "select id from where id = 1", "from");
            bad(t, "select id from emp order id", "order");
            bad(t, "select id from empp", "empp");
            bad(t, "select e.id from emp e join depts d on e.deptno = d.deptno", "depts");
            bad(t, "select e.id, e.enam from emp e", "enam");
            bad(t, "select enam from emp where deptnoo = 1", "enam|deptnoo");
            bad(t, "select x.id from emp e", "x");
            bad(t, "select a.id, b.nope from emp a, dept b where a.deptno = b.deptno and dnam = 'x'", "nope|dnam");
            bad(t, "update emp set enam = 'x' where id = 1", "enam");
            bad(t, "insert into emp (id, nam) values (1, 'x')", "nam");
            bad(t, "delete from emp where idd = 1", "idd");
            bad(t, "select id from emp where exists (select 1 from orders o where o.cust = emp.id)", "cust");
            bad(t, "select id\n\nfrom emp", "from");
            bad(t, "select id from emp;\nselct 1;\nselect ename from emp", "selct");
            bad(t, "select 이름1 from 사원", "이름1");
        }
        bad(DbType.ORACLE, "select from emp", "select");
        bad(DbType.ORACLE, "select e.id from emp e where e.nam(+) = 1", "nam");
        bad(DbType.MARIADB, "select `idd` from emp", ""); // 따옴표로 감싼 이름은 앞에 별칭이 있을 때만 본다
        bad(DbType.MARIADB, "select e.`idd` from emp e", "`idd`");
    }

    private static void messages() {
        SelfTest.check("오타 설명", "form => FROM 의 오타로 보입니다.", marks(DbType.ORACLE, "select * form emp"));
        SelfTest.check("비슷한 이름", "empp => 테이블이나 뷰를 찾을 수 없습니다: empp  (EMP 인가요?)", marks(DbType.ORACLE, "select * from empp"));
        SelfTest.check("비슷한 컬럼", "enam => 컬럼을 찾을 수 없습니다: enam (emp)  (ENAME 인가요?)", marks(DbType.ORACLE, "select enam from emp"));
        SelfTest.check("성공한 문장은 보지 않음", "[]", SqlChecker.check("select nope from emp", SqlSplitter.split("select nope from emp", DbType.ORACLE, true),
                DbType.ORACLE, Collections.singleton("select nope from emp"), s -> new Stub()).toString());
        SelfTest.check("이름을 모르면 문법만", "[]", SqlChecker.check("select nope from nope2", SqlSplitter.split("select nope from nope2", DbType.ORACLE, true),
                DbType.ORACLE, Collections.emptyList(), s -> null).toString());
        SelfTest.check("만든 테이블", "[TMP_A] [B] [C] []", SqlChecker.createdNames("create temporary table if not exists x.tmp_a (id int)", DbType.MARIADB) + " "
                + SqlChecker.createdNames("rename a to b", DbType.ORACLE) + " " + SqlChecker.createdNames("select 1 into temp c from d", DbType.POSTGRESQL) + " "
                + SqlChecker.createdNames("drop table a", DbType.ORACLE));
    }

    // ------------------------------------------------------------------ 색칠 (단어 종류)

    /** 함수 / 컬럼 / 보통 글자(테이블, 별칭) 로 칠할 단어들. */
    private static void color(DbType t, String sql, String functions, String columns, String plain) {
        SelfTest.check(t + " 색: " + sql, functions + " / " + columns + " / " + plain, SqlColorizer.describe(sql, t, SqlColorizer.Kind.FUNCTION) + " / "
                + SqlColorizer.describe(sql, t, SqlColorizer.Kind.COLUMN) + " / " + SqlColorizer.describe(sql, t, SqlColorizer.Kind.PLAIN));
    }

    private static void colors() {
        DbType o = DbType.ORACLE;
        DbType m = DbType.MARIADB;
        DbType p = DbType.POSTGRESQL;
        for (DbType t : ALL) {
            color(t, "select id, ename as nm, count(*) cnt from emp", "count", "id ename", "nm cnt emp");
            color(t, "select e.id, e.ename from hr.emp e where e.sal >= 1.5 and deptno = 10", "", "id ename sal deptno", "e e hr emp e e");
            color(t, "select max(sal) total, deptno from emp group by deptno having total > 1 order by total desc, deptno", "max", "sal deptno deptno deptno", "total emp total total");
            color(t, "insert into emp (id, ename) values (1, lower('A'))", "lower", "id ename", "emp");
            color(t, "update emp set ename = trim(ename), sal = 1 where id = 1", "trim", "ename ename sal id", "emp");
            color(t, "with x as (select id from emp) select x.id from x", "", "id id", "x emp x x");
            color(t, "create table emp (id decimal(10) primary key, nm varchar(20), constraint pk primary key (id))", "", "id nm id", "emp pk");
            color(t, "select left(ename, 1), replace(ename, 'a', 'b') from emp a left join dept d on a.deptno = d.deptno", "left replace", "ename ename deptno deptno", "emp a dept d a d");
            color(t, "select cast(sal as varchar(10)), extract(year from hired), year from emp", "cast extract", "sal hired year", "emp");
            color(t, "comment on column emp.ename is 'x'", "", "ename", "emp");
            SelfTest.check(t + " 바깥 컬럼", "id", SqlColorizer.describe("select e.id from emp e where exists (select 1 from dept d where d.x = e.id)", t, SqlColorizer.Kind.OUTER_COLUMN));
            SelfTest.check(t + " 문자열/숫자/주석", "'a--' 1 . 5 -- x 'y", SqlColorizer.describe("select 'a--', 1.5 from t -- x 'y", t, SqlColorizer.Kind.STRING, SqlColorizer.Kind.NUMBER, SqlColorizer.Kind.COMMENT));
        }
        color(o, "select nvl(e.mgr, 0), sysdate, rownum, pkg_code.get_nm(e.id) from emp e, dept d where e.id = d.id(+) and e.nm = :nm", "nvl sysdate get_nm", "mgr rownum id id id nm", "e pkg_code e emp e dept d e d e nm");
        color(o, "select \"사번\", e.\"이름\" as \"성명\" from emp e", "", "\"사번\" \"이름\"", "e \"성명\" emp e");
        color(o, "create or replace procedure p1 (a in number) is v_x number; begin select ename into v_x from emp where id = a; pkg.log(v_x); v_x := nvl(a, 1); end;",
                "p1 log nvl", "ename id", "a v_x v_x emp a pkg v_x v_x a");
        color(o, "select sum(sal) over (partition by deptno order by hired) s, type, value from emp", "sum", "sal deptno hired type value", "s emp");
        color(m, "select `id`, date_format(hired, \"%Y\") d, if(a = 1, now(), null), @x from `emp`", "date_format if now", "`id` hired a", "d x `emp`");
        color(m, "select timestampdiff(month, a, b), date(c) from t on", "timestampdiff date", "a b c", "t");
        SelfTest.check("MariaDB # 주석", "# it's 메모", SqlColorizer.describe("# it's 메모\nselect 1", m, SqlColorizer.Kind.COMMENT));
        color(p, "select id::text, now() - interval '1 day', a->>'k' from emp e returning id", "now", "id a id", "emp e");
        color(p, "create function f(x int) returns int as $$ declare v int; begin select count(*) into v from emp where id = x; return v; end; $$ language plpgsql", "f count", "id", "x v v emp x v plpgsql");
        // 단어는 앞에서부터 겹치지 않고, 글자와 숫자가 빠짐없이 들어 있어야 한다
        String all = "select a.b, 'x' \"y\", 1.5e3, /* c */ f(1) from t a -- d\n where x = :p;\n\nselect q'[it's]' from dual";
        for (DbType t : ALL) {
            int end = 0;
            StringBuilder rest = new StringBuilder();
            for (SqlColorizer.Span x : SqlColorizer.classify(all, t, true)) {
                if (x.start < end) rest.append("겹침");
                rest.append(all, Math.min(end, x.start), x.start);
                end = Math.max(end, x.end);
            }
            SelfTest.check(t + " 빠진 단어 없음", "", rest.append(all.substring(end)).toString().replaceAll("[^A-Za-z0-9가-힣]", ""));
        }
    }

    // ------------------------------------------------------------------ 줄 옆 코멘트

    private static final String[] COMMENTED = {
            "EMP: 사원: ID*=사번 ENAME=이름 DEPTNO=부서번호 SAL=급여 MEMO= TYPE=구분",
            "DEPT: 부서: DEPTNO*=부서_번호 DNAME=부서명 LOC=위치",
            "LOGS: : ID=순번 NO=", "EMP_OLD: 퇴사자: ID=옛_사번 ENAME=옛_이름"};

    private static final SqlHints.Lookup LOOKUP = new SqlHints.Lookup() {
        private String[] find(String name) {
            for (String t : COMMENTED) if (t.substring(0, t.indexOf(':')).equalsIgnoreCase(name)) return t.split(": ?", 3);
            return null;
        }

        public TableInfo info(String schema, String name) {
            String[] t = find(name);
            return t == null ? null : new TableInfo("HR", t[0], "TABLE", t[1]);
        }

        public List<ColumnInfo> columnInfos(String schema, String name) {
            String[] t = find(name);
            if (t == null) return null;
            List<ColumnInfo> out = new ArrayList<>();
            for (String c : t[2].split(" ")) {
                String[] p = c.split("=", 2);
                out.add(new ColumnInfo(p[0].replace("*", ""), "INT", 0, 0, true, p[0].endsWith("*"), p[1].replace('_', ' ')));
            }
            return out;
        }
    };

    /** want: 줄마다 "줄번호 글" 을 | 로. */
    private static void hint(DbType t, String sql, String want) {
        List<String> got = new ArrayList<>();
        for (SqlSplitter.Stmt s : SqlSplitter.split(sql, t, true)) {
            for (java.util.Map.Entry<Integer, String> e : SqlHints.byLine(sql, SqlHints.find(s, t, LOOKUP)).entrySet()) {
                got.add((sql.substring(0, e.getKey()).split("\n", -1).length) + " " + e.getValue());
            }
        }
        SelfTest.check(t + " 코멘트: " + sql, want, String.join("|", got));
    }

    private static void hints() {
        for (DbType t : ALL) {
            hint(t, "select id\n     , ename\n  from emp", "1 사번|2 이름|3 사원 [PK(ID)]");
            hint(t, "select id\n       ename\nfrom emp", "1 사번|2 이름|3 사원 [PK(ID)]"); // 쉼표를 빠뜨려도
            hint(t, "select e.id, e.ename from emp e where e.id = 1", "1 id: 사번, ename: 이름, emp: 사원 [PK(ID)]");
            hint(t, "update hr.emp\nset sal = 1 /* 비용 */\n  , memo = 'x'\nwhere id = 1", "1 사원 [PK(ID)]|2 급여|4 사번");
            hint(t, "insert into emp (\n  id\n, ename\n)\nselect id\n, ename\nfrom emp_old", "1 사원 [PK(ID)]|2 사번|3 이름|5 옛 사번|6 옛 이름|7 퇴사자");
            hint(t, "select id from emp\nunion all\nselect id from emp_old", "1 id: 사번, emp: 사원 [PK(ID)]|3 id: 옛 사번, emp_old: 퇴사자");
            hint(t, "select a.deptno\n, b.deptno\n, count(*) sal\nfrom emp a, dept b\nwhere a.deptno = b.deptno", "1 부서번호|2 부서 번호|4 emp: 사원 [PK(ID)], dept: 부서 [PK(DEPTNO)]|5 deptno: 부서번호, deptno: 부서 번호");
            hint(t, "select dname\nfrom dept d\nwhere exists (select 1 from emp e\n  where e.deptno = d.deptno\n  and loc = 'x')", "1 부서명|2 부서 [PK(DEPTNO)]|3 사원 [PK(ID)]|4 deptno: 부서번호, deptno: 부서 번호|5 위치");
            hint(t, "select x.ename\n, total\nfrom (\nselect ename, sum(sal) total\nfrom emp group by ename) x", "1 이름|4 ename: 이름, sal: 급여|5 emp: 사원 [PK(ID)], ename: 이름");
            hint(t, "with w as (\nselect id from emp)\nselect w.id from w", "2 id: 사번, emp: 사원 [PK(ID)]|3 사번");
            hint(t, "select id -- 사번\n, sal -- 금액\nfrom emp -- 사원", "2 급여"); // 이미 적혀 있는 코멘트는 빼고
            hint(t, "select type\n, left(ename, 1)\n, 'ename'\nfrom emp", "1 구분|2 이름|4 사원 [PK(ID)]");
            hint(t, "select e.id as ename\nfrom emp e", "1 사번|2 사원 [PK(ID)]"); // 별칭은 컬럼이 아니다
            hint(t, "select d.ename\nfrom dept d, emp e", "2 dept: 부서 [PK(DEPTNO)], emp: 사원 [PK(ID)]"); // 그 테이블에 없는 컬럼
            hint(t, "select id, no\nfrom logs", "1 순번"); // 코멘트가 없는 것
            hint(t, "create table emp (\nid int)", "");
            hint(t, "select nope from nowhere", "");
        }
        hint(DbType.MARIADB, "update call_center.EMP\nset SAL=#{amt}  /* 비용 */\n  , `ename`= 'batch'\nwhere id = 1", "1 사원 [PK(ID)]|2 급여|3 이름|4 사번");
        hint(DbType.MARIADB, "insert into emp (id) values (1)\non duplicate key update sal = 1", "1 emp: 사원 [PK(ID)], id: 사번|2 급여");
        hint(DbType.ORACLE, "select \"ID\"\nfrom emp e, dept d\nwhere e.deptno = d.deptno(+)", "1 사번|2 emp: 사원 [PK(ID)], dept: 부서 [PK(DEPTNO)]|3 deptno: 부서번호, deptno: 부서 번호");
        hint(DbType.ORACLE, "merge into emp e using dept d\non (e.deptno = d.deptno)\nwhen matched then update set e.sal = 1", "1 emp: 사원 [PK(ID)], dept: 부서 [PK(DEPTNO)]|2 deptno: 부서번호, deptno: 부서 번호|3 급여");
    }

    // ------------------------------------------------------------------ 실행 오류 위치

    /** ojdbc 의 OracleDatabaseException 흉내. */
    public static final class OraCause extends Exception {
        private final int pos;

        OraCause(int pos) {
            this.pos = pos;
        }

        public int getErrorPosition() {
            return pos;
        }
    }

    public static final class PgMessage {
        private final int pos;

        PgMessage(int pos) {
            this.pos = pos;
        }

        public int getPosition() {
            return pos;
        }
    }

    public static final class PgError extends SQLException {
        private final int pos;

        PgError(int pos) {
            this.pos = pos;
        }

        public PgMessage getServerErrorMessage() {
            return new PgMessage(pos);
        }
    }

    private static String at(DbType t, String sql, SQLException e) {
        int[] r = SqlErrors.locate(t, sql, e);
        return r == null ? "없음" : r[0] + ":" + sql.substring(r[0], r[1]);
    }

    private static void ora(String want, String sql, int code, String msg, int pos) {
        SQLException e = new SQLException(msg, "42000", code);
        e.initCause(new OraCause(pos));
        SelfTest.check("ORA 위치 " + sql, want, at(DbType.ORACLE, sql, e));
    }

    private static void my(String want, String sql, int code, String msg) {
        SelfTest.check("MariaDB 위치 " + sql, want, at(DbType.MARIADB, sql, new SQLException("(conn=7) " + msg, "42000", code)));
    }

    private static void errors() {
        ora("14:emp2", "select * from emp2", 942, "ORA-00942: table or view does not exist", 14);
        ora("9:nam", "select e.nam from emp e", 904, "ORA-00904: \"E\".\"NAM\": invalid identifier", 7);
        ora("9:nam", "select e.nam from emp e", 904, "ORA-00904: \"E\".\"NAM\": invalid identifier", 9);
        String han = "select '한글' a, nam from emp"; // nam 은 글자로 15번째, MS949 로 17번째, UTF-8 로 19번째 바이트
        for (int p : new int[]{15, 17, 19}) ora("15:nam", han, 904, "ORA-00904: \"NAM\": invalid identifier", p);
        ora("15:from", "select '한글' a, from emp", 936, "ORA-00936: missing expression", 19);
        ora("없음", "select 1/0 from dual", 1476, "ORA-01476: divisor is equal to zero", 0);
        ora("0:selct", "selct 1", 900, "ORA-00900: invalid SQL statement", 0);
        ora("23:nam", "#설명 줄\nselect id,\n #x\n  nam from emp", 904, "ORA-00904: \"NAM\": invalid identifier", 15);

        SelfTest.check("PG 위치", "14:emp2", at(DbType.POSTGRESQL, "select * from emp2", new PgError(15)));
        SelfTest.check("PG 위치 (# 주석)", "18:emp2", at(DbType.POSTGRESQL, "#ab\nselect * from emp2", new PgError(15)));
        SelfTest.check("PG 문장 끝", "7:from", at(DbType.POSTGRESQL, "select from", new PgError(12)));
        SelfTest.check("PG 위치 모름", "없음", at(DbType.POSTGRESQL, "select 1/0", new PgError(0)));

        String syn = "You have an error in your SQL syntax; check the manual that corresponds to your MariaDB server version for the right syntax to use near '";
        my("9:form", "select * form emp where id = 1", 1064, syn + "form emp where id = 1' at line 1");
        my("21:id", "select id\nfrom emp\nx id = 1 and id = 1", 1064, syn + "id = 1 and id = 1' at line 3");
        my("28:'b'", "select 'a' x\nfrom emp\nwhere 'b'", 1064, syn + "'b'' at line 3");
        my("23:where", "select '한글' a from emp where", 1064, syn + "' at line 1");
        my("9:enam", "select e.enam, enam from emp e", 1054, "Unknown column 'e.enam' in 'field list'");
        my("7:enam", "select enam from emp e", 1054, "Unknown column 'enam' in 'SELECT'");
        my("14:emp2", "select * from emp2", 1146, "Table 'testdb.emp2' doesn't exist");
        my("7:fn_x", "select fn_x(1)", 1305, "FUNCTION testdb.fn_x does not exist");
        my("없음", "insert into emp values ('a')", 1062, "Duplicate entry 'a' for key 'PRIMARY'");
        StringBuilder longSql = new StringBuilder("select * form emp where ename in (");
        for (int i = 0; i < 40; i++) longSql.append("'가나다', ");
        String near = longSql.substring(9, 9 + 79) + "?"; // 80자에서 잘리고 마지막 글자가 깨짐
        my("9:form", longSql.toString(), 1064, syn + near + "' at line 1");
    }
}
