package com.bifos.assistant.testsupport;

import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * 검사 스레드가 Hibernate 로 낸 SQL 문만 센다.
 *
 * <p>Hibernate 통계는 SessionFactory 전체를 세서, 같은 컨텍스트의 배경 작업(예약 실행, 비동기 정리)이 낸 질의까지 더해진다.
 * 그래서 질의 수 검사가 가끔 하나둘 많게 나와 흔들렸다. 이 도우미는 {@link #start()} 를 부른 스레드에서만 세고,
 * 다른 스레드의 SQL 은 그대로 다음 inspector 로 넘긴다.
 */
public final class ThreadSqlCounter implements StatementInspector {
    private static final ThreadLocal<long[]> COUNT = new ThreadLocal<>();
    private final StatementInspector next;


    ThreadSqlCounter(StatementInspector next) {
        this.next = next;
    }


    /** 이 스레드의 셈을 0 부터 다시 시작한다. */
    public static void start() {
        COUNT.set(new long[1]);
    }


    /** {@link #start()} 뒤 이 스레드가 낸 SQL 문 수를 돌려주고 셈을 끈다. */
    public static long stop() {
        long[] count = COUNT.get();
        COUNT.remove();
        if (count == null) {
            throw new IllegalStateException("ThreadSqlCounter.start() 를 먼저 불러야 한다");
        }
        return count[0];
    }


    @Override
    public String inspect(String sql) {
        long[] count = COUNT.get();
        if (count != null) {
            count[0]++;
        }
        return next.inspect(sql);
    }
}
