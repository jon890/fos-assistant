package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;

/** 평가 DB 가 없거나 끊겼을 때 평가만 닫히는 것을 본다. */
class EvalDatabaseTest {

    private static final String COUNT = "select count(*) from eval_run";


    @Test
    @DisplayName("평가 DB 주소가 비어도 빈이 만들어지고, 평가를 읽으면 503 으로 거절한다")
    void refusesWithoutUrl() {
        EvalDatabase database = EvalTestDatabase.at("");

        assertThat(database.configured()).isFalse();
        assertUnavailable(database);
        assertThatCode(database::destroy).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("평가 DB 에 닿지 못한 채 만들면 바로 뜨고, 접속하지 못한 동안 읽으면 503 이다")
    void refusesWhileUnreachable() {
        EvalDatabase database = EvalTestDatabase.at("jdbc:h2:tcp://127.0.0.1:1/none");

        assertThatThrownBy(() -> database.connect(() -> {
        })).isInstanceOf(RuntimeException.class);
        assertUnavailable(database);
        database.destroy();
    }


    @Test
    @DisplayName("평가 DB 에 붙어도 비서 DB 와 함께 쓰는 접속 상한은 바뀌지 않는다")
    void keepsSharedLoginTimeout() {
        int before = DriverManager.getLoginTimeout();
        DriverManager.setLoginTimeout(30);
        try {
            EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());
            database.connect(() -> {
            });

            assertThat(count(database)).isZero();
            assertThat(DriverManager.getLoginTimeout()).isEqualTo(30);
            database.destroy();
        } finally {
            DriverManager.setLoginTimeout(before);
        }
    }


    @Test
    @DisplayName("기동 처리를 하는 동안에는 그 스레드만 읽고, 다른 요청은 기동 처리가 끝날 때까지 503 이다")
    void opensOnlyAfterPreparing() {
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());

        database.connect(() -> {
            assertThat(count(database)).isZero();
            Thread other = Thread.ofVirtual().start(() -> assertUnavailable(database));
            assertThatCode(other::join).doesNotThrowAnyException();
            assertThat(database.open()).isFalse();
        });

