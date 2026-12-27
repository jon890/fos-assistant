package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.connector.payment.application.PaymentStartupSweep;
import com.bifos.assistant.connector.payment.presentation.PaymentResumeController;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.DeployIntakeTestSupport;
import com.bifos.assistant.deploy.application.dto.IntakeStatus.State;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks.CardOutcome;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentHandoffReminders;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.PaymentTodos;
import com.bifos.assistant.connector.payment.application.PaymentWaitLimits;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 넘기기의 다시 알림과 결제 할 일로 내리기(스펙 REQ7), 할 일의 "지금 하기" 와 할 일 닫기(스펙 REQ8)를 고정 시계로 돌려 본다. 일정은 끄고 시각을 넘겨 직접
 * 부른다. 화면 판단은 대역이고 결제는 대역 실행기에만 보낸다.
 */
class PaymentRemindersTest extends ProductOfferTestBase {

    private static final String AUTH_DEFERRED = "결제 결과를 확인하지 않고 할 일로 옮겼어요. 할 일의 \"지금 하기\" 로 주문 내역부터 확인해요.";

    @Autowired
    DailyQuotaService quotas;
    @Autowired
    HermesRunsClient hermesRuns;

    @Autowired
    PaymentFlows flows;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    PaymentHandoffReminders reminders;
    @Autowired
    PaymentWaitLimits waitLimits;
    @Autowired
    PaymentTodos todos;
    @Autowired
    FollowUpService followUps;
    @Autowired
    NotificationRepository notifications;
    @Autowired
    PaymentStartupSweep sweep;
    @Autowired
    DeployIntake intake;
    @Autowired
    UserBrowserRepository browserRows;
    @Autowired
    DelegatedTaskCards taskCards;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE)).when(paymentScreens).judge(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("하루 한도를 다 쓴 뒤에도 결제를 보낸 뒤의 내역 확인과 결제 할 일의 지금 하기는 새 요청으로 거절되지 않고 비서가 이어 간다")
    void paymentContinuesAfterSharedQuotaRunsOut() throws Exception {
        doCallRealMethod().when(continuations).request(any(), any());
        ConnectorAction waiting = authenticationHanded();
        background.awaitIdle(Duration.ofSeconds(20));
        quotas.changeLimit(user.id(), 0L);
        int before = stub().received().size();

        continuations.wrapUp(waiting.paymentRootId());
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        todos.resume(user.id(), paymentTodo().publicId());
        background.awaitIdle(Duration.ofSeconds(20));

        PaymentFlow lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(stub().received().subList(before, stub().received().size())).as("주문 내역을 읽을 비서의 실행")
            .anySatisfy(command -> assertThat(command.input()).contains(lookup.lookup().lookupId().toString()));
        assertThat(runs.findAll().stream().filter(run -> run.userId().equals(user.id())))
            .noneMatch(run -> ErrorCode.SHARED_QUOTA_EXHAUSTED.name().equals(run.errorCode()));
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermesRuns;
    }


    @Test
    @DisplayName("열지 않은 주문서 넘기기는 3분, 10분, 25분에 한 번씩만 다시 알리고 30분에 결제 할 일로 내린다")
    void remindsThenDefersOrderSheet() {
        ConnectorAction sheet = openSheet("TAB7");
        long before = handoffNotices(sheet);

        reminders.remind(now.plus(Duration.ofMinutes(2)));
        assertThat(handoffNotices(sheet)).as("3분 전에는 알리지 않는다").isEqualTo(before);

        reminders.remind(now.plus(Duration.ofMinutes(3)));
        reminders.remind(now.plus(Duration.ofMinutes(4)));
        assertThat(handoffNotices(sheet)).as("3분 알림은 한 번이다").isEqualTo(before + 1);

        reminders.remind(now.plus(Duration.ofMinutes(26)));
        assertThat(handoffNotices(sheet)).as("일정이 늦게 돌아도 밀린 알림을 한 번만 낸다").isEqualTo(before + 2);
        assertThat(root(sheet).paymentReminded()).isEqualTo(3);
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.HANDED);

        reminders.remind(now.plus(Duration.ofMinutes(30)));

        PaymentFlow flow = flowOf(sheet);
        assertThat(flow.phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(flow.followUpId()).isNotNull();
        assertThat(reload(sheet).handoff().outcome()).isEqualTo(HandoffOutcome.DEFERRED);
        assertThat(root(sheet).paymentClockFrom()).as("내리면 시계를 멈춘다").isNull();
        FollowUpSnapshot todo = paymentTodo();
        assertThat(todo.title()).endsWith("결제 마치기");
        assertThat(todo.status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(todo.dueAt()).as("기한 없이 만든다").isNull();
        assertThat(todo.paymentResumable()).isTrue();
        assertThat(flows.cardOutcomes(List.of(sheet.paymentRootId()))).containsEntry(sheet.paymentRootId(), CardOutcome.DEFERRED);
        assertThat(conversationNotices()).as("주문서는 열지 않은 채 30분이 지나 결제가 안 됐다").anyMatch(text -> text.startsWith("결제를 마치지 못해 할 일로 옮겼어요."));
    }


    @Test
    @DisplayName("맡긴 일 없이 비서가 대화에서 직접 넘긴 결제를 할 일로 내려도 그 답의 카드가 사라지지 않고 나중에 하기로 한 상태로 한 장 남는다")
    void directPaymentCardStaysDeferred() {
        ConnectorAction sheet = openSheet("TAB7");
        assertThat(flowOf(sheet).scope().subtaskId()).as("맡긴 일이 아니라 대화에서 직접 하던 결제다").isNull();
        assertThat(taskCards.cards(user, conversationId()).cards()).singleElement()
            .satisfies(card -> {
                assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
                assertThat(card.handoffIds()).containsExactly(sheet.publicId());
            });

        reminders.remind(now.plus(Duration.ofMinutes(30)));

        assertThat(taskCards.cards(user, conversationId()).cards()).singleElement()
            .satisfies(card -> {
                assertThat(card.state()).isEqualTo(TaskCardState.DEFERRED);
                assertThat(card.answerExecutionId()).as("그 결제를 띄운 답 아래에 남는다").isEqualTo(origin());
                assertThat(card.handoffIds()).as("닫힌 넘기기의 단추는 남기지 않는다").isEmpty();
            });
    }


    @Test
    @DisplayName("화면을 연 직후 접어 판단이 도는 동안 일정이 돌면 시계를 멈추지 않고 그 차례만 건너뛰어, 판단이 넘긴 상태로 돌린 뒤 다시 알린다")
    void reminderSkipsWhileChecking() {
        ConnectorAction sheet = openSheet("TAB7");
        long before = handoffNotices(sheet);
        force(sheet, flowOf(sheet).withPhase(PaymentPhase.CHECKING), now);

        reminders.remind(now.plus(Duration.ofMinutes(3)));
        assertThat(root(sheet).paymentClockFrom()).as("판단 중에는 시계를 그대로 둔다").isEqualTo(now);
        assertThat(handoffNotices(sheet)).isEqualTo(before);

        force(sheet, flowOf(sheet).withPhase(PaymentPhase.HANDED), null);
        reminders.remind(now.plus(Duration.ofMinutes(4)));
        assertThat(handoffNotices(sheet)).as("판단이 넘긴 상태로 돌린 뒤 밀린 알림을 낸다").isEqualTo(before + 1);
    }


    @Test
    @DisplayName("넘긴 화면을 펼치면 시계가 멈춰 다시 알리거나 내리지 않고, 접으면 그때부터 다시 센다")
    void openingStopsClockAndFoldingRestartsIt() {
        ConnectorAction sheet = openSheet("TAB7");

        clock.set(now.plus(Duration.ofMinutes(1)));
        flows.view(user.id(), conversationId(), sheet.publicId(), true);
        assertThat(root(sheet).paymentClockFrom()).isNull();
        assertThat(flowOf(sheet).opened()).isTrue();
        assertThat(flowOf(sheet).phase()).as("결제 중 화면이라 다시 넘김 상태다").isEqualTo(PaymentPhase.HANDED);

        reminders.remind(now.plus(Duration.ofMinutes(40)));
        assertThat(flowOf(sheet).phase()).as("펼친 동안은 내리지 않는다").isEqualTo(PaymentPhase.HANDED);

        Instant folded = now.plus(Duration.ofMinutes(41));
        clock.set(folded);
        flows.view(user.id(), conversationId(), sheet.publicId(), false);
        assertThat(root(sheet).paymentClockFrom()).isEqualTo(folded);

        reminders.remind(folded.plus(Duration.ofMinutes(29)));
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.HANDED);
        reminders.remind(folded.plus(Duration.ofMinutes(30)));
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.DEFERRED);
    }


    @Test
    @DisplayName("인증 넘기기는 30분이 지나도 다시 알림 일정이 내리지 않고, 한 번도 열지 않은 채 승인이 만료되면 결과 모름 대신 결제 할 일로 내린다")
    void neverOpenedAuthenticationDefersOnExpiry() throws Exception {
        ConnectorAction waiting = authenticationHanded();

        reminders.remind(now.plus(Duration.ofMinutes(30)));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);

        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(31)))).isPositive();

        ConnectorAction ended = reload(waiting);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(ended.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(ended.acknowledgedAt()).as("확인 필요로 세지 않는다").isNotNull();
        assertThat(ended.handoff().outcome()).isEqualTo(HandoffOutcome.DEFERRED);
        assertThat(paymentTodo().paymentResumable()).isTrue();
        assertThat(conversationNotices()).as("화면을 열지 않고도 결제가 끝났을 수 있어 결과를 단정하지 않는다").contains(AUTH_DEFERRED)
            .noneMatch(text -> text.contains("마치지 못해"));
    }


    @Test
    @DisplayName("결제 인증 중 남긴 탭의 브라우저가 꺼지면 수명이 남아도 한 번도 열지 않은 인증 넘기기를 결제 할 일로 내린다")
    void browserOffDefersNeverOpenedAuthentication() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        Instant started = now.minusSeconds(60);
        var browser = UserBrowser.create(user.id(), UserBrowserService.profileKey(user.id()), started);
        browser.beginStart(started);
        browser.markRunning("container-" + user.id(), started);
        browserRows.saveAndFlush(browser);

        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(1)))).as("브라우저가 켜져 있고 수명이 남았으면 그대로 둔다").isZero();
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);

        // 브라우저가 꺼져 그 사용자의 켜진 브라우저가 없다
        jdbc.update("DELETE FROM user_browser WHERE user_id = ?", user.id());
        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(1)))).isPositive();

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.DEFERRED);
        assertThat(paymentTodo().paymentResumable()).isTrue();
        assertThat(conversationNotices()).contains(AUTH_DEFERRED);
    }


    @Test
    @DisplayName("한 번이라도 연 인증 넘기기는 승인이 만료되면 지금처럼 결과 모름으로 닫는다")
    void openedAuthenticationStaysUnknownOnExpiry() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).opened()).isTrue();

        resumes.endStale(now.plus(Duration.ofMinutes(31)));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(flowOf(waiting).followUpId()).isNull();
    }


    @Test
    @DisplayName("인증 묶음의 지금 하기는 같은 승인으로 다시 누르지 않고 결제와 주문 내역 읽기부터 하며, 내역에 없으면 새 승인 카드로 간다")
    void resumeAuthenticationReadsOrdersFirstThenReapproves() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        int paidBefore = executeApprovedCalls();

        todos.resume(user.id(), paymentTodo().publicId());

        PaymentFlow lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().entry()).isEqualTo(PaymentEntry.RESUME);
        assertThat(lookup.lookup().sources()).contains(PaymentOrderReport.Source.PAYMENTS, PaymentOrderReport.Source.ORDERS);
        assertThat(lookup.resumed()).isTrue();
        assertThat(paymentTodo().paymentResumable()).as("다시 시작한 동안은 지금 하기를 보이지 않는다").isFalse();

        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), PaymentReports.read(true, List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(executeApprovedCalls()).as("결제 단추를 다시 누르지 않는다").isEqualTo(paidBefore);
        assertThat(paymentTodo().status()).as("할 일은 결제가 끝날 때까지 남는다").isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("지금 하기로 읽은 내역에 그 주문이 있으면 묶음을 완료로 닫고 결제 할 일도 끝낸다")
    void resumeClosesTodoWhenOrderFound() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        todos.resume(user.id(), paymentTodo().publicId());

        judgeOrdersAs("FOUND");
        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(),
            PaymentReports.read(true, List.of(paidLine(now))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(jdbc.queryForObject("select status from follow_up where payment_action_id = ?", String.class, waiting.paymentRootId()))
            .isEqualTo(FollowUpStatus.DONE.name());
        assertThat(flows.cardOutcomes(List.of(waiting.paymentRootId()))).containsEntry(waiting.paymentRootId(), CardOutcome.SUCCEEDED);
    }


    @Test
    @DisplayName("지금 하기로 읽은 내역을 확실히 읽지 못하면 새 승인 카드를 띄우지 않고 할 일로 돌려 둔다")
    void resumeRedefersWhenOrdersUnclear() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        todos.resume(user.id(), paymentTodo().publicId());

        String reply = flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(),
            PaymentReports.read(false, List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(reply).contains("새 승인 카드를 띄우지 말고");
        assertThat(paymentTodo().status()).isEqualTo(FollowUpStatus.OPEN);
        assertThat(paymentTodo().paymentResumable()).isTrue();
    }


    @Test
    @DisplayName("지금 하기를 두 번 누르면 두 번째는 상태 충돌이고 내역 읽기를 다시 시작하지 않는다")
    void secondResumeConflicts() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        UUID todo = paymentTodo().publicId();
        todos.resume(user.id(), todo);
        UUID lookupId = flowOf(waiting).lookup().lookupId();

        assertThatThrownBy(() -> todos.resume(user.id(), todo)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FOLLOW_UP_STATE_CONFLICT));
        assertThat(flowOf(waiting).lookup().lookupId()).isEqualTo(lookupId);
    }


    @Test
    @DisplayName("배포가 끊길 일이 없다고 답한 뒤 누른 지금 하기는 서비스 업데이트 중으로 거절하고 묶음은 할 일로 남긴다")
    void resumeDuringDeployIsServiceUpdating() {
        ConnectorAction sheet = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        DeployIntakeTestSupport.settleLeftoverWork(jdbc);
        Long pauseId = intake.pause(false).pauseId();
        try {
            assertThat(intake.status(pauseId).state()).isEqualTo(State.DRAINED);

            assertThatThrownBy(() -> todos.resume(user.id(), paymentTodo().publicId())).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SERVICE_UPDATING));
            assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.DEFERRED);
            assertThat(paymentTodo().paymentResumable()).isTrue();
        } finally {
            intake.release(pauseId);
        }
    }


    @Test
    @DisplayName("지금 하기 HTTP 경로는 할 일로 내린 결제면 204 로 주문 내역 읽기를 시작하고, 다시 누르면 409, 없는 할 일이면 404 다")
    void resumePaymentOverHttp() throws Exception {
        ConnectorAction sheet = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PaymentResumeController(todos, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
        String path = "/api/v1/follow-ups/{id}/resume-payment";
        UUID todo = paymentTodo().publicId();

        mvc.perform(MockMvcRequestBuilders.post(path, todo)).andExpect(status().isNoContent());
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flowOf(sheet).lookup().entry()).isEqualTo(PaymentEntry.RESUME);

        mvc.perform(MockMvcRequestBuilders.post(path, todo)).andExpect(status().isConflict());
        mvc.perform(MockMvcRequestBuilders.post(path, UUID.randomUUID())).andExpect(status().isNotFound());
    }


    @Test
    @DisplayName("할 일 닫힘 처리를 놓쳐 묶음이 할 일로 남았으면 시간 제한 일정이 할 일을 다시 보고 끝냄은 할 일 완료로, 그만둠은 그만둠으로 끝낸다")
    void waitLimitSettlesMissedTodoClose() {
        ConnectorAction done = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        ConnectorAction dropped = openSheet("TAB8");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        assertThat(root(done).paymentWaitSince()).as("할 일로 내린 시각을 적어 일정이 다시 보게 한다").isEqualTo(now.plus(Duration.ofMinutes(30)));

        // 닫힘 사건을 내지 않고 할 일 줄만 닫는다. 커밋 뒤 처리 전에 서버가 내려간 것과 같다
        closeTodoSilently(done, FollowUpStatus.DONE);
        closeTodoSilently(dropped, FollowUpStatus.DROPPED);
        assertThat(flowOf(done).phase()).isEqualTo(PaymentPhase.DEFERRED);
        int paidBefore = executeApprovedCalls();

        waitLimits.closeOverdue(now.plus(Duration.ofMinutes(41)));

        assertThat(flowOf(done).phase()).isEqualTo(PaymentPhase.TODO_DONE);
        assertThat(flowOf(done).followUpId()).isNull();
        assertThat(root(done).paymentWaitSince()).as("끝난 묶음은 다시 고르지 않는다").isNull();
        assertThat(flowOf(dropped).phase()).isEqualTo(PaymentPhase.STOPPED);
        assertThat(flows.cardOutcomes(List.of(done.paymentRootId()))).containsEntry(done.paymentRootId(), CardOutcome.SUCCEEDED);
        assertThat(executeApprovedCalls()).as("결제를 실행하지 않는다").isEqualTo(paidBefore);
        assertThat(wakes(done)).as("끝낸 묶음은 커밋 뒤 하위 작업을 한 번 깨운다").isEqualTo(1);
        assertThat(wakes(dropped)).isEqualTo(1);
    }


    @Test
    @DisplayName("다시 알림 일정이 사용자 잠금을 기다리는 동안 사람이 화면을 열어 시계를 멈추고 커밋하면, 일정은 잠근 뒤의 최신 상태를 읽어 할 일로 내리지 않는다")
    void reminderReadsClockStoppedWhileWaitingForUserLock() {
        ConnectorAction sheet = openSheet("TAB7");
        Long rootId = reload(sheet).paymentRootId();
        TransactionTemplate separate = new TransactionTemplate(manager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        AtomicBoolean opened = new AtomicBoolean();
        // 일정이 사용자 줄을 잠그기 직전에 다른 요청이 화면을 열어 확인을 시작하고 시계를 멈춘 뒤 커밋한 상황이다
        doAnswer(invocation -> {
            if (opened.compareAndSet(false, true)) {
                separate.executeWithoutResult(status -> {
                    ConnectorAction first = actions.findById(rootId).orElseThrow();
                    codec.seal(first, codec.open(first).orElseThrow().withPhase(PaymentPhase.CHECKING), now.plus(Duration.ofMinutes(29)));
                    actions.saveAndFlush(first);
                    jdbc.update("UPDATE connector_action SET payment_clock_from = NULL WHERE id = ?", rootId);
                });
            }
            // 저장소 스파이는 인터페이스라 실제 메서드를 부르지 못한다. 잠금은 이 테스트가 보는 것이 아니라 같은 줄을 읽어 돌려준다
            return users.findById(user.id());
        }).when(users).findByIdForUpdate(user.id());

        reminders.remind(now.plus(Duration.ofMinutes(30)));

        assertThat(opened).as("경합 지점을 지났다").isTrue();
        assertThat(flowOf(sheet).phase()).as("연 화면의 확인 상태를 옛 상태로 덮어 내리지 않는다").isEqualTo(PaymentPhase.CHECKING);
        assertThat(reload(sheet).handoff().outcome()).isNotEqualTo(HandoffOutcome.DEFERRED);
    }


    @Test
    @DisplayName("할 일이 열려 있으면 시간 제한 일정은 묶음을 할 일로 두고 다음 점검 시각만 옮기며, 할 일 줄이 지워졌으면 결과 모름으로 닫는다")
    void waitLimitKeepsOpenTodoAndClosesMissingTodo() {
        ConnectorAction sheet = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        Instant checked = now.plus(Duration.ofMinutes(41));

        waitLimits.closeOverdue(checked);
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(root(sheet).paymentWaitSince()).isEqualTo(checked);
        assertThat(paymentTodo().paymentResumable()).isTrue();

        jdbc.update("DELETE FROM follow_up WHERE id = ?", flowOf(sheet).followUpId());
        waitLimits.closeOverdue(checked.plus(Duration.ofMinutes(11)));
        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("서버가 다시 뜨면 기동 정리가 할 일 닫힘을 놓친 묶음을 끝내고 하위 작업을 깨우며, 열린 할 일의 묶음은 그대로 두고 깨우지 않는다")
    void startupSweepSettlesMissedTodoClose() {
        ConnectorAction done = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        ConnectorAction open = openSheet("TAB8");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        closeTodoSilently(done, FollowUpStatus.DONE);

        sweep.sweep();

        assertThat(flowOf(done).phase()).isEqualTo(PaymentPhase.TODO_DONE);
        assertThat(flowOf(open).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(wakes(done)).as("끝낸 묶음은 커밋 뒤 하위 작업을 한 번 깨운다").isEqualTo(1);
        assertThat(wakes(open)).as("그대로 둔 묶음은 깨우지 않는다").isZero();
    }


    @Test
    @DisplayName("서버가 다시 뜰 때 할 일 줄이 지워진 묶음은 기동 정리가 결제를 실행하지 않고 결과 모름으로 닫는다")
    void startupSweepClosesMissingTodoAsUnknown() {
        ConnectorAction sheet = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        jdbc.update("DELETE FROM follow_up WHERE id = ?", flowOf(sheet).followUpId());
        int paidBefore = executeApprovedCalls();

        sweep.sweep();

        assertThat(flowOf(sheet).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(root(sheet).paymentWaitSince()).as("끝난 묶음은 다시 고르지 않는다").isNull();
        assertThat(executeApprovedCalls()).as("결제를 실행하지 않는다").isEqualTo(paidBefore);
        assertThat(wakes(sheet)).as("닫은 묶음은 커밋 뒤 하위 작업을 한 번 깨운다").isEqualTo(1);
    }


    @Test
    @DisplayName("남의 할 일이나 결제 할 일이 아닌 할 일의 지금 하기는 없는 할 일이다")
    void resumeOfUnknownTodoIsNotFound() {
        assertThatThrownBy(() -> todos.resume(user.id(), UUID.randomUUID())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FOLLOW_UP_NOT_FOUND));
    }


    @Test
    @DisplayName("다시 시작한 묶음이 비서를 기다리다 시간 제한이 지나면 결과 모름 대신 할 일로 돌려 둔다")
    void waitLimitRedefersResumedBundle() throws Exception {
        ConnectorAction waiting = authenticationHanded();
        resumes.endStale(now.plus(Duration.ofMinutes(31)));
        clock.set(now.plus(Duration.ofMinutes(40)));
        todos.resume(user.id(), paymentTodo().publicId());

        waitLimits.closeOverdue(now.plus(Duration.ofMinutes(51)));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(paymentTodo().status()).isEqualTo(FollowUpStatus.OPEN);
    }


    @Test
    @DisplayName("할 일로 내린 결제의 할 일을 끝냄으로 닫으면 묶음을 할 일 완료로, 그만둠으로 닫으면 그만둠으로 끝낸다")
    void closingTodoEndsBundle() {
        ConnectorAction done = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        followUps.done(user, paymentTodo().publicId());
        assertThat(flowOf(done).phase()).isEqualTo(PaymentPhase.TODO_DONE);
        assertThat(flowOf(done).followUpId()).isNull();
        assertThat(flows.cardOutcomes(List.of(done.paymentRootId()))).containsEntry(done.paymentRootId(), CardOutcome.SUCCEEDED);

        ConnectorAction dropped = openSheet("TAB8");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        followUps.drop(user, paymentTodoOf(dropped).publicId());
        assertThat(flowOf(dropped).phase()).isEqualTo(PaymentPhase.STOPPED);
        assertThat(flows.cardOutcomes(List.of(dropped.paymentRootId()))).containsEntry(dropped.paymentRootId(), CardOutcome.STOPPED);
    }


    @Test
    @DisplayName("같은 이름의 결제 할 일이 열려 있으면 새 할 일 제목 끝에 번호를 더한다")
    void numbersSameTitle() {
        ConnectorAction first = openSheet("TAB7");
        reminders.remind(now.plus(Duration.ofMinutes(30)));
        ConnectorAction second = openSheet("TAB8");
        reminders.remind(now.plus(Duration.ofMinutes(30)));

        assertThat(paymentTodoOf(second).title()).isEqualTo(paymentTodoOf(first).title() + " (2)");
    }


    private void closeTodoSilently(ConnectorAction row, FollowUpStatus status) {
        jdbc.update("UPDATE follow_up SET status = ?, open_marker = NULL WHERE id = ?", status.name(), flowOf(row).followUpId());
    }


    private void force(ConnectorAction row, PaymentFlow flow, Instant since) {
        tx().executeWithoutResult(status -> {
            ConnectorAction first = actions.findById(reload(row).paymentRootId()).orElseThrow();
            codec.seal(first, flow, since);
            actions.saveAndFlush(first);
        });
    }


    private List<String> conversationNotices() {
        return messages.findByConversationIdOrderByIdAsc(conversationId()).stream().map(ChatMessage::content).toList();
    }


    private ConnectorAction openSheet(String tab) {
        var opened = paymentHandoffs.open(user.id(), origin(), tab, PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 18900L));
        assertThat(opened.opened()).isTrue();
        ConnectorAction handoff = actions.findAll().stream().filter(row -> row.handoff() != null && tab.equals(row.handoff().tab()))
            .reduce((a, b) -> b).orElseThrow();
        assertThat(flowOf(handoff).phase()).isEqualTo(PaymentPhase.HANDED);
        assertThat(root(handoff).paymentClockFrom()).as("넘길 때 시계를 시작한다").isEqualTo(now);
        return handoff;
    }


    /** 결제 승인 뒤 본인 확인을 요구받아 인증 넘기기 묶음이 생긴 상태로 만든다. */
    private ConnectorAction authenticationHanded() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(waiting.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        return waiting;
    }


    private Long origin() {
        return jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
    }


    private FollowUpSnapshot paymentTodo() {
        List<FollowUpSnapshot> found = followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private FollowUpSnapshot paymentTodoOf(ConnectorAction row) {
        Long todoId = flowOf(row).followUpId();
        String publicId = jdbc.queryForObject("select title from follow_up where id = ?", String.class, todoId);
        return followUps.list(user).stream().filter(snapshot -> snapshot.title().equals(publicId)).findFirst().orElseThrow();
    }


    private long handoffNotices(ConnectorAction handoff) {
        return notifications.findByUserIdOrderByCreatedAtDescIdDesc(user.id(), PageRequest.of(0, 200)).stream()
            .filter(row -> row.kind() == NotificationKind.HANDOFF_REQUESTED && handoff.publicId().equals(row.sourcePublicId()))
            .count();
    }


    /** 결제 할 일이 닫혀 끝난 묶음의 하위 작업 깨우기를 부른 횟수다. {@code wake} 는 패키지 안에서만 보여 호출 기록으로 센다. */
    private long wakes(ConnectorAction row) {
        Long rootId = reload(row).paymentRootId();
        return mockingDetails(continuations).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals("wake") && rootId.equals(call.getArgument(0)))
            .count();
    }


    private int executeApprovedCalls() {
        return (int)mockingDetails(hermes).getInvocations().stream().filter(call -> call.getMethod().getName().equals("executeApproved")).count();
    }


    private static PaymentOrderReport.Line paidLine(Instant at) {
        return new PaymentOrderReport.Line("1234567", 15900L, 2, at, null, PaymentOrderReport.Source.PAYMENTS, "결제완료");
    }


    private ConnectorAction root(ConnectorAction row) {
        return actions.findById(reload(row).paymentRootId()).orElseThrow();
    }


    private PaymentFlow flowOf(ConnectorAction row) {
        return codec.open(root(row)).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction action) {
        return actions.findByPublicId(action.publicId()).orElseThrow();
    }
}
