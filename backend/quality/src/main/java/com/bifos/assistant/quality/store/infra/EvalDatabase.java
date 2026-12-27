package com.bifos.assistant.quality.store.infra;

import com.bifos.assistant.quality.store.config.EvalDbProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.zaxxer.hikari.HikariDataSource;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가 DB 로 가는 하나뿐인 길이다. 접속, 트랜잭션, Flyway 를 이 안에 감추고 Spring 빈으로 내놓지 않는다. 빈으로 두면 JPA 와 기본 트랜잭션, 상태 검사가
 * 평가 DB 를 고를 수 있고, 평가 DB 가 없을 때 비서 서버까지 뜨지 못한다.
 *
 * <p>접속해 기동 처리를 마치기 전에는 모든 읽기와 쓰기가 {@code QUALITY_STORE_UNAVAILABLE}(503)이다. 쓰다가 연결을 잃어도 같은 상태로 돌아가고
 * {@code EvalStartup} 이 다시 붙인다. 여기서 연 트랜잭션은 평가 DB 만 되돌린다. 비서 DB 의 쓰기를 함께 묶지 못한다.
 */
@Slf4j
@Component
public class EvalDatabase implements DisposableBean {

    /** 비서 DB 의 {@code db/migration} 과 섞이지 않는 폴더다. */
    public static final String MIGRATIONS = "classpath:db/eval-migration";

    /** 관리자 화면과 평가 하나만 쓰므로 비서 DB 의 연결 수를 줄이지 않을 만큼만 둔다. */
    private static final int POOL_SIZE = 5;

    private final boolean configured;
    private final HikariDataSource source;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private volatile boolean open;
    /** 받기 전에 기동 처리를 하는 스레드다. 이 스레드만 먼저 읽고 쓴다. */
    private volatile Thread preparing;


    public EvalDatabase(EvalDbProperties properties) {
        configured = properties.configured();
        source = configured ? source(properties) : null;
        jdbc = configured ? JdbcClient.create(source) : null;
        transactions = configured ? new TransactionTemplate(new JdbcTransactionManager(source)) : null;
    }


    /**
     * 만들 때 접속하지도 주소의 꼴을 보지도 않는다. 주소가 틀려도 비서 서버는 뜨고 {@link #connect} 만 실패한다.
     *
     * <p>풀에 주소를 바로 주지 않는다. 주면 Hikari 가 JVM 에 하나뿐인 {@code DriverManager} 의 접속 상한을 이 풀의 값으로 바꿔 비서 DB 의 새 연결까지
     * 일찍 끊긴다.
     */
    private static HikariDataSource source(EvalDbProperties properties) {
        HikariDataSource source = new HikariDataSource();
        source.setDataSource(new DriverManagerDataSource(properties.url(), properties.username(), properties.password()));
        source.setPoolName("eval-db");
        source.setMaximumPoolSize(POOL_SIZE);
        source.setMinimumIdle(1);
        source.setConnectionTimeout(properties.connectTimeout().toMillis());
        source.setInitializationFailTimeout(-1);
        return source;
    }


    public boolean configured() {
        return configured;
    }


    /** 평가를 받는 중인가. */
    public boolean open() {
        return open;
    }


    /**
     * 접속해 마이그레이션을 돌리고 기동 처리를 마친 뒤 받기 시작한다. 하나라도 실패하면 닫힌 채 두고 예외를 낸다.
     *
     * @param prepare 받기 전에 할 일. 이 스레드에서만 평가 DB 를 읽고 쓸 수 있다
     */
    public void connect(Runnable prepare) {
        if (!configured) {
            throw unavailable(null);
        }
        // 비서 DB 의 spring.flyway.out-of-order 와 같다. 앞 시각의 마이그레이션이 늦게 머지돼도 적용한다
        Flyway.configure().dataSource(source).locations(MIGRATIONS).outOfOrder(true).load().migrate();
        preparing = Thread.currentThread();
        try {
            prepare.run();
            open = true;
        } finally {
            preparing = null;
        }
    }


    /** 평가 DB 만의 트랜잭션 하나로 돌린다. 이미 열려 있으면 함께 쓴다. */
    public <T> T inTransaction(Supplier<T> work) {
        requireReachable();
        AtomicReference<RuntimeException> thrownByWork = new AtomicReference<>();
        try {
            return transactions.execute(status -> {
                try {
                    return work.get();
                } catch (RuntimeException ex) {
                    thrownByWork.set(ex);
                    throw ex;
                }
            });
        } catch (CannotCreateTransactionException | TransactionSystemException | DataAccessResourceFailureException
            | RecoverableDataAccessException ex) {
            // 안에서 난 것은 query 가 이미 판정했거나 비서 DB 의 오류다. 시작과 커밋, 롤백에서 난 것만 평가 DB 의 연결을 잃은 것이다
            if (ex == thrownByWork.get()) {
                throw ex;
            }
            throw lost(ex);
        }
    }


    /** SQL 하나를 돌린다. */
    public <T> T query(Function<JdbcClient, T> statement) {
        requireReachable();
        try {
            return statement.apply(jdbc);
        } catch (DataAccessResourceFailureException | RecoverableDataAccessException ex) {
            throw lost(ex);
        }
    }


    private void requireReachable() {
        if (!open && preparing != Thread.currentThread()) {
            throw unavailable(null);
        }
    }


    /** 닿지 못한 것을 알면 바로 닫는다. 다음 요청이 연결을 기다리지 않고, 다시 붙을 때 끊긴 실행을 닫는다. */
    private ApiException lost(RuntimeException cause) {
        if (open) {
            log.warn("평가 DB 에 닿지 못해 평가를 받지 않는다 error={}", cause.getClass().getSimpleName());
        }
        open = false;
        return unavailable(cause);
    }


    private static ApiException unavailable(RuntimeException cause) {
        return new ApiException(ErrorCode.QUALITY_STORE_UNAVAILABLE, "the evaluation store is unavailable", cause);
    }


    @Override
    public void destroy() {
        open = false;
        if (source != null) {
            source.close();
        }
    }
}
