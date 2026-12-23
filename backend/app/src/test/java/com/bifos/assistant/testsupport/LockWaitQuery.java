package com.bifos.assistant.testsupport;

import java.sql.SQLException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 잠금 대기를 되풀이해 확인하는 테스트가 대기 수를 읽는 도우미다.
 *
 * <p>
 * H2 의 {@code information_schema.sessions} 는 다른 세션의 트랜잭션이 있는지 본 뒤 그 필드를 다시 읽는다. 그 사이에 트랜잭션이 끝나면 H2 안에서
 * {@link NullPointerException} 이 난다. 이때는 이번 조회를 0 으로 돌려주어, 부른 쪽의 제한 시간 안에서 다시 읽게 한다. 다른 오류는 그대로 던진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class LockWaitQuery {
    private static final int H2_GENERAL_ERROR = 50000;


    public static long count(JdbcTemplate jdbc, String sql, Object... args) {
        try {
            return jdbc.queryForObject(sql, Long.class, args);
        } catch (DataAccessException ex) {
            if (ex.getCause() instanceof SQLException cause && cause.getErrorCode() == H2_GENERAL_ERROR
                && cause.getCause() instanceof NullPointerException) {
                return 0;
            }
            throw ex;
        }
    }
}
