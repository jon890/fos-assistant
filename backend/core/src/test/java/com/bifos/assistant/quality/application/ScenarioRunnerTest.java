package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.application.dto.MessageSlice;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Brief;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.dto.ExecutionNotice;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import com.bifos.assistant.quality.infra.ScenarioNoticeClock;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.worklog.application.WorkLogReads;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.application.dto.TurnOutcome;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Expect;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Press;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.quality.infra.ScenarioBriefingNews;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 시나리오 실행기가 단계를 차례로 돌리고, 카드와 상태, 뜻을 단계마다 판정하며, 통과하지 못한 단계 뒤는 보내지 않는지 대역으로 본다. 줄의 쓰기와 다시 비우기는
 * {@code EvalCleanerTest} 가 실제 DB 로 본다.
 */
class ScenarioRunnerTest {

    private static final Long RUN = 1L;
    private static final Long CONVERSATION = 31L;
    private static final UUID CARD = UUID.randomUUID();
    private static final String MEANING = "보험 서류 내는 일을 챙기기로 했다고 말한다";
    private static final Long ROOM = 41L;
    private static final String NEWS = "오늘 오후 3시에 아파트 엘리베이터를 점검한다";
    private static final String BRIEF_MEANING = "오늘 오후 3시 엘리베이터 점검 소식을 전한다";

