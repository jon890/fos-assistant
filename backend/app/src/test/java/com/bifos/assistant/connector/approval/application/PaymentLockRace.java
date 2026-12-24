package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.LockWaitQuery;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 묶음의 두 요청을 정해진 순서로 겹치게 하는 테스트 도우미다. 고정 대기 대신 DB 의 잠금 대기를 보고 다음 단계로 간다.
 *
 * <p>묶음 첫 줄을 먼저 잡아 두면 앞선 요청은 사용자 줄을 잠근 채 첫 줄에서 멈춘다. 그때 시작한 늦은 요청은 사용자 줄에서 기다린다. 첫 줄을 풀면 앞선 요청이 커밋한 뒤에만
 * 늦은 요청이 이어진다. 잠금 전에 묶음을 읽는 코드는 앞선 요청이 바꾸기 전 상태를 들고 있게 된다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PaymentLockRace {
    private static final String H2_WAITING = "select count(*) from information_schema.sessions where blocker_id is not null"
        + " and lower(executing_statement) like concat('%', ?, '%') and lower(executing_statement) like '%for update%'";
    private static final String MYSQL_WAITING = "select count(*) from performance_schema.data_lock_waits w"
        + " join performance_schema.data_locks l on l.engine_lock_id = w.requesting_engine_lock_id"
        + " where l.object_schema = database() and l.object_name = ?";


    /** 늦은 요청이 사용자 줄을 기다리는 동안 앞선 요청이 커밋하게 한다. */
    static void commitWhileWaiting(JdbcTemplate jdbc, PlatformTransactionManager manager, Long rootId, Runnable earlier, Runnable late)
        throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var holding = pool.submit(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                jdbc.queryForObject("select id from connector_action where id = ? for update", Long.class, rootId);
                held.countDown();
                await(release);
            }));
            try {
                assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
                var first = pool.submit(earlier);
                awaitLock(jdbc, "connector_action", first);
                var second = pool.submit(late);
                awaitLock(jdbc, "app_user", second);
                release.countDown();
                first.get(30, TimeUnit.SECONDS);
                second.get(30, TimeUnit.SECONDS);
                holding.get(10, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }


    private static void awaitLock(JdbcTemplate jdbc, String table, Future<?> request) throws Exception {
        boolean mysql = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>)connection -> "MySQL".equals(connection.getMetaData().getDatabaseProductName())));
        String waiting = mysql ? MYSQL_WAITING : H2_WAITING;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (LockWaitQuery.count(jdbc, waiting, table) > 0) {
                return;
            }
            if (request.isDone()) {
                request.get();
                break;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("잠금을 기다리는 요청을 보지 못했다: " + table);
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
