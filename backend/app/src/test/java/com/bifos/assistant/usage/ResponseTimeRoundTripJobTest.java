package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRoundTripJob;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 마감이 지난 묶음의 왕복 집계를 20번째 실행에 한 번 적고, 묶음에 넣지 못한 실행을 다시 넣는 주기 작업을 본다(응답 시간 추이 설계 「실패와 일관성」). */
@BackendIntegrationTest
class ResponseTimeRoundTripJobTest {

    private static final String PROFILE = "response-job";

    @Autowired
    ResponseTimeRoundTripJob job;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;

    private ResponseTimeRows rows;
    private Long userId;
    private Instant base;


    @BeforeEach
    void setUp() {
        rows = new ResponseTimeRows(jdbc, PROFILE);
        rows.clear();
        jdbc.update("DELETE FROM app_user WHERE email = ?", "rt-job@example.com");
        userId = users.save(AppUser.of("rt-job@example.com", "작업", 1L, UserRole.ADMIN)).id();
        base = Instant.now().minusSeconds(3600);
    }


    @Test
    @DisplayName("마감 뒤 받은 보고는 집계에 들지 않고, 적힌 집계는 다시 돌아도 바뀌지 않으며 단계 칸은 따로 적힌다")
    void recordsOnceWithDeadline() {
        Long last = null;
        for (int seq = 1; seq <= 20; seq++) {
            last = rows.settled(userId, "CHAT", "HIGH", seq, seq, base.plusSeconds(seq * 60L), 1, 2, 10, "SUCCEEDED", null);
        }
        Instant lastDone = base.plusSeconds(20 * 60L + 10);
        rows.modelCall(last, 1, 3000, 100L, 0L, lastDone.plusSeconds(2));
        rows.modelCall(last, 2, 9000, 100L, 0L, lastDone.plusSeconds(30));
        rows.turnEnd(last, 2, lastDone.plusSeconds(3));

        job.run(Instant.now());

        String all = rows.column(last, "response_time_all_model_calls_json");
        assertThat(all).contains("\"missingRuns\":20");
        assertThat(rows.column(last, "response_time_tier_model_calls_json")).isEqualTo(all);

        // 마감 뒤에 보고를 더 받아도 적힌 집계는 다시 계산하지 않는다
        rows.modelCall(last, 3, 1000, 100L, 0L, Instant.now());
        job.run(Instant.now());

        assertThat(rows.column(last, "response_time_all_model_calls_json")).isEqualTo(all);
    }


    @Test
    @DisplayName("아직 마감 전인 묶음에는 적지 않는다")
    void skipsBeforeDeadline() {
        Long last = null;
        Instant recent = Instant.now().minusSeconds(20 * 60L + 12);
        for (int seq = 1; seq <= 20; seq++) {
            last = rows.settled(userId, "CHAT", null, seq, null, recent.plusSeconds(seq * 60L), 1, 2, 10, "SUCCEEDED", null);
        }

        job.run(Instant.now().minusSeconds(10));

        assertThat(rows.column(last, "response_time_all_model_calls_json")).isNull();
    }


    @Test
    @DisplayName("20번째 실행보다 늦게 끝난 실행이 묶음에 있으면 그 실행 기준의 마감이 지나야 적는다")
    void deadlineFollowsLatestFinish() {
        Instant now = Instant.now();
        Long last = null;
        for (int seq = 1; seq <= 20; seq++) {
            Instant started = seq == 7 ? now.minusSeconds(12) : now.minusSeconds(3600L - seq * 60L);
            last = rows.settled(userId, "CHAT", null, seq, null, started, 1, 2, 10, "SUCCEEDED", null);
        }

        job.run(now);
        assertThat(rows.column(last, "response_time_all_model_calls_json")).as("7번째가 2초 전에 끝나 마감 전이다").isNull();

        job.run(now.plusSeconds(10));
        assertThat(rows.column(last, "response_time_all_model_calls_json")).isNotNull();
    }


    @Test
    @DisplayName("turn 이 끝날 때 묶음에 넣지 못한 측정 실행을 작업이 넣는다")
    void settlesLeftoverRuns() {
        Long leftover = rows.root(userId, 9_200L, "CHAT", "FAILED", null, base, base.plusSeconds(5));

        job.run(Instant.now());

        assertThat(rows.column(leftover, "response_outcome")).isEqualTo("FAILED");
        assertThat(rows.number(leftover, "response_seq_all")).isEqualTo(1);
    }
}