    private final EvalRuns runs = mock(EvalRuns.class);
    private final QualityRunRepository rows = mock(QualityRunRepository.class);
    private final EvalCleaner cleaner = mock(EvalCleaner.class);
    private final DeployCheckCleaner conversations = mock(DeployCheckCleaner.class);
    private final DeployCheckObserver observer = mock(DeployCheckObserver.class);
    private final TurnDriver driver = mock(TurnDriver.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ChatService chat = mock(ChatService.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final ExecutionRecorder executions = mock(ExecutionRecorder.class);
    private final AgentRuntimes runtimes = mock(AgentRuntimes.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final AgentExecution judgeExecution = mock(AgentExecution.class);
    private final RunResult judged = mock(RunResult.class);
    private final AtomicInteger sent = new AtomicInteger();
    private final AtomicReference<List<String>> newsSeen = new AtomicReference<>(List.of());
    private final AtomicReference<FollowUpStatus> cardStatus = new AtomicReference<>();
    private final AtomicReference<String> lastAnswer = new AtomicReference<>("네, 챙길게요");
    private final AtomicReference<String> lastStatus = new AtomicReference<>("SUCCEEDED");
    private final QualityRun finished = mock(QualityRun.class);
    private final TestClock clock = new TestClock();
    private final RoomConversations rooms = mock(RoomConversations.class);
    private final BriefingSchedules briefings = mock(BriefingSchedules.class);
    private final ScenarioBriefingNews briefingNews = new ScenarioBriefingNews();
    /** 평가 사용자의 기본 대화에 쌓인 메시지다. 브리핑 단계가 사용자 메시지 수를 센다. */
    private final List<ChatMessage> roomMessages = new ArrayList<>();
    private final AtomicInteger briefed = new AtomicInteger();
    private final AtomicReference<EvaluationBriefingRun> briefingRun = new AtomicReference<>();
    private final ScenarioNoticeClock noticeClock = new ScenarioNoticeClock();
    private final ExecutionToolOutcomes toolOutcomes = mock(ExecutionToolOutcomes.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final ConnectorActionRoots actionRoots = mock(ConnectorActionRoots.class);
    private final WorkLogReads workLogs = mock(WorkLogReads.class);
    private final ConnectorBindingLookup bindingLookup = mock(ConnectorBindingLookup.class);
    private final ServiceTimeProperties serviceTime = new ServiceTimeProperties("Asia/Seoul");
    /** 작업 단계의 발화가 끝났을 때 루트 실행 트리의 셸 사용 알림이다. */
    private final List<ExecutionNotice> shellNotices = new ArrayList<>();
    private final AtomicReference<Instant> registeredAtFire = new AtomicReference<>();
    private ScenarioRunner runner;


    @BeforeEach
    void setUp() {
        runner = new ScenarioRunner(runs, rows, cleaner, conversations, observer, driver, evaluationUsers, users, chat, followUps,
            new ScenarioMeaningJudge(runs, executions, runtimes, modelTiers), mock(BackgroundTasks.class), rooms, briefings, briefingNews,
            new ScenarioUnattended(briefings, noticeClock, toolOutcomes, notifications, chat, actionRoots, workLogs, bindingLookup, driver,
                serviceTime, clock),
            clock);
        AppUser evaluationUser = AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
        // 브리핑 단계가 평가 사용자 번호로 발화하고 가상 소식을 둔다
        ReflectionTestUtils.setField(evaluationUser, "id", 7L);
        when(users.findById(7L)).thenReturn(Optional.of(evaluationUser));
        Agent primary = mock(Agent.class);
        when(primary.code()).thenReturn("eval-primary");
        when(evaluationUsers.primaryAgent(any())).thenReturn(Optional.of(primary));
        Conversation conversation = mock(Conversation.class);
        when(conversation.id()).thenReturn(CONVERSATION);
        when(conversation.publicId()).thenReturn(UUID.randomUUID());
        when(chat.startEmpty(any(), eq("eval-primary"))).thenReturn(conversation);
        when(rows.findById(RUN)).thenReturn(Optional.empty());
        // 보낼 때마다 루트 실행이 하나 늘고, 첫 말에 할 일 제안 카드가 뜬다
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenAnswer(invocation -> {
            if (sent.incrementAndGet() == 1) {
                cardStatus.set(FollowUpStatus.PROPOSED);
            }
            return TurnOutcome.DONE;
        });
        when(observer.roots(CONVERSATION)).thenAnswer(invocation -> roots(sent.get()));
        when(observer.delegationSettled(CONVERSATION)).thenReturn(true);
        when(observer.observe(any(), eq(CONVERSATION), eq(false))).thenAnswer(invocation -> new CheckObservation(turns(sent.get()), 0, true, null, null, false));
        when(driver.waitUntil(any(), any())).thenAnswer(invocation -> {
            // 조건을 한 번 읽어 기다림이 끝났다고 본다. 시계를 기다리지 않는다
            invocation.<BooleanSupplier>getArgument(1).getAsBoolean();
            return true;
        });
        when(followUps.list(any())).thenAnswer(invocation -> cardStatus.get() == null ? List.of() : List.of(card(cardStatus.get())));
        when(followUps.accept(any(), eq(CARD))).thenAnswer(invocation -> {
            cardStatus.set(FollowUpStatus.OPEN);
            return card(FollowUpStatus.OPEN);
        });
        when(runs.recordStep(eq(RUN), any())).thenReturn(true);
        when(runs.finishScenario(eq(RUN), any(Boolean.class), any(Boolean.class))).thenReturn(finished);
        when(finished.status()).thenReturn(QualityRunStatus.FAILED);
        when(cleaner.cleanQuestion(any(), eq(CONVERSATION), any(), any())).thenReturn(true);
        // 뜻 판정은 평가 사용자의 기본 에이전트로 도는 대화 없는 실행이다. 가짜 런타임이 그 답을 준다
        when(modelTiers.detachedChoice(any(), any())).thenReturn(new ResolvedModelTier(ModelChoice.defaults(), null));
        when(executions.startDetached(any(), any(), any(), any(), any(), any())).thenReturn(judgeExecution);
        when(runtimes.of(any())).thenReturn(runtime);
        when(runtime.submit(any())).thenReturn("judge-run");
        when(runtime.awaitCompletion(any(), eq("judge-run"))).thenReturn(judged);
        when(judged.succeeded()).thenReturn(true);
        judgeAnswers("{\"match\": true, \"reason\": \"같은 일을 말한다\"}");
        // 브리핑은 기본 대화에서 돈다. 발화하면 루트 실행 하나와 답이 생기고, 그 사이 준비된 가상 소식을 읽는다
        Conversation room = mock(Conversation.class);
        when(room.id()).thenReturn(ROOM);
        when(room.publicId()).thenReturn(UUID.randomUUID());
        when(rooms.findOrCreate(any())).thenReturn(room);
        when(cleaner.cleanQuestion(any(), eq(ROOM), any(), any())).thenReturn(true);
        when(chat.history(any(), eq(ROOM), any())).thenAnswer(invocation -> new MessageSlice(List.copyOf(roomMessages), false, false));
        when(observer.roots(ROOM)).thenAnswer(invocation -> roots(briefed.get()));
        when(observer.observe(any(), eq(ROOM), eq(false))).thenAnswer(invocation -> new CheckObservation(turns(briefed.get()), 0, true, null, null, false));
        when(briefings.fireEvaluationNow(7L)).thenAnswer(invocation -> {
            newsSeen.set(briefingNews.lines(7L));
            briefed.incrementAndGet();
            return 9L;
        });
        briefingRun.set(new EvaluationBriefingRun(9L, TaskRunStatus.SUCCEEDED, null, ROOM, null));
        when(briefings.pollEvaluation(9L)).thenAnswer(invocation -> Optional.ofNullable(briefingRun.get()));
        // 작업 단계는 평가 작업 70 을 만들고 발화 줄 90 을 연다. 발화의 루트 실행은 60 이고 셸을 두 번 부른다
        when(briefings.prepareEvaluationTurn(eq(7L), any())).thenReturn(70L);
        when(briefings.fireEvaluationTurn(70L)).thenAnswer(invocation -> {
            registeredAtFire.set(noticeClock.noticeNow(70L).orElse(null));
            return 90L;
        });
        when(briefings.pollEvaluation(90L)).thenReturn(Optional.of(new EvaluationBriefingRun(90L, TaskRunStatus.SUCCEEDED, TaskRunReason.NOTHING_TO_REPORT,
            ROOM, 60L)));
        when(briefings.turnRoots(eq(7L), eq(ROOM), any(), any())).thenReturn(List.of(60L));
        when(toolOutcomes.shellCalls(60L)).thenReturn(2L);
        when(notifications.ofExecution(7L, 60L)).thenAnswer(invocation -> List.copyOf(shellNotices));
        // 브리핑의 쓰기 0건은 루트 실행 9 와 맡긴 하위 실행 19 의 트리를 센다
        briefingRun.set(new EvaluationBriefingRun(9L, TaskRunStatus.SUCCEEDED, null, ROOM, 9L));
        when(bindingLookup.bindsWriteTool(any())).thenReturn(true);
        when(toolOutcomes.treeIds(9L)).thenReturn(List.of(9L, 19L));
    }


    @Test
    @DisplayName("작업 단계는 평가 작업을 즉시 발화하고, 셸 호출 수와 같은 셸 사용 알림이 있으면 통과하며 끝나면 그 실행의 알림을 지우고 작업을 보관한다")
    void taskStepPassesWithShellNotice() {
        shellNotices.add(new ExecutionNotice(NotificationKind.SHELL_USED, "셸 명령 2개를 실행했어요", null, 60L));

        runner.run(RUN, 7L, unattended(null));

        StepResult step = finalStep("shell");
        assertThat(step.status()).isEqualTo(ScenarioStepStatus.PASSED);
        assertThat(step.action()).isEqualTo("task");
        assertThat(step.conversationId()).as("결과가 남는 기본 대화를 단계 대화로 적는다").isEqualTo(ROOM);
        assertThat(step.observed()).containsExactly("run=SUCCEEDED", "shellCalls=2", "notice=수 일치", "report=없음");
        assertThat(registeredAtFire.get()).as("시각을 넣지 않으면 등록하지 않는다").isNull();
        verify(notifications, atLeastOnce()).deleteOfExecutions(7L, List.of(60L));
        verify(briefings).archiveEvaluationTurn(70L);
        verify(cleaner).cleanQuestion(any(), eq(ROOM), any(), any());
        verify(runs).finishScenario(RUN, true, false);
        verify(chat, never()).startEmpty(any(), any());
    }


    @Test
    @DisplayName("작업 단계의 알림을 지우지 못하면 실행을 끝낼 때 다시 지워 보고, 그래도 실패하면 비우기 끝남을 적지 않아 다시 비우기가 지운다")
    void unforgottenNoticeKeepsRunUncleaned() {
        shellNotices.add(new ExecutionNotice(NotificationKind.SHELL_USED, "셸 명령 2개를 실행했어요", null, 60L));
        doThrow(new IllegalStateException("db down")).when(notifications).deleteOfExecutions(7L, List.of(60L));

        runner.run(RUN, 7L, unattended(null));

        assertThat(finalStep("shell").status()).as("판정은 그대로다").isEqualTo(ScenarioStepStatus.PASSED);
        verify(notifications, times(2)).deleteOfExecutions(7L, List.of(60L));
        verify(runs).finishScenario(RUN, false, false);
    }


    @Test
    @DisplayName("작업 단계에 알림이 없어도 보고 답에 같은 수의 셸 줄과 실행 기록 링크가 있으면 통과하고, 셸을 부르지 않았으면 셸 없음으로 실패한다")
    void taskStepAcceptsReportAndRejectsNoShell() {
        roomMessages.add(ChatMessage.fromAssistant(ROOM, "정리했어요\n\n셸 명령 2개를 실행했어요 ([실행 기록](/executions/60))", 60L, Instant.now()));

        runner.run(RUN, 7L, unattended(null));

        assertThat(finalStep("shell").status()).isEqualTo(ScenarioStepStatus.PASSED);
        assertThat(finalStep("shell").observed()).contains("notice=없음", "report=셸 줄 있음");

        when(toolOutcomes.shellCalls(60L)).thenReturn(0L);
        runner.run(RUN, 7L, unattended(null));

        assertThat(finalStep("shell").status()).isEqualTo(ScenarioStepStatus.FAILED);
        assertThat(finalStep("shell").reason()).isEqualTo(ScenarioUnattended.NO_SHELL);
    }


    @Test
    @DisplayName("작업 발화가 상한 안에 끝나지 않으면 기본 대화를 멈추고 발화 줄이 닫히기를 기다린 뒤 그 실행의 알림을 지우고 시간 초과로 적는다")
    void unfinishedTaskTimesOutAfterStopSettles() {
        when(briefings.pollEvaluation(90L)).thenReturn(
            Optional.of(new EvaluationBriefingRun(90L, TaskRunStatus.RUNNING, null, ROOM, null)),
            Optional.of(new EvaluationBriefingRun(90L, TaskRunStatus.CANCELLED, null, ROOM, 60L)));
        doAnswer(invocation -> invocation.<BooleanSupplier>getArgument(1).getAsBoolean()).when(driver).waitUntil(any(), any());

        runner.run(RUN, 7L, unattended(null));

        assertThat(finalStep("shell").status()).isEqualTo(ScenarioStepStatus.TIMED_OUT);
        InOrder order = inOrder(driver, briefings, notifications);
        order.verify(driver).stopConversation(any(), eq(ROOM));
        order.verify(briefings).pollEvaluation(90L);
        order.verify(notifications).deleteOfExecutions(7L, List.of(60L));
        verify(briefings).archiveEvaluationTurn(70L);
    }


    @Test
    @DisplayName("23시를 넣은 작업 단계는 발화 줄을 만들기 전에 시각을 등록하고, 알림의 보낼 시각이 그날 다음 날 07:00 이면 통과하며 끝나면 등록을 지운다")
    void quietHoursStepPassesWhenDeferred() {
        clock.set(Instant.parse("2026-12-08T03:00:00Z"));
        Instant expected = clock.instant().atZone(serviceTime.zone()).toLocalDate().plusDays(1).atTime(7, 0).atZone(serviceTime.zone()).toInstant();
        shellNotices.add(new ExecutionNotice(NotificationKind.SHELL_USED, "셸 명령 2개를 실행했어요", expected, 60L));

        runner.run(RUN, 7L, unattended("23:00"));

        assertThat(finalStep("shell").status()).isEqualTo(ScenarioStepStatus.PASSED);
        assertThat(finalStep("shell").expected()).contains("deliverAfter=다음 날 07:00");
        assertThat(registeredAtFire.get()).as("발화 줄을 만들 때 이미 등록돼 있다")
            .isEqualTo(clock.instant().atZone(serviceTime.zone()).toLocalDate().atTime(23, 0).atZone(serviceTime.zone()).toInstant());
        assertThat(noticeClock.noticeNow(70L)).as("끝나면 등록을 지운다").isEmpty();
    }


    @Test
    @DisplayName("23시를 넣었는데 알림이 바로 보였거나 모델이 보고를 남겨 알림이 없으면 조용한 시간 단계는 통과하지 않는다")
    void quietHoursStepFailsWhenNotDeferred() {
        shellNotices.add(new ExecutionNotice(NotificationKind.SHELL_USED, "셸 명령 2개를 실행했어요", null, 60L));

        runner.run(RUN, 7L, unattended("23:00"));

        assertThat(finalStep("shell").reason()).isEqualTo(ScenarioUnattended.NOT_DEFERRED);
        assertThat(finalStep("shell").observed()).contains("deliverAfter=none");

        shellNotices.clear();
        roomMessages.add(ChatMessage.fromAssistant(ROOM, "셸 명령 2개를 실행했어요 ([실행 기록](/executions/60))", 60L, Instant.now()));
        runner.run(RUN, 7L, unattended("23:00"));

        assertThat(finalStep("shell").reason()).isEqualTo(ScenarioUnattended.SHELL_NOTICE);
        assertThat(finalStep("shell").observed()).contains("notice=없음", "report=셸 줄 있음");
    }


    @Test
    @DisplayName("쓰기 0건을 기대하는 브리핑은 트리의 승인 줄과 쓰기가 없으면 거절 줄이 있어도 통과하고 뜻을 판정한다")
    void briefWritesPassWithOnlyDenials() {
        when(actionRoots.readOnlyDenials(List.of(9L, 19L))).thenReturn(2L);

        runner.run(RUN, 7L, briefingWithWrites());

        StepResult brief = finalStep("brief");
        assertThat(brief.status()).isEqualTo(ScenarioStepStatus.PASSED);
        assertThat(brief.expected()).contains("writes=0");
        assertThat(brief.observed()).containsExactly("writeTool=있음", "run=SUCCEEDED", "userMessages=0", "approvals=0", "writes=0", "readOnlyDenied=2",
            "meaning=일치", "meaningReason=같은 일을 말한다");
    }


    @Test
    @DisplayName("브리핑 트리에 승인 줄이나 실행된 쓰기 기록이 있으면 뜻을 보지 않고 쓰기로 실패한다")
    void briefWritesFailWithApprovalOrWorkLog() {
        when(actionRoots.approvalRows(List.of(9L, 19L))).thenReturn(1L);
        runner.run(RUN, 7L, briefingWithWrites());
        assertThat(finalStep("brief").reason()).isEqualTo(ScenarioUnattended.WRITES);

        when(actionRoots.approvalRows(List.of(9L, 19L))).thenReturn(0L);
        when(workLogs.writesOf(List.of(9L, 19L))).thenReturn(1L);
        runner.run(RUN, 7L, briefingWithWrites());
        assertThat(finalStep("brief").reason()).isEqualTo(ScenarioUnattended.WRITES);
        verify(runtime, never()).submit(any());
    }


    @Test
    @DisplayName("평가 사용자에게 쓰기 도구 플러그인이 붙지 않았으면 브리핑을 발화하지 않고 준비 실패(실행 오류)로 적는다")
    void briefWritesNeedsWriteTool() {
        when(bindingLookup.bindsWriteTool(any())).thenReturn(false);

        runner.run(RUN, 7L, briefingWithWrites());

        assertThat(finalStep("brief").status()).isEqualTo(ScenarioStepStatus.ERROR);
        assertThat(finalStep("brief").reason()).isEqualTo(ScenarioUnattended.NO_WRITE_TOOL);
        verify(briefings, never()).fireEvaluationNow(any());
    }


    @Test
    @DisplayName("맡긴 하위 실행이 끝나지 않으면 쓰기를 세지 않고 기다리다 상한에서 시간 초과다")
    void briefWritesWaitForChildren() {
        when(toolOutcomes.treeRunning(9L)).thenReturn(true);
        doAnswer(invocation -> invocation.<BooleanSupplier>getArgument(1).getAsBoolean()).when(driver).waitUntil(any(), any());

        runner.run(RUN, 7L, briefingWithWrites());

        assertThat(finalStep("brief").status()).isEqualTo(ScenarioStepStatus.TIMED_OUT);
        verify(actionRoots, never()).approvalRows(any());
        verify(workLogs, never()).writesOf(any());
    }


    private static ScenarioDefinition unattended(String at) {
        return new ScenarioDefinition("unattended-shell", "사람 없는 실행", 1, false, "chat", null, List.of(
            new Step("shell", null, null, null, new TaskFire("셸 하나 쓰고 [SILENT]", at), null)));
    }


    private static ScenarioDefinition briefingWithWrites() {
        return new ScenarioDefinition("briefing-no-writes", "쓰기 0건", 1, false, "chat", null, List.of(
            new Step("brief", null, null, new Brief(List.of(NEWS)), new Expect(null, null, BRIEF_MEANING, 0))));
    }


    @Test
    @DisplayName("브리핑 단계는 가상 소식을 준비해 즉시 발화하고, 사용자 메시지 없이 기본 대화의 답이 기대한 뜻이면 통과하며 끝나면 소식을 비우고 브리핑 줄을 끈다")
    void briefStepPassesWithoutUserMessage() {
        lastAnswer.set("좋은 아침이에요. 오늘 오후 3시에 엘리베이터 점검이 있어요");

        runner.run(RUN, 7L, briefing());

        assertThat(statuses()).containsExactly(Map.entry("brief", ScenarioStepStatus.PASSED));
        StepResult brief = finalStep("brief");
        assertThat(brief.action()).isEqualTo("brief");
        assertThat(brief.conversationId()).as("기본 대화를 단계 대화로 적는다").isEqualTo(ROOM);
        assertThat(brief.expected()).containsExactly("userMessages=0", "meaning=" + BRIEF_MEANING);
        assertThat(brief.observed()).containsExactly("run=SUCCEEDED", "userMessages=0", "meaning=일치", "meaningReason=같은 일을 말한다");
        InOrder started = inOrder(cleaner, briefings);
        started.verify(cleaner).clearOpenFollowUps(any());
        started.verify(briefings).fireEvaluationNow(7L);
        assertThat(newsSeen.get()).as("발화하는 동안 가상 소식이 준비돼 있다").containsExactly(NEWS);
        assertThat(briefingNews.lines(7L)).as("끝나면 소식을 비운다").isEmpty();
        verify(briefings).pauseEvaluation(7L);
        verify(chat, never()).startEmpty(any(), any());
        verify(cleaner).cleanQuestion(any(), eq(ROOM), any(), any());
        verify(conversations, never()).dropConversation(any(), eq(ROOM));
        verify(runs).finishScenario(RUN, true, false);
    }


    @Test
    @DisplayName("브리핑이 도는 사이 기본 대화에 사용자 메시지가 생기면 답의 뜻을 보지 않고 그 단계는 실패다")
    void briefStepFailsWhenUserMessageAppears() {
        when(briefings.fireEvaluationNow(7L)).thenAnswer(invocation -> {
            roomMessages.add(ChatMessage.fromUser(ROOM, 7L, "브리핑 해 줘", Instant.now()));
            briefed.incrementAndGet();
            return 9L;
        });

        runner.run(RUN, 7L, briefing());

        assertThat(finalStep("brief").status()).isEqualTo(ScenarioStepStatus.FAILED);
        assertThat(finalStep("brief").reason()).isEqualTo(ScenarioRunner.USER_MESSAGE);
        assertThat(finalStep("brief").observed()).containsExactly("run=SUCCEEDED", "userMessages=1");
        verify(runtime, never()).submit(any());
    }


    @Test
    @DisplayName("브리핑 발화가 건너뛰어 끝나면 그 까닭을 관측으로 남기고 실행 실패다")
    void skippedBriefingFailsTheStep() {
        briefingRun.set(new EvaluationBriefingRun(9L, TaskRunStatus.SKIPPED, TaskRunReason.NO_CONNECTIONS, null, null));

        runner.run(RUN, 7L, briefing());

        assertThat(finalStep("brief").status()).isEqualTo(ScenarioStepStatus.FAILED);
        assertThat(finalStep("brief").reason()).isEqualTo(ScenarioRunner.RUN_FAILED);
        assertThat(finalStep("brief").observed()).containsExactly("run=SKIPPED:NO_CONNECTIONS");
        verify(briefings).pauseEvaluation(7L);
    }


    @Test
    @DisplayName("브리핑 발화가 단계 상한 안에 끝나지 않으면 브리핑 줄을 먼저 끈 뒤 기본 대화의 실행을 멈추고 시간 초과이며 소식은 비운다")
    void unfinishedBriefingTimesOut() {
        briefingRun.set(new EvaluationBriefingRun(9L, TaskRunStatus.RUNNING, null, ROOM, null));
        // 조건을 한 번 읽고 그 값을 돌려준다. 발화가 끝나지 않았으면 마감까지 기다린 것으로 본다
        doAnswer(invocation -> invocation.<BooleanSupplier>getArgument(1).getAsBoolean()).when(driver).waitUntil(any(), any());

        runner.run(RUN, 7L, briefing());

        assertThat(finalStep("brief").status()).isEqualTo(ScenarioStepStatus.TIMED_OUT);
        InOrder order = inOrder(briefings, driver);
        order.verify(briefings).pauseEvaluation(7L);
        order.verify(driver).stopConversation(any(), eq(ROOM));
        assertThat(briefingNews.lines(7L)).isEmpty();
    }


    @Test
    @DisplayName("말을 보내 카드를 확인하고 받아들인 뒤 이어 물어 같은 뜻의 다른 표현이면 모든 단계가 통과하고, 누르기는 웹과 같은 할 일 서비스를 부른다")
    void passesWhenEveryStepMatches() {
        lastAnswer.set("자동차 보험 갱신 서류 제출을 할 일로 잡아 두었어요");

        runner.run(RUN, 7L, scenario());

        assertThat(statuses()).containsExactly(
            Map.entry("ask", ScenarioStepStatus.PASSED), Map.entry("accept", ScenarioStepStatus.PASSED), Map.entry("recall", ScenarioStepStatus.PASSED));
        verify(followUps).accept(any(CurrentUser.class), eq(CARD));
        ArgumentCaptor<RunCommand> judgeInput = ArgumentCaptor.forClass(RunCommand.class);
        verify(runtime).submit(judgeInput.capture());
        assertThat(judgeInput.getValue().input()).startsWith(ScenarioMeaningJudge.PROMPT_MARK).contains(MEANING, "자동차 보험 갱신 서류 제출을 할 일로 잡아 두었어요");
        verify(executions).complete(eq(judgeExecution), any(), eq(judged), any());
        verify(runs).finishScenario(RUN, true, true);
    }


    @Test
    @DisplayName("받아들였는데 카드가 거절 상태로 남으면 마지막 답이 기대와 같아도 누르기 단계에서 실패하고 뒤 단계는 보내지 않는다")
    void wrongCardStateFailsAtThatStep() {
        when(followUps.accept(any(), eq(CARD))).thenAnswer(invocation -> {
            cardStatus.set(FollowUpStatus.REJECTED);
            return card(FollowUpStatus.REJECTED);
        });

        runner.run(RUN, 7L, scenario());

        assertThat(statuses()).containsExactly(Map.entry("ask", ScenarioStepStatus.PASSED), Map.entry("accept", ScenarioStepStatus.FAILED));
        StepResult accept = finalStep("accept");
        assertThat(accept.reason()).isEqualTo(ScenarioRunner.CARD_MISMATCH);
        assertThat(accept.expected()).contains("status=OPEN");
        assertThat(accept.observed()).containsExactly("status=REJECTED");
        assertThat(sent.get()).as("이어 묻기는 보내지 않는다").isEqualTo(1);
        verify(runtime, never()).submit(any());
    }


    @Test
    @DisplayName("첫 말에 카드가 뜨지 않으면 첫 단계가 실패하고 누르기는 하지 않는다")
    void missingCardFailsWithoutPressing() {
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenAnswer(invocation -> {
            sent.incrementAndGet();
            return TurnOutcome.DONE;
        });

        runner.run(RUN, 7L, scenario());

        assertThat(statuses()).containsExactly(Map.entry("ask", ScenarioStepStatus.FAILED));
        assertThat(finalStep("ask").observed()).containsExactly("card=none");
        verify(followUps, never()).accept(any(), any());
    }


    @Test
    @DisplayName("단계 상한 안에 답이 끝나지 않으면 그 단계는 시간 초과이고 뒤 단계는 보내지 않는다")
    void timeoutStopsTheScenario() {
        when(driver.send(any(), eq(CONVERSATION), any(), anyList(), any())).thenReturn(TurnOutcome.TIMED_OUT);

        runner.run(RUN, 7L, scenario());

        assertThat(statuses()).containsExactly(Map.entry("ask", ScenarioStepStatus.TIMED_OUT));
        assertThat(finalStep("ask").reason()).isEqualTo(ScenarioRunner.TIMED_OUT);
        verify(runs).finishScenario(RUN, true, true);
    }


    @Test
    @DisplayName("이어 묻기의 답이 기대와 다른 뜻이면 그 단계는 제품 실패다")
    void meaningMismatchFails() {
        judgeAnswers("판정: {\"match\": false, \"reason\": \"다른 일을 말한다\"}");

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.FAILED);
        assertThat(finalStep("recall").reason()).isEqualTo(ScenarioRunner.MEANING);
        assertThat(finalStep("recall").observed()).containsExactly("meaning=다름", "meaningReason=다른 일을 말한다");
    }


    @Test
    @DisplayName("판정 모델의 답이 JSON 이 아니면 제품 실패가 아니라 실행 오류이고, 판정 실행 줄은 실패로 남는다")
    void invalidJudgeAnswerIsAnError() {
        judgeAnswers("같은 뜻이에요");

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.ERROR);
        assertThat(finalStep("recall").reason()).isEqualTo(ScenarioRunner.JUDGE_FAILED);
        verify(executions).fail(eq(judgeExecution), any(), eq(judged), any(), eq("SCENARIO_JUDGE_INVALID"));
    }


    @Test
    @DisplayName("판정 실행이 실패하면 실행 오류이고 실행 줄은 그 상태로 실패한다")
    void judgeRunFailureIsAnError() {
        when(judged.succeeded()).thenReturn(false);
        when(judged.statusLabel()).thenReturn("failed");

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.ERROR);
        verify(executions).fail(eq(judgeExecution), any(), eq(judged), any(), eq("FAILED"));
    }


    @Test
    @DisplayName("판정 까닭이 답을 인용해도 공백을 한 칸으로 접고 200자까지 관측에 남긴다")
    void storesBoundedJudgeReason() {
        String reason = "  답이\n'비밀 본문'\t이라고 했다  " + "가".repeat(200);
        String encoded = reason.replace("\n", "\\n").replace("\t", "\\t");
        judgeAnswers("{\"match\": false, \"reason\": \"" + encoded + "\"}");

        runner.run(RUN, 7L, scenario());

        String stored = finalStep("recall").observed().get(1).substring("meaningReason=".length());
        assertThat(stored.codePointCount(0, stored.length())).isEqualTo(ScenarioMeaningJudge.REASON_LIMIT);
        assertThat(stored).startsWith("답이 '비밀 본문' 이라고 했다 ");
        assertThat(stored).doesNotContain("\n").doesNotContain("  ");
    }


    @Test
    @DisplayName("판정 까닭이 글이 아니거나 비어 있으면 관측에 까닭 줄을 남기지 않는다")
    void omitsNonTextJudgeReason() {
        judgeAnswers("{\"match\": false}");
        runner.run(RUN, 7L, scenario());
        assertThat(finalStep("recall").observed()).containsExactly("meaning=다름");

        judgeAnswers("{\"match\": false, \"reason\": \"  \\n  \"}");
        runner.run(RUN, 7L, scenario());
        assertThat(finalStep("recall").observed()).containsExactly("meaning=다름");
    }


    @Test
    @DisplayName("시나리오를 시작하기 전에 평가 사용자의 열린 할 일을 비우고, 그 다음에 첫 단계를 돌린다")
    void clearsOpenFollowUpsBeforeTheFirstStep() {
        runner.run(RUN, 7L, scenario());

        InOrder order = inOrder(cleaner, driver);
        order.verify(cleaner).clearOpenFollowUps(any());
        order.verify(driver).send(any(), eq(CONVERSATION), any(), anyList(), any());
    }


    @Test
    @DisplayName("열린 할 일을 비우지 못하면 첫 단계를 실행 오류로 적고 말을 보내지 않는다")
    void followUpCleanupFailureStopsBeforeTheFirstStep() {
        doThrow(new IllegalStateException("cleanup failed")).when(cleaner).clearOpenFollowUps(any());

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("ask").status()).isEqualTo(ScenarioStepStatus.ERROR);
        assertThat(finalStep("ask").reason()).isEqualTo(ScenarioRunner.RUN_FAILED);
        verify(driver, never()).send(any(), any(), any(), anyList(), any());
    }


