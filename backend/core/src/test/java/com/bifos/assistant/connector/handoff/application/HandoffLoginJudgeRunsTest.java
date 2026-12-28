package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.connector.handoff.config.LoginJudgeProperties;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.infra.HermesRunOutcomes;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestModelAskRuns;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** 로그인 판단 실행이 정한 session 으로 돌고, 답을 실행 줄에 적지 않으며, 실패를 빈 값으로 돌려주는지 본다(in-chat-login 설계 「PR8 판단 호출」). */
class HandoffLoginJudgeRunsTest {

    private static final Long USER = 5L;
    private static final Long ORIGIN = 40L;
    private static final RuntimeTarget HERMES = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");
    private static final ModelChoice CHOICE = ModelChoice.of("p1", "m1", null);

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final AgentService agents = mock(AgentService.class);
    private final AgentProfileChanges profileChanges = mock(AgentProfileChanges.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final LoginJudgeExecutions judges = mock(LoginJudgeExecutions.class);
    private final ExecutionRecorder recorder = mock(ExecutionRecorder.class);
    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final LoginJudgePurge purge = mock(LoginJudgePurge.class);
    private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class);
    private final ModelProviderDeclarations providers = mock(ModelProviderDeclarations.class);
    private final HandoffLoginJudgeRuns runs = new HandoffLoginJudgeRuns(executions, agents, profileChanges, users, modelTiers, judges,
        new StaticListableBeanFactory(Map.of("recorder", recorder)).getBeanProvider(ExecutionRecorder.class),
        TestModelAskRuns.of(runtimes, limiter, recorder), purge,
        new LoginJudgeProperties(ModelTier.INSTANT), providers);
    private final Agent agent = mock(Agent.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final AgentExecution judge = mock(AgentExecution.class);


    @BeforeEach
    void setUp() {
        when(origin.userId()).thenReturn(USER);
        when(origin.agentId()).thenReturn(3L);
        when(executions.findById(ORIGIN)).thenReturn(Optional.of(origin));
        when(agents.findById(3L)).thenReturn(Optional.of(agent));
        when(agent.id()).thenReturn(3L);
        when(agent.isReadableBy(USER)).thenReturn(true);
        when(agent.enabled()).thenReturn(true);
        when(agent.runtimeTarget()).thenReturn(HERMES);
        when(origin.provider()).thenReturn("personal-provider");
        when(profileChanges.locked(eq(3L), any())).thenAnswer(call -> call.<Function<Agent, Object>>getArgument(1).apply(agent));
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(USER);
        when(user.role()).thenReturn(UserRole.MEMBER);
        when(users.findById(USER)).thenReturn(Optional.of(user));
        when(modelTiers.judgeChoice(any(CurrentUser.class), eq(agent), eq("personal-provider"), eq(ModelTier.INSTANT)))
            .thenReturn(new ResolvedModelTier(CHOICE, ModelTier.INSTANT));
        when(recorder.startJudgment(any(), eq(agent), eq(CHOICE), eq(ModelTier.INSTANT), anyString(), any(ExecutionAdmission.class), eq(origin), any())).thenReturn(judge);
        when(judge.id()).thenReturn(90L);
        when(judge.userId()).thenReturn(USER);
        when(judge.hermesSessionId()).thenReturn("login-judge-x");
        when(runtimes.of(HERMES)).thenReturn(runtime);
        when(runtime.submit(any())).thenReturn("run-1");
    }


    @Test
    @DisplayName("원래 실행이 개인 구독 범주로 돌았다면 그 범주의 판단 모델을 보내고 공용 모델 검사를 부르지 않는다")
    void personalJudgeUsesOriginProvider() {
        ModelChoice personal = ModelChoice.of("personal-provider", "personal-fast", null);
        when(modelTiers.judgeChoice(any(CurrentUser.class), eq(agent), eq("personal-provider"), eq(ModelTier.INSTANT)))
            .thenReturn(new ResolvedModelTier(personal, ModelTier.INSTANT, "personal"));
        when(recorder.startJudgment(any(), eq(agent), eq(personal), eq(ModelTier.INSTANT), anyString(), any(ExecutionAdmission.class), eq(origin), any()))
            .thenReturn(judge);
        RunResult result = mock(RunResult.class);
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("{}");
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(result);

        assertThat(runs.run(request(true))).contains("{}");
        ArgumentCaptor<RunCommand> command = ArgumentCaptor.forClass(RunCommand.class);
        verify(runtime).submit(command.capture());
        assertThat(command.getValue().provider()).isEqualTo("personal-provider");
        assertThat(command.getValue().model()).isEqualTo("personal-fast");
        verify(modelTiers, never()).requireRunnable(any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @DisplayName("로그인 화면 판단 여부와 모델이 지원하는 강도에 따라 실행 강도를 고른다")
    @CsvSource(nullValues = "기본값", value = {
        "지원하는 모델의 로그인 화면 판단은 중간 강도로 보내고 기록한다, true, true, high, medium",
        "지원하지 않는 모델의 로그인 화면 판단은 설정 강도로 보낸다, true, false, high, high",
        "같은 모델이어도 로그인 화면 판단이 아니면 설정 강도로 보낸다, false, true, high, high",
        "설정 강도가 낮으면 그대로 보낸다, true, true, low, low",
        "추론을 끄기로 한 설정을 따른다, true, true, none, none",
        "설정 강도를 비웠으면 실행에서도 비운다, true, true, 기본값, 기본값"
    })
    void screenEffortFollowsModelSupport(String scenario, boolean loginScreen, boolean supportsMedium, String configuredEffort, String expectedEffort) {
        ModelChoice configured = ModelChoice.of("personal-provider", "personal-fast", configuredEffort);
        ModelChoice expected = ModelChoice.of(configured.provider(), configured.model(), expectedEffort);
        ModelProviderDeclaration declaration = mock(ModelProviderDeclaration.class);
        when(providers.cachedByHermesProvider(configured.provider())).thenReturn(Optional.of(declaration));
        when(declaration.model(configured.model())).thenReturn(Optional.of(new ModelProviderDeclaration.Model(configured.model(), "빠른 모델",
            supportsMedium ? List.of("medium", "high") : List.of("high"))));
        when(modelTiers.judgeChoice(any(CurrentUser.class), eq(agent), eq(configured.provider()), eq(ModelTier.INSTANT)))
            .thenReturn(new ResolvedModelTier(configured, ModelTier.INSTANT, "personal"));
        when(recorder.startJudgment(any(), eq(agent), eq(expected), eq(ModelTier.INSTANT), anyString(), any(), eq(origin), any())).thenReturn(judge);
        RunResult result = mock(RunResult.class);
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("{}");
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(result);

        LoginJudgeRun run = loginScreen ? LoginJudgeRun.screen(USER, ORIGIN, true, "지시문", "화면 요약") : request(true);
        assertThat(runs.run(run)).as(scenario).contains("{}");
        ArgumentCaptor<RunCommand> command = ArgumentCaptor.forClass(RunCommand.class);
        verify(runtime).submit(command.capture());
        assertThat(command.getValue().reasoningEffort()).isEqualTo(expectedEffort);
        verify(recorder).complete(judge, agent, result, expected);
    }


    @Test
    @DisplayName("정한 session 과 지시문, 20초 기다림으로 돌고 답을 돌려주며 실행 줄에는 답을 적지 않고 기록을 지운다")
    void returnsAnswerWithoutStoringItAndPurges() {
        RunResult result = mock(RunResult.class);
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("{\"login\": true}");
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(result);

        Optional<String> answer = runs.run(request(true));

        assertThat(answer).contains("{\"login\": true}");
        ArgumentCaptor<String> session = ArgumentCaptor.forClass(String.class);
        verify(recorder).startJudgment(any(), eq(agent), eq(CHOICE), eq(ModelTier.INSTANT), session.capture(), eq(ExecutionAdmission.CHILD), eq(origin), any());
        assertThat(session.getValue()).startsWith("login-judge-");
        InOrder order = inOrder(judges, runtime);
        order.verify(judges).markJudge(90L);
        order.verify(runtime).submit(any());
        ArgumentCaptor<RunCommand> command = ArgumentCaptor.forClass(RunCommand.class);
        verify(runtime).submit(command.capture());
        assertThat(command.getValue().instructions()).isEqualTo("지시문");
        assertThat(command.getValue().input()).isEqualTo("화면 요약");
        assertThat(command.getValue().sessionId()).isEqualTo("login-judge-x");
        assertThat(command.getValue().provider()).isEqualTo(CHOICE.provider());
        assertThat(command.getValue().model()).isEqualTo(CHOICE.model());
        verify(recorder).complete(judge, agent, result, CHOICE);
        verify(purge).purgeNow(judge, agent);
    }


    @Test
    @DisplayName("20초를 넘기면 멈추라고 보내고 원격 run 이 끝날 때까지 자리를 쥐며, 실패로 남기고 기록 지우기는 점검에 맡긴다")
    void timeoutStopsAndFailsWithoutImmediatePurge() {
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT)))
            .thenThrow(new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "timeout"));

