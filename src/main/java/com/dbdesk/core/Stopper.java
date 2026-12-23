package com.dbdesk.core;

import java.sql.Connection;
import java.sql.Statement;

/** 따로 접속해서 하는 긴 작업(CSV 저장, 행 수 세기)을 멈추는 손잡이. */
public final class Stopper {
    private volatile boolean stopped;
    private Connection conn;
    private Statement st;

    public boolean stopped() {
        return stopped;
    }

    public synchronized void attach(Connection c) {
        conn = c;
        if (stopped) Conns.kill(null, c);
    }

    public synchronized void attach(Statement s) {
        st = s;
        if (stopped) Conns.kill(s, conn);
    }

    /** 기다리지 않는다. 접속 중이면 접속되는 대로 끊는다. */
    public synchronized void stop() {
        if (stopped) return;
        stopped = true;
        Conns.kill(st, conn);
    }
}