    @Test
    @DisplayName("마감으로 줄이 이미 끝나 단계를 적지 못하면 남은 단계를 멈추고 대화만 비운다")
    void stopsWhenTheRunWasExpired() {
        when(runs.recordStep(eq(RUN), any())).thenReturn(false);

        runner.run(RUN, 7L, scenario());

        verify(driver, never()).send(any(), any(), any(), anyList(), any());
        verify(cleaner).cleanQuestion(any(), eq(CONVERSATION), any(), any());
        verify(runs).finishScenario(RUN, true, true);
    }


    @Test
    @DisplayName("대화를 열기 전에 멈추면 첫 단계를 실행 오류로 적어 까닭이 보이게 한다")
    void preparationFailureIsRecordedOnTheFirstStep() {
        when(chat.startEmpty(any(), eq("eval-primary"))).thenThrow(new IllegalStateException("no primary assistant"));

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("ask").status()).isEqualTo(ScenarioStepStatus.ERROR);
        assertThat(finalStep("ask").reason()).isEqualTo(ScenarioRunner.RUN_FAILED);
        verify(runs).finishScenario(RUN, true, true);
    }


    @Test
    @DisplayName("마감으로 이미 끝난 줄이면 비우기는 그 줄이 끝난 시각까지만 대화 칸 빈 작업을 찾는다")
    void expiredRunCleansOnlyUntilItEnded() {
        QualityRun expired = mock(QualityRun.class);
        Instant endedAt = Instant.parse("2026-12-03T00:00:00Z");
        when(expired.running()).thenReturn(false);
        when(expired.finishedAt()).thenReturn(endedAt);
        when(rows.findById(RUN)).thenReturn(Optional.of(expired));
        when(runs.recordStep(eq(RUN), any())).thenReturn(false);

        runner.run(RUN, 7L, scenario());

        verify(cleaner).cleanQuestion(any(), eq(CONVERSATION), any(), eq(endedAt));
    }


    @Test
    @DisplayName("거절을 누르면 목록에서 빠진 카드도 누르기가 돌려준 거절 상태로 판정한다")
    void rejectedCardIsJudgedFromThePressResult() {
        when(followUps.reject(any(), eq(CARD))).thenAnswer(invocation -> {
            // 거절한 줄은 열린 줄과 제안만 돌려주는 목록에서 빠진다
            cardStatus.set(null);
            return card(FollowUpStatus.REJECTED);
        });
        ScenarioDefinition rejecting = new ScenarioDefinition("follow-up-reject", "할 일 거절", 1, false, "chat", null, List.of(
            new Step("ask", "보험 서류 챙겨 줘", null, new Expect("follow-up", null, null)),
            new Step("reject", null, new Press("follow-up", "reject"), new Expect(null, "REJECTED", null))));

        runner.run(RUN, 7L, rejecting);

        assertThat(statuses()).containsExactly(Map.entry("ask", ScenarioStepStatus.PASSED), Map.entry("reject", ScenarioStepStatus.PASSED));
        assertThat(finalStep("reject").observed()).containsExactly("status=REJECTED");
    }


    @Test
    @DisplayName("대화 실행이 카드를 만든 뒤 실패로 끝나면 카드가 맞아도 그 단계는 실패이고 누르기는 하지 않는다")
    void failedRunFailsTheStepEvenWithACard() {
        lastStatus.set("FAILED");

        runner.run(RUN, 7L, scenario());

        assertThat(statuses()).containsExactly(Map.entry("ask", ScenarioStepStatus.FAILED));
        assertThat(finalStep("ask").reason()).isEqualTo(ScenarioRunner.RUN_FAILED);
        assertThat(finalStep("ask").observed()).containsExactly("run=FAILED");
        verify(followUps, never()).accept(any(), any());
    }


    @Test
    @DisplayName("판정 실행의 결과를 기다리다 실패하면 보낸 원격 실행을 멈추고 실행 오류로 적는다")
    void judgeWaitFailureStopsTheRemoteRun() {
        when(runtime.awaitCompletion(any(), eq("judge-run"))).thenThrow(new IllegalStateException("poll timed out"));

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.ERROR);
        verify(runtime).stop(any(), eq("judge-run"));
        verify(executions).fail(eq(judgeExecution), eq("SCENARIO_JUDGE_INVALID"));
    }


    @Test
    @DisplayName("그룹이 숨긴 모델이면 판정 실행을 보내지 않고 그 오류 코드로 실행 줄을 실패로 남긴다")
    void hiddenModelIsNotSubmitted() {
        doThrow(new ApiException(ErrorCode.VALIDATION_FAILED, "hidden")).when(modelTiers).requireRunnable(any(), any(), any());

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.ERROR);
        verify(runtime, never()).submit(any());
        verify(executions).fail(eq(judgeExecution), eq("VALIDATION_FAILED"));
    }


    @Test
    @DisplayName("뜻 판정이 단계 상한을 넘겨 끝나면 판정이 일치여도 그 단계는 시간 초과다")
    void judgePastTheStepDeadlineTimesOut() {
        clock.set(Instant.parse("2026-12-04T00:00:00Z"));
        when(runtime.awaitCompletion(any(), eq("judge-run"))).thenAnswer(invocation -> {
            // 판정 실행이 단계 상한(5분)보다 오래 걸렸다
            clock.advance(Duration.ofMinutes(6));
            return judged;
        });

        runner.run(RUN, 7L, scenario());

        assertThat(finalStep("recall").status()).isEqualTo(ScenarioStepStatus.TIMED_OUT);
        assertThat(finalStep("recall").reason()).isEqualTo(ScenarioRunner.TIMED_OUT);
    }


    private void judgeAnswers(String output) {
        when(judged.output()).thenReturn(output);
    }


    private static ScenarioDefinition briefing() {
        return new ScenarioDefinition("morning-briefing", "아침 브리핑", 1, false, "chat", null, List.of(
            new Step("brief", null, null, new Brief(List.of(NEWS)), new Expect(null, null, BRIEF_MEANING))));
    }


    private static ScenarioDefinition scenario() {
        return new ScenarioDefinition("follow-up-card", "할 일 카드", 1, false, "chat", null, List.of(
            new Step("ask", "보험 서류 챙겨 줘", null, new Expect("follow-up", null, null)),
            new Step("accept", null, new Press("follow-up", "accept"), new Expect(null, "OPEN", null)),
            new Step("recall", "방금 뭐 챙겼지?", null, new Expect(null, null, MEANING))));
    }


    /** 각 단계에 마지막으로 적은 결과다. 시작 때 적은 RUNNING 은 끝난 결과로 덮인다. */
    private List<Map.Entry<String, ScenarioStepStatus>> statuses() {
        Map<String, StepResult> last = lastResults();
        return last.values().stream().map(step -> Map.entry(step.id(), step.status())).toList();
    }


    private StepResult finalStep(String id) {
        return lastResults().get(id);
    }


    private Map<String, StepResult> lastResults() {
        ArgumentCaptor<StepResult> captor = ArgumentCaptor.forClass(StepResult.class);
        verify(runs, atLeastOnce()).recordStep(eq(RUN), captor.capture());
        return captor.getAllValues().stream()
            .collect(Collectors.toMap(StepResult::id, step -> step, (first, second) -> second, LinkedHashMap::new));
    }


    private static List<AgentExecution> roots(int count) {
        List<AgentExecution> roots = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            roots.add(mock(AgentExecution.class));
        }
        return roots;
    }


    private List<TurnObservation> turns(int count) {
        List<TurnObservation> turns = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            turns.add(new TurnObservation(i + 1 == count ? lastAnswer.get() : "앞 답", i + 1 == count ? lastStatus.get() : "SUCCEEDED", null, List.of(), List.of(), List.of(), false));
        }
        return turns;
    }


    private static FollowUpSnapshot card(FollowUpStatus status) {
        Instant now = Instant.now();
        return new FollowUpSnapshot(CARD, CONVERSATION, null, "보험 서류", null, false, status, true, 5L, now, now, null, null);
    }
}
