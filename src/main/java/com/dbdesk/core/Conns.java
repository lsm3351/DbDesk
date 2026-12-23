package com.dbdesk.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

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
