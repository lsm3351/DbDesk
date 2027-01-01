package com.dbdesk.core;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * SQL 검사에 쓸 이름 찾기. 이미 읽어 둔 목록만 보고 바로 답하고, 모르는 것은 뒤에서 읽은 뒤 다시 검사하게 한다.
 * DB 에 묻는 것은 지금 쓰고 있는 문장의 이름뿐이고, 한 번 물은 것은 기억한다.
 */
public final class NameLookup {
    /** 없다고 확인한 이름을 믿는 시간. 그 사이 다른 곳에서 만들었을 수 있다. */
    private static final long TRUST_MS = 60_000;
    /** 조회에 실패하면 이만큼 쉰다. */
    private static final long REST_MS = 60_000;

    private final MetaService meta;
    private final DbType db;
    private final Executor bg;
    private final Runnable loaded;
    private final BooleanSupplier others;

    /** 이름이 있는지 물은 결과. 없다는 답은 {@link #TRUST_MS} 가 지나면 다시 묻는다. */
    private final Map<String, Boolean> objects = new ConcurrentHashMap<>();
    private final Map<String, Long> askedAt = new ConcurrentHashMap<>();
    /** 컬럼이 없는 것을 처음 본 시각. 그 뒤에 새로 읽은 목록에도 없어야 정말 없는 것이다. */
    private final Map<String, Long> missedAt = new ConcurrentHashMap<>();

    /** 콘솔에서 만든 테이블 (대문자). 임시 테이블은 다른 접속에서 보이지 않는다. */
    private final Set<String> made = ConcurrentHashMap.newKeySet();

    private final Object lock = new Object();
    private final Map<String, Load> wanted = new java.util.LinkedHashMap<>();
    private boolean loading;
    private volatile long restUntil;

    private interface Load {
        void run() throws SQLException;
    }

    /**
     * @param loaded 새로 읽은 것이 있을 때 (아무 스레드에서나) 불린다
     * @param others 같은 접속으로 자동완성 등 급한 것을 읽는 중인지. 그동안은 기다린다
     */
    public NameLookup(MetaService meta, Executor bg, Runnable loaded, BooleanSupplier others) {
        this.others = others;
        this.meta = meta;
        this.db = meta.type();
        this.bg = bg;
        this.loaded = loaded;
    }

    /** 테이블을 만들거나 고쳤을 때: 없다고 기억한 것을 잊고 컬럼을 다시 확인하게 한다. */
    public void changed() {
        objects.values().removeIf(v -> !v);
        missedAt.clear();
    }

    /** 이 콘솔에서 만든 테이블들. */
    public void made(java.util.Collection<String> names) {
        made.addAll(names);
    }

    /**
     * @param schema   콘솔의 현재 스키마
     * @param anywhere 스키마를 확신할 수 없으면 (USE, SET 을 직접 실행함) true. 다른 스키마에라도 있으면 있는 것으로 본다
     * @param ask      모르는 이름을 DB 에 물어도 되는지
     */
    public SqlChecker.Names view(String schema, boolean anywhere, boolean ask) {
        return new View(schema, anywhere, ask);
    }

    /** 줄 옆에 보여 줄 코멘트 찾기. */
    public SqlHints.Lookup hints(String schema, boolean anywhere) {
        return new View(schema, anywhere, true);
    }

    private void want(String key, Load l) {
        synchronized (lock) {
            if (System.currentTimeMillis() < restUntil || wanted.size() >= 50) return;
            wanted.putIfAbsent(key, l);
            if (loading) return;
            loading = true;
        }
        bg.execute(this::loadAll);
    }

    private void loadAll() {
        while (true) {
            List<Load> l;
            synchronized (lock) {
                l = new ArrayList<>(wanted.values());
                wanted.clear();
                if (l.isEmpty()) {
                    loading = false;
                    break;
                }
            }
            for (Load x : l) {
                try {
                    for (int i = 0; i < 300 && others.getAsBoolean(); i++) Thread.sleep(100);
                    x.run();
                } catch (InterruptedException | SQLException | RuntimeException e) {
                    synchronized (lock) {
                        restUntil = System.currentTimeMillis() + REST_MS;
                        wanted.clear();
                    }
                    break;
                }
            }
            loaded.run(); // 다시 검사하면서 더 필요한 것이 있으면 want 로 들어온다
        }
    }

    private final class View implements SqlChecker.Names, SqlHints.Lookup {
        final String current;
        final boolean anywhere;
        final boolean ask;

        View(String current, boolean anywhere, boolean ask) {
            this.current = current;
            this.anywhere = anywhere;
            this.ask = ask && meta.isConnected(); // 접속을 끊어 두었으면 검사 때문에 다시 붙지 않는다
        }

