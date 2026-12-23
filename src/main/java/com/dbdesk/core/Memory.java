package com.dbdesk.core;

/** 결과를 많이 읽다가 메모리가 바닥나 프로그램이 멈추는 것을 막는다. */
public final class Memory {
    private Memory() {
    }

    private static double used() {
        Runtime r = Runtime.getRuntime();
        return (double) (r.totalMemory() - r.freeMemory()) / r.maxMemory();
    }

    /** 정리해도 남은 메모리가 부족하면 true. */
    public static boolean low() {
        if (used() < 0.80) return false;
        System.gc(); // 쓰레기가 섞인 값이므로 정리한 뒤 다시 본다
        return used() > 0.70;
    }
}
