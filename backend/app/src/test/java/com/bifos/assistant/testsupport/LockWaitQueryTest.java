package com.bifos.assistant.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;

class LockWaitQueryTest {
    private static final String SQL = "select 1";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);


    @Test
    @DisplayName("H2 내부의 NullPointerException 으로 조회가 실패하면 0 을 돌려주고 다음 조회에서 대기 수를 읽는다")
    void readsAgainAfterH2InternalNullPointer() {
        when(jdbc.queryForObject(SQL, Long.class, new Object[0]))
            .thenThrow(failure(50000, new NullPointerException()))
            .thenReturn(1L);

        assertThat(LockWaitQuery.count(jdbc, SQL)).isZero();
        assertThat(LockWaitQuery.count(jdbc, SQL)).isOne();
    }


    @Test
    @DisplayName("H2 내부의 NullPointerException 이 아닌 SQL 오류는 그대로 던진다")
    void rethrowsOtherSqlErrors() {
        for (DataAccessException failure : new DataAccessException[] {
            failure(50000, new IllegalStateException()),
            failure(50200, new NullPointerException())
        }) {
            JdbcTemplate broken = mock(JdbcTemplate.class);
            when(broken.queryForObject(SQL, Long.class, new Object[0])).thenThrow(failure);

            assertThatThrownBy(() -> LockWaitQuery.count(broken, SQL)).isSameAs(failure);
        }
    }


    private static DataAccessException failure(int errorCode, Throwable cause) {
        return new UncategorizedSQLException("lock wait", SQL, new SQLException("error", "HY000", errorCode, cause));
    }
}
