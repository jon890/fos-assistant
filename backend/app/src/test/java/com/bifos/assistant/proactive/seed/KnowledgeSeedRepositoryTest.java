package com.bifos.assistant.proactive.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.seed.infra.KnowledgeSeedRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 처음 채우기 줄의 시도 세기가 상한 번째 시도에서 끝나는지 본다. 상태를 시도 수보다 먼저 정해 MySQL 에서도 같은 번째에 끝나야 한다. */
@BackendIntegrationTest
class KnowledgeSeedRepositoryTest {

    private static final int MAX_ATTEMPTS = 3;
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");

    @Autowired
    KnowledgeSeedRepository seeds;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private Long userId;


    @BeforeEach
    void createUser() {
        userId = users.save(AppUser.of("seed-" + UUID.randomUUID() + "@example.com", "사용자A", 1L, UserRole.MEMBER)).id();
        jdbc.update("INSERT INTO knowledge_seed (user_id, state, attempts, updated_at) VALUES (?, 'PENDING', 0, ?)", userId,
            Timestamp.from(NOW));
    }


    @AfterEach
    void removeUser() {
        jdbc.update("DELETE FROM knowledge_seed WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM app_user WHERE id = ?", userId);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.UPDATE_ASSIGNMENT_ORDER)
    @DisplayName("실패한 시도는 세 번째에 FAILED 로 끝나고 그 전에는 PENDING 으로 돌아온다")
    void failsOnThirdAttempt() {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            jdbc.update("UPDATE knowledge_seed SET state = 'RUNNING' WHERE user_id = ?", userId);
            transactions.executeWithoutResult(status -> seeds.failAttempt(userId, MAX_ATTEMPTS, NOW));

            assertThat(attempts()).isEqualTo(attempt);
            assertThat(state()).isEqualTo(attempt < MAX_ATTEMPTS ? "PENDING" : "FAILED");
        }
    }


    @Test
    @MysqlCase(MysqlCase.Reason.UPDATE_ASSIGNMENT_ORDER)
    @DisplayName("판정 plugin 이 없어 미룬 시도는 세 번째에 SKIPPED 로 끝난다")
    void skipsOnThirdUnguardedAttempt() {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            transactions.executeWithoutResult(status -> seeds.deferUnguarded(userId, MAX_ATTEMPTS, NOW));

            assertThat(attempts()).isEqualTo(attempt);
            assertThat(state()).isEqualTo(attempt < MAX_ATTEMPTS ? "PENDING" : "SKIPPED");
        }
    }


    private int attempts() {
        return jdbc.queryForObject("SELECT attempts FROM knowledge_seed WHERE user_id = ?", Integer.class, userId);
    }


    private String state() {
        return jdbc.queryForObject("SELECT state FROM knowledge_seed WHERE user_id = ?", String.class, userId);
    }
}
