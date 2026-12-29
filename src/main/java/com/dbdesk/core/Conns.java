package com.dbdesk.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 응답 없는 커넥션 다루기. 여기 메서드는 기다리지 않고 바로 돌아온다 (실제 일은 따로 띄운 스레드에서). */
public final class Conns {
    private Conns() {
    }

    private static Thread daemon(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.setContextClassLoader(DriverRegistry.loader());
        t.start();
        return t;
    }

    /** 서버에 취소를 한 번 보낸 뒤(최대 1.5초 기다림) 소켓을 끊는다. 막혀 있던 스레드는 오류를 받고 풀린다. */
    public static void kill(Statement st, Connection c) {
        if (st == null && c == null) return;
        daemon("dbdesk-kill", () -> {
            if (st != null) {
                Thread t = daemon("dbdesk-kill-cancel", () -> {
                    try {
                        st.cancel();
                    } catch (SQLException | RuntimeException ignored) {
                        // 어차피 끊는다
                    }
                });
                try {
                    t.join(1500);
                } catch (InterruptedException ignored) {
                    // 계속
                }
            }
            if (c == null) return;
            try {
                c.abort(Runnable::run);
            } catch (Throwable ignored) {
                // abort 를 지원하지 않는 드라이버
            }
            closeQuietly(c);
        });
    }

    /**
     * MariaDB: 이 문장이 보내던 결과를 서버에서 멈춘다 (KILL QUERY). 보냈으면 true.
     * 드라이버의 Statement.cancel() 은 다른 스레드가 읽는 중일 때만 KILL 을 보내고, 읽지 않고 열어 둔 결과에는 아무 일도 하지 않는다.
     * 그대로 닫으면 드라이버가 테이블의 남은 행을 끝까지 읽느라 돌아오지 않는다.
     */
    static boolean killMariaDbQuery(Statement st) {
        try {
            Connection c = st.getConnection();
            if (c.isClosed()) return false;
            c.getClass().getMethod("cancelCurrentQuery").invoke(c);
            return true;
        } catch (Exception | LinkageError e) {
            return false;
        }
    }

    /** try-with-resources 로 감싼 작업이 제때 끝나는지 지켜본다. */
    public interface Guard extends AutoCloseable {
        @Override
        void close();
    }

    private static final ScheduledThreadPoolExecutor WATCH = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "dbdesk-watch");
        t.setDaemon(true);
        return t;
    });

    static {
        WATCH.setRemoveOnCancelPolicy(true);
    }

    /** ms 안에 Guard 가 닫히지 않으면 late 를 한 번 부른다. 닫힌 뒤에는 부르지 않는다. */
    public static Guard guard(int ms, Runnable late) {
        Object lock = new Object();
        boolean[] done = new boolean[1];
        ScheduledFuture<?> f = WATCH.schedule(() -> {
            synchronized (lock) {
                if (!done[0]) late.run();
            }
        }, ms, TimeUnit.MILLISECONDS);
        return () -> {
            synchronized (lock) {
                done[0] = true;
            }
            f.cancel(false);
        };
    }

    public static void closeQuietly(Connection c) {
        if (c == null) return;
        try {
            c.close();
        } catch (SQLException | RuntimeException ignored) {
            // 무시
        }
    }

    /** 이 시간 동안 서버가 한 글자도 보내지 않으면 끊는다. 지원하지 않는 드라이버면 무시. */
    public static void networkTimeout(Connection c, int ms) {
        try {
            c.setNetworkTimeout(Runnable::run, ms);
        } catch (Throwable ignored) {
            // 지원 안 함
        }
    }
}
