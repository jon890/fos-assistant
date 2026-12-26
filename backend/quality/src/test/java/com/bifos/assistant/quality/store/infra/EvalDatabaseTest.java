package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
        assertThatThrownBy(() -> database.inTransaction(() -> count(database))).isInstanceOf(RuntimeException.class);
        assertUnavailable(database);
        assertThat(database.open()).isFalse();

        reconnect(database);
        assertThat(count(database)).isZero();
        database.destroy();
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
