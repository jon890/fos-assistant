package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeRuns;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeRuns.Judged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Action;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 답 중 글 판단 실행이 판정 profile 로 돌고, 성공이나 실패와 상관없이 그 turn 루트의 자식 줄을 남기는지 본다(mid-turn-message 설계 「판단 호출」, REQ9).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.chat.mid-turn.judge-timeout=300ms")
class MidTurnJudgeRunsTest {

    private static final String JUDGE = "fos-mid-turn-judge";

    @Autowired
    private MidTurnJudgeRuns judgeRuns;

    @Autowired
    private HermesRunsClient hermes;

    @Autowired
    private HermesDashboardClient dashboard;

    @Autowired
    private AgentExecutionRepository executions;

    @Autowired
    private ExecutionEventRepository events;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private TestClock clock;

    private CurrentUser dad;
    private Long rootId;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        events.deleteAll();
        executions.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        rootId = executions.saveAndFlush(AgentExecution.builder().userId(dad.id()).profileName("dad").costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(Instant.now()).build()).id();
        when(dashboard.judgeReadiness(JUDGE)).thenReturn(Optional.of(true));
    }


    @AfterEach
    void tearDown() {
        stub().beforeAwait(() -> {
        });
    }


    private static HermesRunResult result(String runId, String output) {
        return HermesRunResult.of(runId, "session", "completed", output, "model", "provider", TokenUsage.empty());
    }


    private AgentExecution judgeRow(Judged judged) {
        return executions.findById(judged.executionId()).orElseThrow();
    }


    @Test
    @DisplayName("판정 profile 로 보낸 판단이 끝나면 그 turn 루트의 에이전트 없는 자식 줄이 성공으로 남고 결과를 읽는다")
    void successLeavesAgentlessChildRow() {
        stub().willAnswer(command -> result("judge-run", "{\"intent\":\"new\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}"));

        Judged judged = judgeRuns.judge(dad, rootId, "새 글: 내일 날씨는?", Set.of());

        assertThat(judged.verdict().action()).isEqualTo(Action.LATER);
        AgentExecution row = judgeRow(judged);
        assertThat(row.agentId()).isNull();
        assertThat(row.conversationId()).isNull();
        assertThat(row.parentExecutionId()).isEqualTo(rootId);
        assertThat(row.rootExecutionId()).isEqualTo(rootId);
        assertThat(row.profileName()).isEqualTo(JUDGE);
        assertThat(row.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(stub().received().getLast().profileName()).isEqualTo(JUDGE);
        assertThat(stub().deletedSessions()).extracting(StubHermesRunsClient.SessionLookup::profileName).contains(JUDGE);
    }


    @Test
    @DisplayName("Hermes 가 실패로 끝내면 판단 실패로 보고 줄을 실패로 남긴다")
    void hermesFailureIsJudgeFailure() {
        stub().willAnswer(command -> HermesRunResult.of("judge-failed", "session", "failed", null, "model", "provider", TokenUsage.empty()));

        Judged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());

        assertThat(judged.verdict().failure()).isEqualTo("HERMES_ERROR");
        assertThat(judged.verdict().action()).isEqualTo(Action.STEER);
        assertThat(judgeRow(judged).status()).isEqualTo(ExecutionStatus.FAILED);
    }


    @Test
    @DisplayName("상한 안에 답이 없으면 그 실행에 멈춤을 보내고 시간 초과로 실패한다")
    void timeoutStopsTheRun() throws InterruptedException {
        CountDownLatch never = new CountDownLatch(1);
        stub().willAnswer(command -> result("judge-slow", "{\"intent\":\"stop\"}"));
        stub().beforeAwait(() -> {
            try {
                never.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        Judged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());
        never.countDown();

        assertThat(judged.verdict().failure()).isEqualTo("TIMEOUT");
        assertThat(stub().stopped()).contains("judge-slow");
        assertThat(judgeRow(judged).errorCode()).isEqualTo("TIMEOUT");
    }


    @Test
    @DisplayName("판정 profile 이 준비되지 않으면 Hermes 에 보내지 않고도 실패한 판단 줄을 남긴다")
    void notReadyProfileStillLeavesRow() {
        clock.advance(Duration.ofMinutes(30));
        when(dashboard.judgeReadiness(JUDGE)).thenReturn(Optional.of(false));

        Judged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());

        assertThat(judged.verdict().failure()).isEqualTo("PROFILE_NOT_READY");
        assertThat(stub().received()).isEmpty();
        AgentExecution row = judgeRow(judged);
        assertThat(row.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.parentExecutionId()).isEqualTo(rootId);
    }
}
