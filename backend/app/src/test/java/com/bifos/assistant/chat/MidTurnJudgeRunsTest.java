package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeRuns;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Action;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 답 중 글 판단 실행이 원래 에이전트 profile 로 돌고, 성공이나 실패와 상관없이 그 turn 루트의 자식 줄을 남기는지 본다(mid-turn-message 설계 「판단 호출」, REQ9).
 */
@BackendIntegrationTest
@OverrideProperties("assistant.chat.mid-turn.judge-timeout=300ms")
class MidTurnJudgeRunsTest {

    private static final String PROFILE = "dad";

    @Autowired
    private MidTurnJudgeRuns judgeRuns;

    @Autowired
    private HermesRunsClient hermes;

    @Autowired
    private AgentRepository agents;

    @Autowired
    private AgentExecutionRepository executions;

    @Autowired
    private ModelTierService modelTiers;

    @Autowired
    private ExecutionEventRepository events;

    @Autowired
    private AppUserRepository users;

    private Agent agent;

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
        agents.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        agent = agents.save(Agent.of(PROFILE, "비서", PROFILE, "http://agent-runtime.test/p/dad", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        rootId = executions.saveAndFlush(AgentExecution.builder().userId(dad.id()).agentId(agent.id()).profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION).provider("personal-provider").status(ExecutionStatus.RUNNING).startedAt(Instant.now()).build()).id();
    }


    private AgentExecution judgeRow(MidTurnJudged judged) {
        return executions.findById(judged.executionId()).orElseThrow();
    }


    @Test
    @DisplayName("원래 에이전트의 별도 session 으로 보낸 판단이 끝나면 그 turn 루트의 자식 줄이 성공으로 남는다")
    void successLeavesChildRow() {
        stub().willJudge("{\"intent\":\"new\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}");

        MidTurnJudged judged = judgeRuns.judge(dad, rootId, "새 글: 내일 날씨는?", Set.of());

        assertThat(judged.verdict().action()).isEqualTo(Action.LATER);
        AgentExecution row = judgeRow(judged);
        assertThat(row.agentId()).isEqualTo(agent.id());
        assertThat(row.conversationId()).isNull();
        assertThat(row.parentExecutionId()).isEqualTo(rootId);
        assertThat(row.rootExecutionId()).isEqualTo(rootId);
        assertThat(row.profileName()).isEqualTo(PROFILE);
        assertThat(row.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(stub().judged()).hasSize(1);
        assertThat(stub().received()).as("대화 turn 실행으로 세지 않는다").isEmpty();
        assertThat(stub().deletedSessions()).extracting(StubHermesRunsClient.SessionLookup::profileName).contains(PROFILE);
    }


    @Test
    @DisplayName("원래 실행의 개인 구독 provider 로 판단 모델을 해석해 그 모델로 제출하고 실행 기록에 남긴다")
    void personalJudgeUsesOriginProviderAndRecordsModel() {
        ModelChoice personal = ModelChoice.of("personal-provider", "personal-fast", null);
        doReturn(new ResolvedModelTier(personal, ModelTier.INSTANT, "personal"))
            .when(modelTiers).judgeChoice(eq(dad), any(Agent.class), eq("personal-provider"), eq(ModelTier.INSTANT));
        stub().willJudge("{\"intent\":\"new\"}");

        MidTurnJudged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());

        assertThat(stub().judged()).hasSize(1);
        assertThat(stub().judged().getFirst().provider()).isEqualTo(personal.provider());
        assertThat(stub().judged().getFirst().model()).isEqualTo(personal.model());
        AgentExecution row = judgeRow(judged);
        assertThat(row.provider()).isEqualTo(personal.provider());
        assertThat(row.model()).isEqualTo(personal.model());
    }


    @Test
    @DisplayName("Hermes 가 실패로 끝내면 판단 실패로 보고 줄을 실패로 남긴다")
    void hermesFailureIsJudgeFailure() {
        stub().willJudge(command -> null);

        MidTurnJudged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());

        assertThat(judged.verdict().failure()).isEqualTo("HERMES_ERROR");
        assertThat(judged.verdict().action()).isEqualTo(Action.STEER);
        assertThat(judgeRow(judged).status()).isEqualTo(ExecutionStatus.FAILED);
    }


    @Test
    @DisplayName("상한 안에 답이 없으면 그 실행에 멈춤을 보내고 시간 초과로 실패한다")
    void timeoutStopsTheRun() throws InterruptedException {
        CountDownLatch never = new CountDownLatch(1);
        stub().willJudge("{\"intent\":\"stop\"}");
        stub().beforeJudgeAwait(() -> {
            try {
                never.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        MidTurnJudged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());
        never.countDown();

        assertThat(judged.verdict().failure()).isEqualTo("TIMEOUT");
        assertThat(stub().stopped()).contains(judgeRow(judged).hermesRunId());
        assertThat(judgeRow(judged).errorCode()).isEqualTo("TIMEOUT");
    }


    @Test
    @DisplayName("다른 사용자의 원래 실행이나 읽을 권한이 사라진 에이전트로 판단하지 않는다")
    void rejectsForeignOriginOrUnreadableAgent() {
        AppUser stranger = users.save(AppUser.of("stranger@example.com", "사용자", 1L, UserRole.MEMBER));
        CurrentUser foreign = new CurrentUser(stranger.id(), stranger.email(), stranger.displayName(), stranger.groupId(), stranger.role());
        assertThat(judgeRuns.judge(foreign, rootId, "글", Set.of()).executionId()).isNull();
        agent.changeAccess(true, AgentVisibility.PRIVATE, stranger.id());
        agents.save(agent);
        assertThat(judgeRuns.judge(dad, rootId, "글", Set.of()).executionId()).isNull();
        assertThat(stub().judged()).isEmpty();
    }


    @Test
    @DisplayName("원래 에이전트가 꺼졌으면 Hermes 에 보내지 않고도 실패한 판단 줄을 남긴다")
    void notReadyProfileStillLeavesRow() {
        agent.changeAccess(false, AgentVisibility.PRIVATE, dad.id());
        agents.save(agent);

        MidTurnJudged judged = judgeRuns.judge(dad, rootId, "새 글", Set.of());

        assertThat(judged.verdict().failure()).isEqualTo("PROFILE_NOT_READY");
        assertThat(stub().judged()).isEmpty();
        AgentExecution row = judgeRow(judged);
        assertThat(row.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.hermesSessionId()).isNull();
        assertThat(row.parentExecutionId()).isEqualTo(rootId);
    }
}