        /** 목록에 있는 대소문자로 바꾼 스키마 이름. */
        String schema(String s) {
            if (s == null) return current;
            List<String> all = meta.cachedSchemas();
            if (all != null && !all.contains(s)) for (String x : all) if (x.equalsIgnoreCase(s)) return x;
            return s;
        }

        /** 읽어 둔 목록에서 찾은 테이블. 없으면 null. */
        TableInfo find(String s, String name) {
            for (TableInfo t : meta.cachedTables(s)) if (t.name.equalsIgnoreCase(name)) return t;
            return null;
        }

        @Override
        public Boolean table(String schema, String name) {
            String s = schema(schema);
            if (s == null || s.isEmpty()) return null;
            if (find(s, name) != null || made.contains(name.toUpperCase(Locale.ROOT))) return true;
            if (schema == null && !meta.hasTables(s)) {
                if (ask) want("t:" + s, () -> meta.tables(s));
                return null;
            }
            return exists(schema == null ? null : s, name, anywhere);
        }

        Boolean exists(String schema, String name, boolean anywhere) {
            String key = (schema == null ? (anywhere ? "*" : "?" + current) : schema) + "\u0000" + name;
            Boolean b = objects.get(key);
            Long at = askedAt.get(key);
            if (b != null && (b || at != null && System.currentTimeMillis() - at < TRUST_MS)) return b;
            if (ask) {
                want("o:" + key, () -> {
                    boolean yes = meta.objectExists(schema, current, name, anywhere);
                    askedAt.put(key, System.currentTimeMillis());
                    objects.put(key, yes);
                });
            }
            return null;
        }

        @Override
        public Boolean object(String name) {
            List<String> all = meta.cachedSchemas();
            if (all == null) return null;
            for (String s : all) if (s.equalsIgnoreCase(name)) return true;
            return exists(null, name, true);
        }

        @Override
        public Set<String> columns(String schema, String name) {
            if (schema == null && anywhere) return null; // 어느 스키마의 테이블인지 알 수 없다
            String[] key = columnKey(schema, name);
            List<ColumnInfo> l = meta.cachedColumns(key[0], key[1]);
            if (l == null) {
                if (ask && !key[0].isEmpty()) want("c:" + key[0] + "\u0000" + key[1], () -> meta.columns(key[0], key[1]));
                return null;
            }
            if (l.isEmpty()) return null; // 컬럼을 읽을 수 없는 테이블
            Set<String> out = new HashSet<>();
            for (ColumnInfo c : l) out.add(c.name.toUpperCase(Locale.ROOT));
            return out;
        }

        @Override
        public TableInfo info(String schema, String name) {
            if (schema == null && anywhere) return null;
            String s = schema(schema);
            if (s == null || s.isEmpty()) return null;
            TableInfo t = find(s, name);
            if (t != null) return t;
            List<String> all = meta.cachedSchemas();
            if (ask && !meta.hasTables(s) && all != null && all.contains(s)) want("t:" + s, () -> meta.tables(s));
            return schema == null && db == DbType.POSTGRESQL && !s.equals("public") ? info("public", name) : null;
        }

        @Override
        public List<ColumnInfo> columnInfos(String schema, String name) {
            if (columns(schema, name) != null) {
                String[] key = columnKey(schema, name);
                return meta.cachedColumns(key[0], key[1]);
            }
            boolean pub = schema == null && !anywhere && db == DbType.POSTGRESQL && !"public".equals(current);
            return pub && find("public", name) != null ? columnInfos("public", name) : null;
        }

        @Override
        public boolean confirmed(String schema, String name, String column) {
            String[] key = columnKey(schema, name);
            long now = System.currentTimeMillis();
            Long miss = missedAt.merge(key[0] + "\u0000" + key[1] + "\u0000" + column, now, (a, b) -> b - a > TRUST_MS ? b : a);
            if (meta.columnsReadAt(key[0], key[1]) > miss) return true;
            if (ask) want("r:" + key[0] + "\u0000" + key[1], () -> meta.reloadColumns(key[0], key[1]));
            return false;
        }

        private String[] columnKey(String schema, String name) {
            String s = schema(schema);
            if (s == null) s = "";
            TableInfo t = find(s, name);
            return new String[]{s, t != null ? t.name : db.normalize(name, false)};
        }

        @Override
        public String similarTable(String schema, String name) {
            List<String> l = new ArrayList<>();
            for (TableInfo t : meta.cachedTables(schema(schema))) l.add(t.name.toUpperCase(Locale.ROOT));
            String u = SqlChecker.near(name.toUpperCase(Locale.ROOT), l.toArray(new String[0]));
            if (u == null) return null;
            for (TableInfo t : meta.cachedTables(schema(schema))) if (t.name.equalsIgnoreCase(u)) return t.name;
            return u;
        }
    }
}