        assertThat(runs.run(request(false))).isEmpty();

        verify(limiter).holdUntilRemoteEnds(USER, 90L, HERMES, "run-1", false);
        verify(recorder).fail(judge, "HERMES_RUN_TIMEOUT");
        verify(purge, never()).purgeNow(any(), any());
    }


    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"HERMES_RUN_TIMEOUT", "HERMES_UNAVAILABLE", "REMOTE_RUN_LOST", "HERMES_BUSY"})
    @DisplayName("시간 초과, 연결 실패, 잃은 실행은 답을 받지 못했다고 알리고, 붐벼서 거절당한 것은 다시 물을 일로 알리지 않는다")
    void tellsUnansweredFromRefused(ErrorCode code) {
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenThrow(new ApiException(code, "no answer"));

        assertThat(runs.ask(request(true)).unanswered()).isEqualTo(code != ErrorCode.HERMES_BUSY);
        verify(runtime).submit(any());
    }


    @Test
    @DisplayName("Hermes 에 보내지 못한 연결 실패도 답을 받지 못한 것이고, 사용자 실행 한도에 막힌 것은 아니다")
    void submitFailureIsUnansweredButBusyUserIsNot() {
        when(runtime.submit(any())).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        assertThat(runs.ask(request(true)).unanswered()).isTrue();

        when(recorder.startJudgment(any(), any(), any(), any(), anyString(), any(ExecutionAdmission.class), eq(origin), any()))
            .thenThrow(new ApiException(ErrorCode.USER_BUSY, "busy"));
        assertThat(runs.ask(request(true)).unanswered()).isFalse();
    }


    @ParameterizedTest(name = "상태={0}, 오류={1}")
    @CsvSource({"failed, provider said: quota exhausted (429)", "failed, ⚠️ Provider authentication failed: key", "failed, insufficient balance",
        "failed, model not found", "cancelled, ", "interrupted, "})
    @DisplayName("Hermes 가 끝났다고 답한 실행은 사용 한도, 막힌 계정, 잔액, 없는 모델, 취소 가운데 무엇이든 다시 물을 일로 알리지 않는다")
    void finishedRunIsNotUnanswered(String status, String error) {
        RunResult result = HermesRunOutcomes.toRunResult(new HermesRunResult("run-1", "s", status, null, "m1", "p1", error, TokenUsage.empty(), null));
        assertThat(result.succeeded()).isFalse();
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(result);

        assertThat(runs.ask(request(true))).isEqualTo(LoginJudgeAnswer.NONE);
    }


    @ParameterizedTest
    @ValueSource(ints = {400, 401, 409})
    @DisplayName("Hermes 가 요청을 거절했으면 다시 보내도 같으므로 다시 물을 일로 알리지 않는다")
    void rejectedRequestIsNotUnanswered(int status) {
        when(runtime.submit(any())).thenThrow(new HermesRequestRejected(ErrorCode.HERMES_UNAVAILABLE, "rejected", status, null));

        assertThat(runs.ask(request(true))).isEqualTo(LoginJudgeAnswer.NONE);
    }


    @Test
    @DisplayName("기다리는 동안 사람이 멈춘 판단은 시간 초과로 끝나도 다시 물을 일로 알리지 않는다")
    void stoppedJudgeIsNotUnanswered() {
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenAnswer(invocation -> {
            runs.stopFor(ORIGIN);
            throw new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "timeout");
        });

        assertThat(runs.ask(request(true)).unanswered()).isFalse();
    }


    @Test
    @DisplayName("판단 표시를 적지 못하면 Hermes 에 보내지 않고 줄을 실패로 남긴다")
    void markFailureDoesNotSubmit() {
        doThrow(new IllegalStateException("db")).when(judges).markJudge(90L);

        assertThat(runs.run(request(false))).isEmpty();

        verify(runtime, never()).submit(any());
        verify(recorder).fail(judge, "LOGIN_JUDGE_MARK_FAILED");
    }


    @Test
    @DisplayName("사용자 실행 한도에 닿으면 실행을 보내지 않고 빈 값이다")
    void userBusyIsEmpty() {
        when(recorder.startJudgment(any(), any(), any(), any(), anyString(), any(ExecutionAdmission.class), eq(origin), any()))
            .thenThrow(new ApiException(ErrorCode.USER_BUSY, "busy"));

        assertThat(runs.run(request(false))).isEmpty();

        verify(runtime, never()).submit(any());
    }


    @Test
    @DisplayName("다른 사용자의 origin 실행이나 Hermes 가 아닌 에이전트면 줄을 만들지 않고 빈 값이다")
    void foreignOriginOrOtherRuntimeIsEmpty() {
        when(origin.userId()).thenReturn(6L);
        assertThat(runs.run(request(false))).isEmpty();

        when(origin.userId()).thenReturn(USER);
        when(agent.runtimeTarget()).thenReturn(new RuntimeTarget(RuntimeKind.ACP, "acp", "dad"));
        assertThat(runs.run(request(false))).isEmpty();

        verify(recorder, never()).startJudgment(any(), any(), any(), any(), anyString(), any(ExecutionAdmission.class), eq(origin), any());
    }


    @Test
    @DisplayName("원래 에이전트를 읽을 권한이 사라지면 판단을 시작하지 않는다")
    void unreadableOriginAgentIsRejected() {
        when(agent.isReadableBy(USER)).thenReturn(false);

        assertThat(runs.run(request(true))).isEmpty();
        verify(runtime, never()).submit(any());
        verify(recorder, never()).startJudgment(any(), any(), any(), any(), anyString(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인을 그만두면 그 넘기기를 낸 실행의 도는 판단 run 에만 멈추라고 보내고, 끝난 판단과 다른 실행의 판단에는 보내지 않는다")
    void stopForStopsOnlyRunningJudgeOfThatOrigin() {
        RunResult cancelled = mock(RunResult.class);
        when(cancelled.succeeded()).thenReturn(false);
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenAnswer(invocation -> {
            runs.stopFor(ORIGIN + 1);
            verify(runtime, never()).stop(any(), anyString());
            runs.stopFor(ORIGIN);
            return cancelled;
        });

        assertThat(runs.run(request(false))).isEmpty();

        verify(runtime).stop(HERMES, "run-1");
        runs.stopFor(ORIGIN);
        verify(runtime).stop(any(), anyString());
    }


    @Test
    @DisplayName("판단을 Hermes 에 보내는 동안 로그인을 그만두면 run 번호를 받자마자 그 run 에 멈추라고 보낸다")
    void stopDuringSubmitStopsRunOnceItHasId() {
        when(runtime.submit(any())).thenAnswer(invocation -> {
            runs.stopFor(ORIGIN);
            return "run-1";
        });
        RunResult cancelled = mock(RunResult.class);
        when(cancelled.succeeded()).thenReturn(false);
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(cancelled);

        assertThat(runs.run(request(false))).isEmpty();

        verify(runtime).stop(HERMES, "run-1");
    }


    @Test
    @DisplayName("판단을 보내기 전에 로그인을 그만두면 Hermes 에 보내지 않고 실행 줄을 그만둔 판단으로 남긴다")
    void stopBeforeSubmitDoesNotSubmit() {
        doAnswer(invocation -> {
            runs.stopFor(ORIGIN);
            return null;
        }).when(modelTiers).requireRunnable(any(), eq(agent), eq(CHOICE));

        assertThat(runs.run(request(false))).isEmpty();

        verify(runtime, never()).submit(any());
        verify(recorder).fail(judge, "LOGIN_JUDGE_STOPPED");
    }


    @Test
    @DisplayName("도구를 쓰지 않는 판단은 session 이름의 앞붙임으로 구분하고, 로그인 판단의 session 은 그대로 둔다")
    void namesToollessSession() {
        runs.run(new LoginJudgeRun(USER, ORIGIN, true, "지시문", "화면 요약", true));
        runs.run(request(true));

        var sessions = ArgumentCaptor.forClass(String.class);
        verify(recorder, times(2)).startJudgment(any(), any(), any(), any(), sessions.capture(), any(), any(), any());
        assertThat(sessions.getAllValues().getFirst()).startsWith("money-judge-");
        assertThat(sessions.getAllValues().getLast()).startsWith("login-judge-");
        assertThat(RunSession.withoutTools(sessions.getAllValues().getFirst())).isTrue();
        assertThat(RunSession.withoutTools(sessions.getAllValues().getLast())).isFalse();
    }


    @Test
    @DisplayName("끝난 판단의 기록을 지우는 동안 로그인을 그만둬도 이미 끝난 run 에 멈추라고 보내지 않는다")
    void purgesAfterLeavingRunningJudges() {
        RunResult result = mock(RunResult.class);
        when(result.succeeded()).thenReturn(true);
        when(result.output()).thenReturn("{}");
        when(runtime.awaitCompletion(any(), eq("run-1"), eq(RunWait.LOGIN_JUDGMENT))).thenReturn(result);
        doAnswer(invocation -> {
            runs.stopFor(ORIGIN);
            return null;
        }).when(purge).purgeNow(judge, agent);

        assertThat(runs.run(request(false))).contains("{}");

        verify(purge).purgeNow(judge, agent);
        verify(runtime, never()).stop(any(), anyString());
    }


    private static LoginJudgeRun request(boolean child) {
        return new LoginJudgeRun(USER, ORIGIN, child, "지시문", "화면 요약");
    }
}