        assertThat(database.open()).isTrue();
        assertThat(count(database)).isZero();
        database.destroy();
    }


    @Test
    @DisplayName("기동 처리가 실패하면 닫힌 채 두고, 다시 접속해 기동 처리를 마치면 받기 시작한다")
    void staysClosedWhenPreparingFails() {
        EvalDatabase database = EvalTestDatabase.at(EvalTestDatabase.newUrl());

        assertThatThrownBy(() -> database.connect(() -> {
            throw new IllegalStateException("not yet");
        })).hasMessage("not yet");
        assertUnavailable(database);

        database.connect(() -> {
        });
        assertThat(count(database)).isZero();
        database.destroy();
    }


    @Test
    @DisplayName("쓰던 중에 연결을 잃으면 그 요청이 503 이고 닫힌 상태로 돌아가 다시 접속할 때까지 받지 않는다")
    void closesWhenConnectionIsLost() throws SQLException {
        String url = EvalTestDatabase.newUrl();
        EvalDatabase database = EvalTestDatabase.at(url);
        database.connect(() -> {
        });
        assertThat(count(database)).isZero();

        // 평가 DB 가 내려간 때다. 메모리 DB 라 다시 접속하면 빈 DB 에 마이그레이션부터 다시 돈다
        EvalTestDatabase.execute(url, "SHUTDOWN IMMEDIATELY");
        assertLost(database, () -> count(database));

        reconnect(database);
        assertThat(count(database)).isZero();
        database.destroy();
    }


    @Test
    @DisplayName("트랜잭션 안의 SQL 에서 연결을 잃으면 503 이고 닫힌다")
    void closesWhenLostInsideTransaction() {
        String url = EvalTestDatabase.newUrl();
        EvalDatabase database = EvalTestDatabase.at(url);
        database.connect(() -> {
        });

        assertLost(database, () -> {
            shutdown(url);
            return count(database);
        });
        database.destroy();
    }


    @Test
    @DisplayName("더 늦은 시각의 마이그레이션이 먼저 적용됐어도 뒤에 머지된 앞 시각의 것을 적용하고 연다")
    void appliesLateMergedMigration(@TempDir Path later) throws IOException {
        Files.writeString(later.resolve("V29991231235959__later.sql"), "CREATE TABLE later (id BIGINT);");
        String url = EvalTestDatabase.newUrl();
        Flyway.configure().dataSource(url, "sa", "").locations("filesystem:" + later).load().migrate();
        EvalDatabase database = EvalTestDatabase.at(url);

        database.connect(() -> {
        });

        assertThat(database.open()).isTrue();
        assertThat(count(database)).isZero();
        database.destroy();
    }


    @Test
    @DisplayName("접속 주소의 꼴이 틀려도 만들 때 던지지 않고 접속할 때 실패해 닫힌 채 남는다")
    void survivesMalformedUrl() {
        EvalDatabase database = EvalTestDatabase.at("mysql://eval.example.com/none");

        assertThatThrownBy(() -> database.connect(() -> {
        })).isInstanceOf(RuntimeException.class);

        assertThat(database.open()).isFalse();
        assertUnavailable(database);
        database.destroy();
    }


    @Test
    @DisplayName("커밋하는 순간 연결을 잃으면 503 이고 닫힌다")
    void closesWhenLostAtCommit() {
        String url = EvalTestDatabase.newUrl();
        EvalDatabase database = EvalTestDatabase.at(url);
        database.connect(() -> {
        });

        assertLost(database, () -> {
            count(database);
            shutdown(url);
            return null;
        });
        database.destroy();
    }


    @Test
    @DisplayName("트랜잭션 안에서 부른 비서 DB 가 연결을 잃은 것이면 그 예외를 그대로 내고 평가는 계속 받는다")
    void staysOpenWhenAnotherDatabaseIsLost() {
        EvalDatabase database = EvalTestDatabase.connected();
        DataAccessResourceFailureException assistant = new DataAccessResourceFailureException("assistant");

        assertThatThrownBy(() -> database.inTransaction(() -> {
            throw assistant;
        })).isSameAs(assistant);

        assertThat(database.open()).isTrue();
        database.destroy();
    }


    private static void assertLost(EvalDatabase database, Supplier<?> work) {
        assertThatThrownBy(() -> database.inTransaction(work::get)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.code()).isEqualTo(ErrorCode.QUALITY_STORE_UNAVAILABLE));
        assertThat(database.open()).isFalse();
        assertUnavailable(database);
    }


    /** 평가 DB 가 내려간 때다. 닫는 연결 자신이 내는 오류는 보지 않는다. */
    private static void shutdown(String url) {
        try {
            EvalTestDatabase.execute(url, "SHUTDOWN IMMEDIATELY");
        } catch (SQLException ignored) {
            // 닫힌 뒤의 뒷정리가 내는 오류다
        }
    }


    /** 끊긴 연결이 풀에서 빠질 때까지 운영의 간격처럼 다시 붙어 본다. */
    private static void reconnect(EvalDatabase database) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!database.open()) {
            try {
                database.connect(() -> {
                });
            } catch (RuntimeException ex) {
                if (System.nanoTime() > deadline) {
                    throw ex;
                }
                Thread.yield();
            }
        }
    }


    private static int count(EvalDatabase database) {
        return database.query(jdbc -> jdbc.sql(COUNT).query(Integer.class).single());
    }


    private static void assertUnavailable(EvalDatabase database) {
        assertThatThrownBy(() -> count(database)).isInstanceOfSatisfying(ApiException.class,
            error -> assertThat(error.code()).isEqualTo(ErrorCode.QUALITY_STORE_UNAVAILABLE));
    }
}
