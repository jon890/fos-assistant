package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeRecorder;
import com.bifos.assistant.usage.responsetime.domain.PrepBreakdown;
import com.bifos.assistant.usage.responsetime.domain.PrepPart;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 응답 시간 칸이 측정을 연 실행에만, 칸마다 한 번만 적히는 것을 실제 저장소에서 본다(응답 시간 추이 설계 「PR1에서 대화 실행을 기록한다」). */
@BackendIntegrationTest
class ResponseTimeRecorderTest {

    private static final String PROFILE = "response-time-recorder";
    private static final Instant SENT = Instant.parse("2026-12-08T01:00:00Z");

    @Autowired
    ResponseTimeRecorder recorder;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private AppUser person;
    private AppUser evaluation;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM agent_execution WHERE profile_name = ?", PROFILE);
        jdbc.update("DELETE FROM app_user WHERE email IN (?, ?)", "rt-person@example.com", "rt-eval@example.com");
        person = users.save(AppUser.of("rt-person@example.com", "사람", 1L, UserRole.ADMIN));
        evaluation = users.save(AppUser.of("rt-eval@example.com", "평가", 1L, UserRole.MEMBER));
        jdbc.update("UPDATE app_user SET evaluation = true WHERE id = ?", evaluation.id());
    }


    @Test
    @DisplayName("사람의 실행은 CHAT, 평가 전용 사용자의 실행은 EVAL 범위로 측정이 열린다")
    void scopeFollowsEvaluationUser() {
        Long human = execution(person).id();
        Long eval = execution(evaluation).id();

        recorder.open(human, SENT);
        recorder.open(eval, SENT);

        assertThat(column(human, "response_scope")).isEqualTo("CHAT");
        assertThat(column(eval, "response_scope")).isEqualTo("EVAL");
        assertThat(column(human, "response_time_version")).isEqualTo(1);
        assertThat(instant(human, "response_started_at")).isEqualTo(SENT);
    }


    @Test
    @DisplayName("평가 전용으로만 여는 경로는 사람의 실행을 열지 않는다")
    void evaluationOnlySkipsPeople() {
        Long human = execution(person).id();
        Long eval = execution(evaluation).id();

        recorder.openEvaluation(human, SENT);
        recorder.openEvaluation(eval, SENT);

        assertThat(column(human, "response_scope")).isNull();
        assertThat(column(eval, "response_scope")).isEqualTo("EVAL");
    }


    @Test
    @DisplayName("칸은 처음 값만 남고 다음 값이 덮지 않는다")
    void firstValueWins() {
        Long id = execution(person).id();
        recorder.open(id, SENT);

        recorder.open(id, SENT.plusSeconds(9));
        recorder.firstDisplay(id, SENT.plusSeconds(1));
        recorder.firstDisplay(id, SENT.plusSeconds(2));
        recorder.firstAnswer(id, SENT.plusSeconds(3));
        recorder.firstAnswer(id, SENT.plusSeconds(4));
        recorder.answered(id, SENT.plusSeconds(5));
        recorder.answered(id, SENT.plusSeconds(6));
        recorder.prep(id, PrepBreakdown.of(Map.of(PrepPart.SAVE, 10L), 100));
        recorder.prep(id, PrepBreakdown.of(Map.of(PrepPart.SAVE, 20L), 200));

        assertThat(instant(id, "response_started_at")).isEqualTo(SENT);
        assertThat(instant(id, "response_first_display_at")).isEqualTo(SENT.plusSeconds(1));
        assertThat(instant(id, "response_first_answer_at")).isEqualTo(SENT.plusSeconds(3));
        assertThat(instant(id, "response_answered_at")).isEqualTo(SENT.plusSeconds(5));
        assertThat(column(id, "response_prep_json")).isEqualTo(
            "{\"wait\":0,\"summary\":0,\"save\":10,\"context\":0,\"memory\":0,\"tier\":0,\"other\":90,\"total\":100}");
    }


    @Test
    @DisplayName("측정을 열지 않은 실행에는 시각을 적지 않는다")
    void unopenedExecutionStaysEmpty() {
        Long id = execution(person).id();

        recorder.firstDisplay(id, SENT);
        recorder.answered(id, SENT);

        assertThat(column(id, "response_first_display_at")).isNull();
        assertThat(column(id, "response_answered_at")).isNull();
    }


    @Test
    @DisplayName("답 저장 시각 말고는 따로 된 트랜잭션에서 적어 부른 쪽이 되돌려도 남고, 답 저장 시각은 부른 쪽과 함께 되돌아간다")
    void onlyAnsweredJoinsCallerTransaction() {
        Long id = execution(person).id();
        recorder.open(id, SENT);

        transactions.executeWithoutResult(status -> {
            recorder.firstDisplay(id, SENT.plusSeconds(1));
            recorder.answered(id, SENT.plusSeconds(5));
            status.setRollbackOnly();
        });

        assertThat(instant(id, "response_first_display_at")).isEqualTo(SENT.plusSeconds(1));
        assertThat(column(id, "response_answered_at")).isNull();
    }


    private AgentExecution execution(AppUser owner) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(SENT)
            .build());
    }


    private Object column(Long id, String name) {
        return jdbc.queryForObject("SELECT " + name + " FROM agent_execution WHERE id = ?", Object.class, id);
    }


    private Instant instant(Long id, String name) {
        Timestamp value = jdbc.queryForObject("SELECT " + name + " FROM agent_execution WHERE id = ?", Timestamp.class, id);
        return value == null ? null : value.toInstant();
    }
}
