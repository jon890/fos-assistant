package com.bifos.assistant.connector.approval.application;

import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import org.springframework.test.util.AopTestUtils;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.work.application.WorkResultSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.chat.nextturn.application.dto.SubtaskDelegationSettled;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.PayloadApplicationEvent;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentHandoffReminders;
import com.bifos.assistant.connector.payment.application.PaymentStartupSweep;
import com.bifos.assistant.connector.payment.application.PaymentTodos;
import com.bifos.assistant.connector.payment.application.PaymentWaitLimits;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.testsupport.PendingQueueFixtures;

/** 결제 할 일의 "지금 하기" 로 이어 간 실행이 실패했을 때 결제가 할 일로 돌아오고 다시 이어 갈 수 있는지 본다. */
class ReturnedPaymentTodoTest extends FinancialConnectorTestBase {
    private static final String LISTING = """
        {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,"options":[]}]}
        """;
    private static final String CARD = "가족카드 •••• 1234";
    private static final AskContent ORDER_QUESTION = AskContent.of(List.of(new AskContent.Question("주문 확인", "내역의 주문이 이번 주문이 맞나요?", "비슷한 주문이 하나 보여요", false,
        List.of(new AskContent.Option("이번 주문이에요", null, null, true), new AskContent.Option("다른 주문이에요", null, null, false)), "상품이 같아요")));
    private static final String AGAIN = "할 일의 \"지금 하기\" 를 누르면 주문 내역부터 다시 확인해요.";

    @Autowired
    WorkResultSource workResults;

    @Autowired
    DelegatedSubtaskRepository summaryRows;

    @Autowired
    ProductOffers offers;
    @Autowired
    PurchaseCandidates candidates;
    @Autowired
    PurchasePreparationGrants grants;
    @Autowired
    PurchaseSubmissions submissions;
    @Autowired
    SessionOwnerResolver owners;
    @Autowired
    SubtaskWaits waits;
    @Autowired
    SubtaskScheduler scheduler;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentTodos todos;
    @Autowired
    WorkStates workStates;
    @Autowired
    WorkViews views;
    @Autowired
    PaymentFlows flows;
    @Autowired
    AgentExecutionRepository executions;
    @Autowired
    PaymentWaitLimits limits;
    @Autowired
    PaymentStartupSweep sweep;
    @Autowired
    PaymentHandoffReminders reminders;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    FollowUpService followUps;
    @Autowired
    FollowUpAgentRequests todoRequests;
    @Autowired
    FollowUpStarts starts;
    @Autowired
    FollowUpProgress progress;
    @Autowired
    RoomConversations rooms;
    @Autowired
    PendingMessageStore pendingRows;
    @Autowired
    TrackingBackgroundTasks background;
    @Autowired
    ControlPlaneApprovals screenApprovals;
    @Autowired
    ConnectorHandoffs handoffCards;
    @Autowired
    ConnectorActionService publicApproval;
    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAsks storedAsks;
    @Autowired
    DelegatedAskAnswers askAnswers;
    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;
    @Autowired
    PlatformTransactionManager transactionManager;
    @Autowired
    StubHermesRunsClient transport;
    @Autowired
    ConfigurableApplicationContext context;
    private Long conversation;
    private Long subtaskId;


    @ParameterizedTest(name = "비서가 결제를 보냈나={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("결제를 할 일로 내려 멈춘 일의 상태 안내는 보낸 결제와 넘긴 주문서의 사실을 나눠 알리고 할 일에서 지금 하기를 누르라고 하며, 다시 이어 가면 사라진다")
    void deferredPaymentTellsNextStep(boolean sent) throws Exception {
        deferred(sent);

        assertThat(note()).contains("결제됐다거나 안 됐다고 말하지 않는다", "할 일에서 \"지금 하기\" 를 누르면 이어 간다", "새 일로 맡기지도 않는다");
        if (sent) {
            assertThat(note()).contains("비서가 이 결제를 제출한 적이 있고 결제가 됐는지는 확인하지 못했다", "결제 결과를 확인하지 않고 할 일로 옮겼어요").doesNotContain("마치지 못");
        } else {
            assertThat(note()).contains("이미 결제됐을 수 있으니 새로 넘기지 않고", "주문 내역을 확인한 뒤").doesNotContain("제출한 적이 있고");
        }

        resume();
        assertThat(note()).isNull();
    }


    private String note() {
        Long workId = jdbc.queryForObject("select work_id from delegated_subtask where id = ?", Long.class, subtaskId);
        return workStates.subtasks(views.work(user.id(), conversation, workId, 0).orElseThrow()).getFirst().note();
    }


    @ParameterizedTest(name = "비서가 결제를 보냈나={0}, 오류={1}")
    @CsvSource({"false,HERMES_RUN_TIMEOUT,시간이 너무 오래 걸려", "true,MODEL_QUOTA_EXHAUSTED,AI 모델의 사용 한도가 차서", "true,FAILED,오류가 나서"})
    @DisplayName("지금 하기로 연 내역 확인이 실패하면 까닭을 알리며 할 일로 돌리고, 저절로 다시 하지 않으며, 사람이 다시 누를 때마다 내역 확인을 한 번 새로 시작한다")
    void failedLookupReturnsToTodo(boolean sent, String code, String cause) throws Exception {
        deferred(sent);
        for (int press = 1; press <= 2; press++) {
            long before = runs();
            resume();
            assertThat(runs()).as("%d번째 누름은 실행 하나를 시작한다", press).isEqualTo(before + 1);
            assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
            assertThatThrownBy(this::resume).as("도는 동안 또 누름").isInstanceOf(ApiException.class);

            endRun("FAILED", code);
            scheduler.sweepOnce();
            background.awaitIdle(Duration.ofSeconds(20));

            assertThat(subtaskStatus()).as("끝내지 않고 멈춘다").isEqualTo("PAUSED");
            assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
            assertThat(runs()).as("저절로 다시 하지 않는다").isEqualTo(before + 1);
            assertThat(notices(cause + " 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isEqualTo(press);
            assertThat(todo().paymentResumable()).isTrue();
            assertThat(todo().paymentWorkEnded()).isFalse();
        }
    }


    @Test
    @DisplayName("결제 할 일은 지금 하기로 이어 가는 동안 그 결제의 대화로 진행 중이고, 할 일로 돌아오거나 닫으면 진행 중이 아니다")
    void paymentTodoRunsWhileResumed() throws Exception {
        deferred(true);
        UUID id = todo().publicId();
        UUID room = conversations.findById(conversation).orElseThrow().publicId();
        assertThat(progress.of(user, List.of(id))).as("누르기 전").isEmpty();

        resume();
        assertThat(progress.of(user, List.of(id))).containsExactly(Map.entry(id, room));
        assertThat(starts.redirect(user, id, false, "다른 카드로 해 줘")).as("진행 중에 다르게 하기").isEqualTo(new FollowUpStart(false, room));
        endRun("FAILED", "FAILED");
        assertThat(progress.of(user, List.of(id))).as("할 일로 돌아옴").isEmpty();
        assertThat(todo().paymentResumable()).isTrue();

        resume();
        close(false);
        assertThat(progress.of(user, List.of(id))).as("하지 않기로 닫음").isEmpty();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_CLOSED);
        assertThatThrownBy(() -> todos.resume(user.id(), id)).as("닫은 결제는 다시 이어 가지 않는다").isInstanceOf(ApiException.class);
        assertThat(waits.noRetryReason(subtaskId, Instant.EPOCH)).hasValueSatisfying(reason -> assertThat(reason)
            .contains("사용자가 할 일을 닫았고 결제했는지는 모른다", "다시 결제하거나 구매하지 않는다").doesNotContain("마쳤다고", "그만뒀다고"));
    }


    @Test
    @DisplayName("결제 할 일을 다르게 하기로 시작하면 결제는 그대로 할 일에 남고, 그 일이 도는 동안 지금 하기로 같은 결제를 따로 이어 가지 않는다")
    void redirectedPaymentTodoIsNotResumedMeanwhile() throws Exception {
        deferred(true);
        UUID id = todo().publicId();
        Long main = rooms.findOrCreate(user).id();
        PendingQueueFixtures.queue(pendingRows, main, "멈춰 둔 글", true, Instant.now());

        assertThat(starts.redirect(user, id, false, "다음 주로 미뤄 줘").started()).isTrue();

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThatThrownBy(() -> todos.resume(user.id(), id)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FOLLOW_UP_STATE_CONFLICT));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        PendingQueueFixtures.clearAll(jdbc);
        resume();
        assertThat(flow().phase()).as("대기 글이 없어진 뒤").isEqualTo(PaymentPhase.LOOKUP);
    }


    @ParameterizedTest(name = "끝냄={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("내역 확인이 실패해 할 일로 돌아온 결제는 사용자가 끝내거나 하지 않기로 닫을 수 있다")
    void returnedPaymentCanBeClosed(boolean done) throws Exception {
        deferred(true);
        resume();
        endRun("FAILED", "FAILED");

        close(done);

        assertThat(flow().phase()).isEqualTo(done ? PaymentPhase.TODO_DONE : PaymentPhase.TODO_CLOSED);
    }


    @Test
    @DisplayName("비서의 끝내기 도구로 닫은 결제 할 일은 결제를 마쳤다고 전하지 않고 결제했는지 모른다고 전한다")
    void assistantClosesPaymentTodoAsUnknown() throws Exception {
        deferred(true);

        assertThat(todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT).status()).isEqualTo(FollowUpFinish.Status.CLOSED);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_CLOSED);
        assertThat(waits.endedPayment(subtaskId, null).orElseThrow()).contains("사용자가 할 일을 닫았고 결제했는지는 모른다").doesNotContain("마쳤다고");
    }


    @Test
    @DisplayName("비서의 끝내기 도구로 결제 할 일을 닫으면 그 구매를 맡긴 사용자의 글과 맡은 일을 주고, 그 일이 끝나지 않은 동안 남은 구매가 없다고 단정하지 않는다")
    void tellsPurchaseEndedWithTodo() throws Exception {
        deferred(true);

        FollowUpFinish closed = todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT);

        Long question = jdbc.queryForObject("select purchase_question_id from delegated_subtask where id = ?", Long.class, subtaskId);
        String request = purchaseMessages.findById(question).orElseThrow().content();
        assertThat(request).isNotBlank();
        assertThat(closed.payment()).isEqualTo(new ClosedPayment("컵", "가게", new ClosedPayment.Request(request, true), new ClosedPayment.ClosedWork("구매"), true, List.of(), List.of(), List.of(), true));
    }


    @Test
    @DisplayName("결제 할 일을 닫은 뒤 아직 도는 구매 일의 상태에는 닫은 결제가 그 일의 것이고 함께 부탁한 다른 상품을 이어 갈 수 있다는 안내가 있다")
    void statusTellsClosedPayment() throws Exception {
        deferred(true);

        todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT);
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        assertThat(note()).contains("사용자가 닫은 결제는 이 일의 것이고 더 진행하지 않는다", "진행 중으로 보이는 것만으로 구매가 남았다고 하지 않는다",
            "함께 부탁한 다른 상품이 있으면 이 일이 이어 갈 수 있다", "결제했는지는 모른다").doesNotContain("정리하고 있다");
    }


    @Test
    @DisplayName("구매 범위 없이 맡긴 일의 결제를 닫아도 구매 일과 같게, 맡은 일을 주고 상태에 다른 상품을 이어 갈 수 있다고 알린다")
    void unscopedWorkMayGoOn() throws Exception {
        deferred(false);

        ClosedPayment closed = todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT).payment();
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(closed.openWorks()).isEmpty();
        assertThat(closed.work()).isEqualTo(new ClosedPayment.ClosedWork("구매"));
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        assertThat(note()).contains("함께 부탁한 다른 상품이 있으면 이 일이 이어 갈 수 있다");
    }


    @Test
    @DisplayName("구매 일의 결제를 닫을 때 구매 범위 없이 맡긴 다른 일이 돌고 있으면 그 이름을 주고 남은 구매가 없다고 하지 않는다")
    void otherUnscopedWorkIsUnknown() throws Exception {
        deferred(true);
        otherWork("요금 두 건 내기", null, "RUNNING");

        ClosedPayment closed = todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT).payment();

        assertThat(closed.others()).isEmpty();
        assertThat(closed.openWorks()).containsExactly(new ClosedPayment.OpenWork("요금 두 건 내기"));
        assertThat(closed.nothingElseActive()).isFalse();
    }


    @Test
    @DisplayName("결제 할 일을 닫을 때 주문하라고 맡긴 다른 일이 끝나지 않았으면 그 일의 이름을 남은 구매로 주고, 조회만 맡긴 일과 끝난 일, 아직 시작하지 않은 계획은 넣지 않는다")
    void tellsOtherPurchasesLeft() throws Exception {
        deferred(true);
        otherWork("세제 구매", "BUY", "RUNNING");
        otherWork("휴지 가격 조회", "LOOKUP", "RUNNING");
        otherWork("치약 구매", "BUY", "SUCCEEDED");
        otherWork("비누 구매", "BUY", "PLANNED");

        FollowUpFinish closed = todoRequests.finish(user, todo().publicId().toString(), currentRun(), FollowUpFinish.Source.USER_STATEMENT);

        assertThat(closed.payment().ended()).isTrue();
        assertThat(closed.payment().others()).containsExactly(new ClosedPayment.OpenPurchase("세제 구매"));
    }


    @Test
    @DisplayName("내역을 확인하는 동안 사용자가 할 일을 닫았으면 실행이 실패해도 결제를 할 일로 되돌리지 않고 작업을 끝낸다")
    void closedTodoIsNotReturned() throws Exception {
        deferred(true);
        resume();
        close(true);

        endRun("FAILED", "FAILED");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_DONE);
        assertThat(subtaskStatus()).isEqualTo("FAILED");
        assertThat(notices("오류가 나서 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isZero();
    }


    @Test
    @DisplayName("맡을 에이전트를 쓸 수 없어 내역 확인을 시작하지 못해도 시작하지 못했다고 알리며 결제를 할 일로 돌리고 작업을 끝내지 않는다")
    void unstartedLookupReturnsToTodo() throws Exception {
        deferred(true);
        long before = runs();
        jdbc.update("update agent set enabled = false where id = (select agent_id from delegated_subtask where id = ?)", subtaskId);
        try {
            resume();
        } finally {
            jdbc.update("update agent set enabled = true where id = (select agent_id from delegated_subtask where id = ?)", subtaskId);
        }

        assertThat(runs()).isEqualTo(before);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(notices("비서가 일을 시작하지 못해 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isEqualTo(1);
    }


    @ParameterizedTest(name = "맡긴 일의 끝={0}")
    @ValueSource(strings = {"STOPPED", "FAILED"})
    @DisplayName("결제를 맡은 일이 끝났으면 할 일에서 지금 하기를 숨기고 까닭을 보이며, 늦게 누른 요청은 거절하고 할 일을 그대로 둔다")
    void endedWorkCannotResume(String end) throws Exception {
        deferred(true);
        long before = runs();
        if ("STOPPED".equals(end)) {
            scheduler.stopWork(user.id(), conversation, subtaskId);
            background.awaitIdle(Duration.ofSeconds(20));
        } else {
            // 이 고침 앞에 실패로 끝난 채 남은 작업이다
            jdbc.update("update delegated_subtask set status = 'FAILED', work_finished_at = ? where id = ?", Timestamp.from(clock.instant()), subtaskId);
        }

        assertThat(subtaskStatus()).isEqualTo(end);
        assertThat(todo().paymentResumable()).isFalse();
        assertThat(todo().paymentWorkEnded()).isTrue();
        assertThatThrownBy(this::resume).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PAYMENT_WORK_ENDED));
        assertThat(flow().phase()).as("결제는 할 일에 그대로 있다").isEqualTo(PaymentPhase.DEFERRED);
        assertThat(runs()).isEqualTo(before);

        close(true);

        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_DONE);
    }


    @ParameterizedTest(name = "끊긴 까닭={0}")
    @ValueSource(strings = {"실행 실패", "시간 제한", "서버 재시작"})
    @DisplayName("지금 하기로 이어 새로 고른 결제를 보낸 뒤 비서의 일이 끊기면 할 일로 돌리지 않고 주문 내역 확인만 이어 간다")
    void newlySentPaymentIsNotReturned(String cause) throws Exception {
        deferred(true);
        AgentExecution caller = chosenAgain();
        assertThat(click(caller, order(card()), false)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        switch (cause) {
            case "실행 실패" -> endRun("FAILED", "FAILED");
            case "시간 제한" -> {
                clock.advance(Duration.ofMinutes(11));
                limits.closeOverdue(clock.instant());
            }
            default -> sweep.sweep();
        }

        assertThat(flow().phase()).as("방금 보낸 결제를 할 일로 돌리지 않는다").isEqualTo("실행 실패".equals(cause) ? PaymentPhase.LOOKUP : PaymentPhase.UNKNOWN);
        assertThat(notices("오류가 나서 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isZero();
        assertThat(todo().paymentResumable()).as("새 선택으로 이어지는 지금 하기를 다시 보이지 않는다").isFalse();
        assertThatThrownBy(this::resume).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("새 카드에서 고른 뒤 결제를 보내기 전에 실행이 실패하면 그 선택을 거두고 할 일로 돌리며, 다시 누르면 새 카드를 받을 수 있다")
    void unsentChoiceReturnsToTodo() throws Exception {
        deferred(true);
        chosenAgain();
        long before = runs();

        endRun("FAILED", "FAILED");

        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(runs()).as("저절로 다시 하지 않는다").isEqualTo(before);
        assertThat(todo().paymentResumable()).isTrue();
        AgentExecution caller = lookedUpAgain();
        assertThat(candidates.receive(caller, JSON.readTree(LISTING))).contains("사람이 고를 카드");
    }


    @ParameterizedTest(name = "가리지 못한 확인보다 나중에 시작함={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("이번 주문인지 모르겠다고 답해 할 일로 돌아온 구매는, 그 뒤에 시작한 확인에서 주문이 없는 것으로 정해졌을 때만 새 카드를 열고, 새로 승인한 뒤에도 내역을 다시 확인한 뒤 한 번 결제한다")
    void laterAbsentLookupReopensUnsurePurchase(boolean later) throws Exception {
        deferred(true);
        Instant asked = doubted(OrderDoubt.Answer.UNSURE);
        AgentExecution caller = returnedAndResumed();
        if (!later) {
            lookupStartedAt(asked.minusSeconds(1));
        }

        reportsAbsent(caller);

        if (!later) {
            assertThat(candidates.receive(caller, JSON.readTree(LISTING))).contains("새 카드를 만들지 않았다", "주문 내역을 직접 봐 달라고");
            return;
        }
        choose(caller);
        assertThat(click(caller, order(card()), false)).as("내역을 다시 확인하기 전").isFalse();
        assertThat(checkedOrders(caller, List.of())).contains("이 주문이 없다");
        assertThat(click(caller, order(card()), false)).isTrue();
    }


    @Test
    @DisplayName("이번 주문이라는 답을 전하지 못하면 완료 사건을 거쳐 같은 할 일로 돌아가고 재개 후 주문이 안 보이면 다시 묻는다")
    void resumesAfterAnswerDeliveryFailure() throws Exception {
        checkAnswerDelivery(true);
    }


    @Test
    @DisplayName("이번 주문이라는 답을 정상 전달하면 같은 할 일의 재개를 거절하고 추가 결제를 보내지 않는다")
    void rejectsResumeAfterAnswerDelivery() throws Exception {
        checkAnswerDelivery(false);
    }


    @ParameterizedTest(name = "접시로 변경={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("재개한 결제에서 이번 주문이라고 답하면 요약 지시에 사용자 답과 추가 결제 없음이 함께 남는다")
    void summaryKeepsAnswer(boolean changed) throws Exception {
        deferred(true);
        askOnResumedPayment(changed);
        assertThat(waits.paymentFacts(subtaskId, Instant.EPOCH).orElse("")).doesNotContain("이번 주문이라고 답했고");
        deliverAnswer(false);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        var row = summaryRows.findById(subtaskId).orElseThrow();
        var target = AopTestUtils.getTargetObject(workResults);
        AutoTurnResult result = ReflectionTestUtils.invokeMethod(target, "resultOf", row.workId(), List.of(row));
        String facts = views.paymentFacts(row).orElseThrow();
        assertThat(facts).containsOnlyOnce("이번 주문이라고 답했고");
        if (changed) {
            assertThat(facts).doesNotContain("컵", "18,900", "18900");
        }
        assertThat(flow().choice().attempts()).hasSize(1);
        assertThat(actions.findPaymentRoots(user.id(), conversation)).hasSize(1);
        assertThat(result.input()).containsOnlyOnce("이번 주문이라고 답했고").containsOnlyOnce("그 뒤 새로 결제하지 않았다")
            .contains("결제 내역으로 확인한 것은 아니다", "이미 주문됐다고 알린다", "다시 사라고 권하거나 새 구매를 맡기지 않는다");
    }


    @ParameterizedTest
    @EnumSource(value = OrderDoubt.Answer.class, names = {"OTHER", "UNSURE"})
    @DisplayName("재개한 결제에서 다른 주문이나 모름을 고르면 이번 주문이라는 사실을 넣지 않는다")
    void resumedOtherAnswers(OrderDoubt.Answer answer) throws Exception {
        deferred(true);
        AgentExecution caller = chosenAgain();
        checkReturnedScreen(caller);
        answersDoubt(caller, answer);
        String facts = waits.paymentFacts(subtaskId, Instant.EPOCH).orElse("");
        assertThat(facts).doesNotContain("이번 주문이라고 답했고");
        assertThat(facts.contains("모르겠다고 답했고")).isEqualTo(answer == OrderDoubt.Answer.UNSURE);
    }


    private void checkAnswerDelivery(boolean fail) throws Exception {
        deferred(true);
        UUID original = todo().publicId();
        var attempts = flow().choice().attempts();
        assertThat(attempts).hasSize(1);
        UUID checkId = askOnResumedPayment(false);
        Long run = deliverAnswer(fail);
        if (fail) {
            assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
            assertThat(todo().publicId()).isEqualTo(original);
            assertThat(todo().paymentResumable()).isTrue();
            assertThat(subtaskStatus()).isEqualTo("PAUSED");
            verifyRepeatedQuestion(run, checkId);
        } else {
            assertThat(subtaskStatus()).isEqualTo("SUCCEEDED");
            long before = runs();
            assertThatThrownBy(() -> todos.resume(user.id(), original)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isIn(ErrorCode.FOLLOW_UP_STATE_CONFLICT, ErrorCode.PAYMENT_WORK_ENDED));
            assertThat(runs()).isEqualTo(before);
            assertThat(flow().phase()).isNotEqualTo(PaymentPhase.DEFERRED);
        }
        assertThat(flow().choice().attempts()).extracting(attempt -> attempt.id()).containsExactly(attempts.getFirst().id());
        assertThat(actions.findPaymentRoots(user.id(), conversation)).hasSize(1);
    }


    private UUID askOnResumedPayment(boolean changed) throws Exception {
        var checkId = new AtomicReference<UUID>();
        transport.willAnswer(command -> {
            allowPurchase();
            AgentExecution caller = executions.findById(currentRun()).orElseThrow();
            flows.report(user.id(), conversation, caller.id(), flow().lookup().lookupId(), PaymentReports.read(true, List.of(), true, true));
            choose(caller, changed);
            checkReturnedScreen(caller, changed);
            assertThat(submissions.doubtfulOrders(caller).orElseThrow().orders()).singleElement().asString().contains(changed ? "접시" : "컵");
            checkId.set(openDoubt(caller));
            return completedDelivery(command, "확인 중입니다.");
        });
        resume();
        assertThat(checkId.get()).isNotNull();
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        return checkId.get();
    }


    /** 전송 대역만 실패시키고 실행 저장과 두 완료 사건은 서버에 맡긴다. */
    private Long deliverAnswer(boolean fail) throws Exception {
        Long asking = currentRun();
        var finished = new CopyOnWriteArrayList<Long>();
        var settled = new CopyOnWriteArrayList<Long>();
        ApplicationListener<ApplicationEvent> listener = event -> {
            if (event instanceof PayloadApplicationEvent<?> payload) {
                if (payload.getPayload() instanceof DelegationFinished done) {
                    finished.add(done.executionId());
                }
                if (payload.getPayload() instanceof SubtaskDelegationSettled done) {
                    settled.add(done.executionId());
                }
            }
        };
        var sends = new CopyOnWriteArrayList<Long>();
        String label = OrderDoubt.Answer.SAME.label();
        transport.willAnswer(command -> {
            if (command.input().contains(label)) {
                sends.add(currentRun());
                if (fail && sends.size() == 1) {
                    throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "답변 전달 전 한 번 끊김");
                }
            }
            return completedDelivery(command, "이미 주문됐어요.");
        });
        context.addApplicationListener(listener);
        try {
            clock.advance(Duration.ofSeconds(1));
            askAnswers.answer(user.id(), conversation, subtaskId, asking, List.of(List.of(label)), List.of(List.of(0)));
            background.awaitIdle(Duration.ofSeconds(20));
            assertThat(sends).hasSize(1);
            Long run = sends.getFirst();
            assertThat(run).isNotEqualTo(asking);
            var saved = executions.findById(run).orElseThrow();
            assertThat(saved.status().name()).isEqualTo(fail ? "FAILED" : "SUCCEEDED");
            if (fail) {
                assertThat(saved.errorCode()).isEqualTo("HERMES_UNAVAILABLE");
            }
            assertThat(finished).containsOnlyOnce(run);
            assertThat(settled).containsOnlyOnce(run);
            return run;
        } finally {
            context.removeApplicationListener(listener);
        }
    }


    private void verifyRepeatedQuestion(Long failedRun, UUID checkId) throws Exception {
        // 실행 키에 시작 시각이 들어가므로 테스트 시계를 다음 실행으로 옮긴다.
        clock.advance(Duration.ofSeconds(1));
        var repeated = new AtomicReference<UUID>();
        judgeRuns.reset();
        transport.willAnswer(command -> {
            if (command.input().contains("lookupId")) {
                assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
                Long next = currentRun();
                assertThat(next).isNotEqualTo(failedRun);
                clock.advance(Duration.ofSeconds(1));
                var resumed = executions.findById(next).orElseThrow();
                assertThat(reportsAbsent(resumed)).contains("답과 확인 결과가 다르다고 알리고");
                repeated.set(openDoubt(resumed));
            }
            return completedDelivery(command, "확인 중입니다.");
        });
        resume();
        assertThat(repeated.get()).isEqualTo(checkId);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
    }


    private static HermesRunResult completedDelivery(HermesRunCommand command, String output) {
        return HermesRunResult.of(UUID.randomUUID().toString(), command.sessionId(), "completed", output, "model", "provider", TokenUsage.empty());
    }


    private Instant checkReturnedScreen(AgentExecution caller) {
        return checkReturnedScreen(caller, false);
    }


    private Instant checkReturnedScreen(AgentExecution caller, boolean changed) {
        returnScreen(caller);
        Instant started = clock.instant();
        unsureJudged();
        assertThat(checkedOrders(caller, List.of(changed
            ? new PaymentHandoffs.Line("접시", 25000L, 1, started, null, "ORDERS", "CONFIRMED", "plate", List.of(), "ORDER_TOTAL")
            : seen(started)))).contains("ask_user 로 한 번 묻는다");
        return started;
    }


    private void returnScreen(AgentExecution caller) {
        clock.advance(Duration.ofMinutes(1));
        screenApprovals.handOffScreen(user, caller.id(), "tab", HandoffNeed.UNEXPECTED_PAGE, "화면을 확인해 주세요", null, true);
        clock.advance(Duration.ofMinutes(1));
        assertThat(handoffCards.close(actions.findAll().stream().filter(row -> row.handoff() != null && "tab".equals(row.handoff().tab()) && row.handoff().closedAt() == null)
            .findFirst().orElseThrow(), false, HandoffOutcome.DONE)).isTrue();
        clock.advance(Duration.ofMinutes(1));
    }


    private UUID openDoubt(AgentExecution caller) {
        var doubt = submissions.doubtfulOrders(caller).orElseThrow();
        Boolean opened = new TransactionTemplate(transactionManager)
            .execute(status -> askOpening.open(caller.id(), ORDER_QUESTION.doubting(OrderDoubt.asked(0, doubt.checkId()), doubt.orders())));
        assertThat(opened).isTrue();
        return doubt.checkId();
    }


    @ParameterizedTest(name = "다시 물었을 때의 답={0}")
    @EnumSource(OrderDoubt.Answer.class)
    @DisplayName("이번 주문이 있다고 답한 구매는 나중 확인에서 주문이 없다고 나와도 새 카드를 열지 않고 다시 묻고, 답이 바뀐 뒤의 새 확인에서도 없을 때만 새 카드를 연다")
    void absentLookupAsksAgainWhenAnsweredSame(OrderDoubt.Answer again) throws Exception {
        String disputed = "답과 확인 결과가 다르다고 알리고";
        deferred(true);
        doubted(OrderDoubt.Answer.SAME);
        AgentExecution caller = returnedAndResumed();

        assertThat(reportsAbsent(caller)).contains(disputed).doesNotContain("이미 주문됐다고 알리고 이 구매를 끝낸다");
        assertThat(waits.paymentFacts(subtaskId, Instant.EPOCH).orElse("")).doesNotContain("이번 주문이라고 답했고");
        assertThat(candidates.receive(caller, JSON.readTree(LISTING))).as("다시 묻기 전").contains("새 카드를 만들지 않았다", disputed);

        answersDoubt(caller, again);
        AgentExecution answered = executions.findById(currentRun()).orElseThrow();
        assertThat(candidates.receive(answered, JSON.readTree(LISTING))).as("답이 바뀌어도 바로 열지 않는다").contains("새 카드를 만들지 않았다");
        if (again == OrderDoubt.Answer.OTHER) {
            endRun("SUCCEEDED", null);
            assertThat(subtaskStatus()).as("내역을 새로 확인할 일이 남아 끝내지 않는다").isEqualTo("PAUSED");
        } else {
            endRun("FAILED", "HERMES_UNAVAILABLE");
        }
        AgentExecution rechecking = returnedAndResumed();
        String reply = reportsAbsent(rechecking);

        if (again == OrderDoubt.Answer.SAME) {
            assertThat(reply).as("또 다르면 또 묻는다").contains(disputed);
            assertThat(candidates.receive(rechecking, JSON.readTree(LISTING))).contains("새 카드를 만들지 않았다");
        } else {
            assertThat(candidates.receive(rechecking, JSON.readTree(LISTING))).contains("사람이 고를 카드");
        }
    }


    @ParameterizedTest(name = "다시 보인 주문의 판정={0}")
    @ValueSource(strings = {"UNSURE", "FOUND"})
    @DisplayName("이번 주문이 있다고 했다가 다른 주문이라고 바꾼 구매는, 새 카드를 승인한 뒤 처음 물은 주문이 다시 보이면 어떻게 판정해도 결제하거나 이미 주문됐다고 닫지 않고 새 번호로 다시 묻고, 그때 다른 주문이라고 고르면 새 카드를 연다")
    void changedAnswerIsNotUsedAfterNewApproval(String verdict) throws Exception {
        deferred(true);
        var line = seen(doubted(OrderDoubt.Answer.SAME));
        AgentExecution caller = returnedAndResumed();
        UUID first = submissions.doubtfulOrders(caller).orElseThrow().checkId();
        reportsAbsent(caller);
        answersDoubt(caller, OrderDoubt.Answer.OTHER);
        endRun("SUCCEEDED", null);
        AgentExecution approved = returnedAndResumed();
        reportsAbsent(approved);
        choose(approved);
        assertThat(click(approved, order(card()), false)).as("내역을 다시 확인하기 전").isFalse();
        if ("FOUND".equals(verdict)) {
            judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"상품과 금액이 같다\"}");
        } else {
            unsureJudged();
        }

        assertThat(checkedOrders(approved, List.of(line))).contains("ask_user 로 한 번 묻는다").doesNotContain("이 주문이 없다", "이미 들어가 있어", "상품과 금액이 같다");

        assertThat(flow().phase()).as("완료로 닫지 않는다").isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(click(approved, order(card()), false)).isFalse();
        assertThat(submissions.doubtfulOrders(approved).orElseThrow().checkId()).as("새 번호로 묻는다").isNotEqualTo(first);
        assertThat(candidates.receive(approved, JSON.readTree(LISTING))).contains("새 카드를 만들지 않았다");
        answersDoubt(approved, OrderDoubt.Answer.OTHER);
        assertThat(candidates.receive(executions.findById(currentRun()).orElseThrow(), JSON.readTree(LISTING))).contains("사람이 고를 카드");
    }


    private static PaymentHandoffs.Line seen(Instant at) {
        return new PaymentHandoffs.Line("컵", 18900L, 1, at, null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
    }


    private void unsureJudged() {
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
    }


    /** 할 일로 돌아온 결제를 사용자가 다시 이어 간다. 비서가 내역을 읽을 차례다. */
    private AgentExecution returnedAndResumed() throws Exception {
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).as("지금 하기가 보인다. 맡긴 일은 %s", subtaskStatus()).isTrue();
        judgeRuns.answer("{\"verdict\": \"NONE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"일치하는 주문이 없다\"}");
        resume();
        allowPurchase();
        return executions.findById(currentRun()).orElseThrow();
    }


    /** 두 내역에 주문이 없다고 보고하고 비서가 받는 답을 돌려준다. */
    private String reportsAbsent(AgentExecution caller) {
        String reply = flows.report(user.id(), conversation, caller.id(), flow().lookup().lookupId(), PaymentReports.read(true, List.of(), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        return reply;
    }


    /**
     * 새 카드를 승인한 뒤 넘긴 화면을 돌려받아 확인한 내역이 애매해 사용자가 물음에 답했고, 그 답을 받은 실행이 실패해 결제가 할 일로 돌아왔다.
     *
     * @return 그 확인을 시작한 때
     */
    private Instant doubted(OrderDoubt.Answer answer) throws Exception {
        AgentExecution caller = chosenAgain();
        Instant started = checkReturnedScreen(caller);
        answersDoubt(caller, answer);
        // 답을 전하고 끝난 일은 이어 가지 않는다. 전하지 못하고 실패한 일만 할 일로 돌아온다
        endRun("FAILED", "HERMES_UNAVAILABLE");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        return started;
    }


    /** 비서가 이번 주문인지 묻고 사용자가 카드에서 고른다. 답을 받은 새 실행이 돈다. */
    private void answersDoubt(AgentExecution caller, OrderDoubt.Answer answer) throws Exception {
        openDoubt(caller);
        endRun("SUCCEEDED", null);
        askAnswers.answer(user.id(), conversation, subtaskId, caller.id(), List.of(List.of(answer.label())), List.of(List.of(answer.ordinal())));
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(currentRun()).as("답을 받고 이어 가는 실행").isNotEqualTo(caller.id());
        allowPurchase();
    }


    /** 결제 전 주문 확인을 시작하고 읽은 주문을 보고한다. */
    private String checkedOrders(AgentExecution caller, List<PaymentHandoffs.Line> lines) {
        String asked = submissions.checkOrders(caller, null);
        UUID lookupId = UUID.fromString(asked.replaceAll("(?s).*lookupId=([0-9a-f-]{36}).*", "$1"));
        return paymentHandoffs.report(user.id(), caller.id(), lookupId, PaymentReports.handed(false, lines, true, false));
    }


    /** 도는 내역 확인을 그때 시작한 것으로 바꾼다. */
    private void lookupStartedAt(Instant at) {
        var root = actions.findPaymentRoots(user.id(), conversation).getFirst();
        var flow = codec.open(root).orElseThrow();
        var lookup = flow.lookup();
        codec.seal(root, flow.lookingUp(new PaymentFlow.Lookup(lookup.lookupId(), lookup.sources(), lookup.entry(), at, lookup.withinResubmit())), clock.instant());
        actions.saveAndFlush(root);
    }


    @Test
    @DisplayName("새 카드에서 아직 고르는 중이면 실행이 실패해도 할 일로 돌리지 않고 사람의 선택을 기다린다")
    void openChoiceKeepsWaiting() throws Exception {
        deferred(true);
        AgentExecution caller = lookedUpAgain();
        assertThat(candidates.receive(caller, JSON.readTree(LISTING))).contains("사람이 고를 카드");

        endRun("FAILED", "FAILED");

        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        assertThat(card().lastChoice().stage()).isEqualTo(ChoiceStage.CANDIDATES);
    }


    @ParameterizedTest(name = "사람이 쥔 카드={0}")
    @EnumSource(value = HandoffNeed.class, names = {"LOGIN", "UNEXPECTED_PAGE"})
    @DisplayName("내역을 확인하다 로그인 같은 화면을 넘긴 채 실행이 실패하면 할 일로 돌리지 않고 기다리며, 사람이 그 화면을 마치면 내역 확인을 저절로 이어 간다")
    void openHandoffKeepsLookup(HandoffNeed need) throws Exception {
        deferred(true);
        resume();
        screenApprovals.handOffScreen(user, currentRun(), "LOGIN-TAB", need, "화면을 확인해 주세요", null, true);
        long before = runs();

        endRun("FAILED", "HERMES_RUN_TIMEOUT");

        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(flow().phase()).as("사람이 마치면 이어 갈 확인").isEqualTo(PaymentPhase.LOOKUP);
        assertThat(notices("시간이 너무 오래 걸려 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).as("보이지 않는 단추를 누르라고 하지 않는다").isZero();
        assertThat(runs()).as("저절로 다시 하지 않는다").isEqualTo(before);

        var card = actions.findAll().stream().filter(row -> row.handoff() != null && "LOGIN-TAB".equals(row.handoff().tab())).findFirst().orElseThrow();
        assertThat(handoffCards.close(card, false, HandoffOutcome.DONE)).isTrue();
        scheduler.sweepOnce();
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(runs()).as("화면을 마친 뒤").isEqualTo(before + 1);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);

        endRun("FAILED", "HERMES_RUN_TIMEOUT");

        assertThat(flow().phase()).as("사람이 쥔 화면 없이 실패").isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).isTrue();
    }


    @ParameterizedTest(name = "기다리던 것={0}, 돌아간 까닭={1}")
    @CsvSource({
        "로그인 카드,시간 제한,카드나 질문 먼저", "승인,시간 제한,카드나 질문 먼저", "질문,시간 제한,카드나 질문 먼저", "새 선택 카드,시간 제한,바로 누르기", "없음,시간 제한,바로 누르기", "도는 실행,시간 제한,바로 누르기",
        "로그인 카드,재시작,카드나 질문 먼저", "승인,재시작,카드나 질문 먼저", "질문,재시작,카드나 질문 먼저", "새 선택 카드,재시작,돌아가지 않음", "없음,재시작,바로 누르기", "도는 실행,재시작,바로 누르기"})
    @DisplayName("이어 가던 결제 확인이 시간 제한이나 재시작으로 할 일로 돌아가면 무엇을 기다렸든 한 번 알리고, 글이 말한 순서대로 하면 지금 하기가 보여 누를 때 내역 확인부터 이어 간다")
    void interruptedLookupTellsHowToContinue(String waited, String why, String next) throws Exception {
        deferred(true);
        Runnable finish = waitingFor(waited);
        if ("시간 제한".equals(why)) {
            clock.advance(Duration.ofMinutes(8));
            limits.closeOverdue(clock.instant());
            assertThat(returnedNotices()).as("시간 안에는 알리지 않는다").isEmpty();
            clock.advance(Duration.ofMinutes("새 선택 카드".equals(waited) ? 31 : 3));
        }
        for (int again = 0; again < 2; again++) {
            if ("시간 제한".equals(why)) {
                limits.closeOverdue(clock.instant());
            } else {
                sweep.sweep();
            }
        }
        if ("돌아가지 않음".equals(next)) {
            assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
            assertThat(card().lastChoice().stage()).as("계속 고를 수 있다").isEqualTo(ChoiceStage.CANDIDATES);
            assertThat(returnedNotices()).isEmpty();
            return;
        }

        boolean first = "카드나 질문 먼저".equals(next);
        String told = ("시간 제한".equals(why) ? "기다리는 시간이 지나" : "서비스가 다시 시작돼") + " 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. "
            + (first ? "대화에 남은 카드나 질문이 있으면 먼저 마치고, 없으면 잠시 기다려 주세요. 그 뒤 " : "") + AGAIN;
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(returnedNotices()).as("한 번만 알린다").containsExactly(told);
        assertThat(todo().paymentResumable()).as("글이 말한 단추").isEqualTo(!first);
        assertThat(todo().paymentWorkWaiting()).isEqualTo(first);
        long before = runs();
        if (first) {
            assertThatThrownBy(this::resume).as("마치기 전에 누름").isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PAYMENT_WORK_WAITING));
        }

        finish.run();
        scheduler.sweepOnce();
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(runs()).as("저절로 이어 가지 않는다").isEqualTo(before);
        assertThat(returnedNotices()).as("다시 알리지 않는다").containsExactly(told);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(todo().paymentResumable()).as("마친 뒤").isTrue();

        resume();

        assertThat(runs()).as("누르면 실행 하나").isEqualTo(before + 1);
        assertThat(flow().phase()).as("내역 확인부터").isEqualTo(PaymentPhase.LOOKUP);
    }


    @ParameterizedTest(name = "돌아간 까닭={0}")
    @CsvSource({"시간 제한,기다리는 시간이 지나", "재시작,서비스가 다시 시작돼"})
    @DisplayName("내역을 확인하는 중에 사용자가 일을 그만둔 결제가 할 일로 돌아가면 보이지 않는 지금 하기를 누르라고 하지 않고, 주문 내역을 확인한 뒤 할 일을 닫으라고 한 번 알린다")
    void interruptedLookupOfStoppedWorkTellsToClose(String why, String cause) throws Exception {
        deferred(true);
        resume();
        scheduler.stopWork(user.id(), conversation, subtaskId);
        background.awaitIdle(Duration.ofSeconds(20));
        if (!"STOPPED".equals(subtaskStatus())) {
            // 도는 실행이 멈춰야 일이 그만둠으로 끝난다
            endRun("CANCELLED", null);
        }
        assertThat(subtaskStatus()).isEqualTo("STOPPED");

        for (int again = 0; again < 2; again++) {
            if ("시간 제한".equals(why)) {
                clock.advance(Duration.ofMinutes(11));
                limits.closeOverdue(clock.instant());
            } else {
                sweep.sweep();
            }
        }

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(returnedNotices()).containsExactly(
            cause + " 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. 맡긴 일이 끝나 이어 갈 수 없어요. 주문 내역을 직접 확인한 뒤 할 일을 닫아 주세요.");
        assertThat(todo().paymentResumable()).as("글이 말한 대로 단추가 없다").isFalse();
        assertThat(todo().paymentWorkEnded()).isTrue();

        close(true);

        assertThat(flow().phase()).isEqualTo(PaymentPhase.TODO_DONE);
    }


    /**
     * "지금 하기" 로 이어 간 비서가 그것을 기다리며 멈췄다.
     *
     * @return 사용자가 그것을 마친다. 마칠 것이 없으면 도는 실행을 끝내거나 아무것도 하지 않는다
     */
    private Runnable waitingFor(String waited) throws Exception {
        if ("새 선택 카드".equals(waited)) {
            assertThat(candidates.receive(lookedUpAgain(), JSON.readTree(LISTING))).contains("사람이 고를 카드");
            endRun("SUCCEEDED", null);
            return () -> {
            };
        }
        resume();
        Long run = currentRun();
        // 실제 실행은 누른 뒤에 시작한다. 멈춘 시계로는 두 시각이 같아 이미 시킨 확인인지 가리지 못한다
        jdbc.update("update agent_execution set started_at = ? where id = ?", Timestamp.from(clock.instant().plusMillis(1)), run);
        clock.advance(Duration.ofSeconds(1));
        Runnable finish = switch (waited) {
            case "로그인 카드" -> {
                screenApprovals.handOffScreen(user, run, "LOGIN-TAB", HandoffNeed.LOGIN, "로그인해 주세요", null, true);
                yield () -> assertThat(handoffCards.close(actions.findAll().stream().filter(row -> row.handoff() != null && "LOGIN-TAB".equals(row.handoff().tab()))
                    .findFirst().orElseThrow(), false, HandoffOutcome.DONE)).isTrue();
            }
            case "승인" -> {
                UUID approval = request().actionId();
                jdbc.update("update connector_action set origin_execution_id = ?, expires_at = ? where public_id = ?", run, Timestamp.from(clock.instant().plus(Duration.ofHours(2))), approval);
                yield () -> assertThat(publicApproval.reject(user, approval).status()).isEqualTo(ActionStatus.REJECTED);
            }
            case "질문" -> {
                Boolean asked = new TransactionTemplate(transactionManager).execute(status -> askOpening.open(run, ORDER_QUESTION));
                assertThat(asked).isTrue();
                yield () -> askAnswers.answer(user.id(), conversation, subtaskId, run, List.of(List.of("다른 주문이에요")));
            }
            case "도는 실행" -> () -> {
                try {
                    endRun("FAILED", "HERMES_UNAVAILABLE");
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            };
            default -> () -> {
            };
        };
        if (!"도는 실행".equals(waited)) {
            endRun("SUCCEEDED", null);
            assertThat(subtaskStatus()).isEqualTo("PAUSED");
        }
        return finish;
    }


    private List<String> returnedNotices() {
        return purchaseMessages.findByConversationIdOrderByIdAsc(conversation).stream().map(ChatMessage::content).filter(text -> text.contains("할 일로 돌려 뒀어요")).toList();
    }


    @Test
    @DisplayName("사람이 쥔 화면이 열려 있으면 실행을 시작하지 못했을 때도 결제를 할 일로 돌리지 않고 하위 작업만 멈추게 한다")
    void openHandoffKeepsLookupWhenRunNeverStarted() throws Exception {
        deferred(true);
        resume();
        screenApprovals.handOffScreen(user, currentRun(), "LOGIN-TAB", HandoffNeed.LOGIN, "로그인해 주세요", null, true);

        Boolean pauses = new TransactionTemplate(transactionManager).execute(status -> waits.settleResumedPayment(user.id(), subtaskId, null));

        assertThat(pauses).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(notices("비서가 일을 시작하지 못해 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isZero();
    }


    @Test
    @DisplayName("새 선택 카드를 고르지 않아 시간이 지난 뒤 할 일로 돌아온 결제도, 지금 하기를 누르면 실행 하나가 시작돼 새 카드까지 간다")
    void expiredChoiceDoesNotBlockResume() throws Exception {
        deferred(true);
        AgentExecution caller = lookedUpAgain();
        assertThat(candidates.receive(caller, JSON.readTree(LISTING))).contains("사람이 고를 카드");
        endRun("SUCCEEDED", null);
        clock.advance(Duration.ofMinutes(31));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(card().status()).as("눌러도 시작하지 않는 다시 찾기를 남기지 않는다").isEqualTo("RETRIED");
        assertThat(todo().paymentResumable()).isTrue();
        long before = runs();

        AgentExecution again = lookedUpAgain();

        assertThat(runs()).isEqualTo(before + 1);
        assertThat(candidates.receive(again, JSON.readTree(LISTING))).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("지금 하기로 주문 내역을 확인하는 동안에는 비서가 새 선택 카드를 열지 못한다")
    void noNewChoiceWhileChecking() throws Exception {
        deferred(true);
        chosenAgain();
        endRun("FAILED", "FAILED");
        resume();
        allowPurchase();

        assertThat(candidates.receive(executions.findById(currentRun()).orElseThrow(), JSON.readTree(LISTING))).contains("주문 내역을 아직 확인하지 않았다");
        assertThat(card().status()).isEqualTo("RETRIED");
    }


    @ParameterizedTest(name = "일={0}, 앞에 남은 카드={1}")
    @CsvSource({
        "PAUSED,NONE,READY", "PAUSED,OPEN,WAITING", "PAUSED,EXPIRED,READY", "PAUSED,CHOSEN,READY", "PAUSED,CLOSED,READY",
        "RUNNING,NONE,READY", "RUNNING,OPEN,WAITING", "RUNNING,EXPIRED,READY", "RUNNING,CHOSEN,READY", "RUNNING,CLOSED,READY",
        "WAITING,NONE,READY", "WAITING,OPEN,READY", "WAITING,EXPIRED,READY", "WAITING,CHOSEN,READY", "WAITING,CLOSED,READY",
        "STOPPED,NONE,ENDED", "STOPPED,OPEN,ENDED", "STOPPED,EXPIRED,ENDED", "STOPPED,CHOSEN,ENDED", "STOPPED,CLOSED,ENDED",
        "FAILED,NONE,ENDED", "FAILED,OPEN,ENDED", "FAILED,EXPIRED,ENDED", "FAILED,CHOSEN,ENDED", "FAILED,CLOSED,ENDED"})
    @DisplayName("지금 하기가 보이면 눌렀을 때 실행 하나가 시작되고, 시작할 수 없으면 단추 대신 까닭을 보이며 늦게 누른 요청도 같은 까닭으로 거절한다")
    void shownButtonAlwaysStarts(String work, String left, String expected) throws Exception {
        deferred(true);
        leaveCard(left);
        if (!"PAUSED".equals(work)) {
            clock.advance(Duration.ofMinutes(1));
            Timestamp at = Timestamp.from(clock.instant());
            jdbc.update("update delegated_subtask set status = ?, updated_at = ? where id = ?", work, at, subtaskId);
            jdbc.update("update agent_execution set status = 'RUNNING', started_at = ?, finished_at = null where id = ? and ? = 'RUNNING'", at, currentRun(), work);
        }
        long before = runs();

        var shown = todo();

        assertThat(shown.paymentResumable()).isEqualTo("READY".equals(expected));
        assertThat(shown.paymentWorkEnded()).isEqualTo("ENDED".equals(expected));
        assertThat(shown.paymentWorkWaiting()).isEqualTo("WAITING".equals(expected));
        if (!shown.paymentResumable()) {
            var code = shown.paymentWorkEnded() ? ErrorCode.PAYMENT_WORK_ENDED : ErrorCode.PAYMENT_WORK_WAITING;
            assertThatThrownBy(this::resume).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
            assertThat(flow().phase()).as("결제는 할 일에 그대로 있다").isEqualTo(PaymentPhase.DEFERRED);
            assertThat(runs()).isEqualTo(before);
            return;
        }
        resume();
        if ("RUNNING".equals(work)) {
            // 돌던 실행이 끝나면 이어 간다
            endRun("SUCCEEDED", null);
        }
        scheduler.sweepOnce();
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(runs()).as("실행 하나가 시작된다").isEqualTo(before + 1);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
    }


    /** 앞 결제에 쓰지 않은 선택 카드가 남은 채 결제가 할 일에 있다. 거두기 전에 할 일로 돌아온 옛 결제가 이렇게 남는다. */
    private void leaveCard(String left) throws Exception {
        if ("NONE".equals(left)) {
            return;
        }
        PaymentFlow before = flow();
        AgentExecution caller = lookedUpAgain();
        if ("CHOSEN".equals(left)) {
            choose(caller);
        } else {
            assertThat(candidates.receive(caller, JSON.readTree(LISTING))).contains("사람이 고를 카드");
        }
        endRun("SUCCEEDED", null);
        if ("CHOSEN".equals(left) && !"PAUSED".equals(subtaskStatus())) {
            // 고른 카드는 바로 주문하는 실행을 시작한다
            endRun("SUCCEEDED", null);
        }
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        if ("CLOSED".equals(left)) {
            jdbc.update("update product_offer set status = 'CANCELLED' where public_id = ?", card().offerId());
        }
        if ("EXPIRED".equals(left)) {
            clock.advance(Duration.ofMinutes(31));
        }
        var root = actions.findPaymentRoots(user.id(), conversation).getFirst();
        codec.seal(root, before, clock.instant());
        actions.saveAndFlush(root);
    }


    /** "지금 하기" 로 두 내역에 주문이 없음을 확인했다. 비서가 새 카드를 띄울 차례다. */
    private AgentExecution lookedUpAgain() throws Exception {
        resume();
        allowPurchase();
        AgentExecution caller = executions.findById(currentRun()).orElseThrow();
        flows.report(user.id(), conversation, caller.id(), flow().lookup().lookupId(), PaymentReports.read(true, List.of(), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        return caller;
    }


    /** 구매를 부탁한 질문은 이 일을 맡긴 답의 실행이 갖는다. 이 테스트에는 그 실행이 없어 새 실행에 바로 적는다. */
    private void allowPurchase() {
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true,"
            + " question_message_id = (select purchase_question_id from delegated_subtask where id = ?) where id = ?", subtaskId, currentRun());
    }


    /** 새 카드에서 사람이 다시 골라 비서가 결제를 보낼 차례다. */
    private AgentExecution chosenAgain() throws Exception {
        AgentExecution caller = lookedUpAgain();
        choose(caller);
        return caller;
    }


    /** 하위 작업이 넘긴 결제 화면을 사람이 열지 않아 결제가 할 일로 내려갔다. */
    private void deferred(boolean sent) throws Exception {
        conversation = jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
        subtaskId = inSubtask();
        if (sent) {
            submit();
        } else {
            assertThat(paymentHandoffs.open(user.id(), currentRun(), "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
                new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 18900L)).opened()).isTrue();
        }
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        reminders.remind(now.plusSeconds(90));
        reminders.remind(now.plusSeconds(1800));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        clock.advance(Duration.ofMinutes(31));
    }


    private void resume() throws Exception {
        todos.resume(user.id(), todo().publicId());
        background.awaitIdle(Duration.ofSeconds(20));
    }


    private void close(boolean done) throws Exception {
        if (done) {
            followUps.done(user, todo().publicId());
        } else {
            followUps.drop(user, todo().publicId());
        }
        background.awaitIdle(Duration.ofSeconds(20));
    }


    private FollowUpSnapshot todo() {
        return followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).findFirst().orElseThrow();
    }


    /** 도는 실행의 끝을 적고 서버가 끝을 받게 한다. 테스트의 에이전트 실행기는 답을 돌려주지 않는다. */
    private void endRun(String status, String code) throws Exception {
        Long run = currentRun();
        clock.advance(Duration.ofMinutes(1));
        jdbc.update("update agent_execution set status = ?, error_code = ?, finished_at = ? where id = ?", status, code, Timestamp.from(clock.instant()), run);
        scheduler.onDelegationFinished(new DelegationFinished(conversation, run));
        background.awaitIdle(Duration.ofSeconds(20));
    }


    private Long currentRun() {
        return jdbc.queryForObject("select current_execution_id from delegated_subtask where id = ?", Long.class, subtaskId);
    }


    private long runs() {
        return jdbc.queryForObject("select count(*) from agent_execution where subtask_id = ?", Long.class, subtaskId);
    }


    private String subtaskStatus() {
        return jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtaskId);
    }


    private PaymentFlow flow() {
        return codec.open(actions.findPaymentRoots(user.id(), conversation).getFirst()).orElseThrow();
    }


    private long notices(String text) {
        return purchaseMessages.findByConversationIdOrderByIdAsc(conversation).stream().filter(row -> text.equals(row.content())).count();
    }


    /** 사람이 카드에서 고른 구매를 비서가 제출했고 결제사가 본인 인증을 요구했다. */
    private void submit() {
        linkPurchaseQuestion(session, true);
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true where hermes_session_id = ?", session);
        AgentExecution caller = owners.resolve(profile, session, session);
        jdbc.update("update delegated_subtask set purchase_question_id = ?, question_message_id = ?, purchase_scope = 'BUY' where id = ?",
            caller.questionMessageId(), caller.questionMessageId(), subtaskId);
        choose(caller);
        assertThat(click(caller, order(card()), true)).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
    }


    private void choose(AgentExecution caller) {
        choose(caller, false);
    }


    private void choose(AgentExecution caller, boolean changed) {
        String listing = changed ? LISTING.replace("컵", "접시").replace("cup", "plate").replace("18900", "25000") : LISTING;
        String item = changed ? "plate" : "cup";
        assertThat(candidates.receive(caller, JSON.readTree(listing))).contains("사람이 고를 카드");
        UUID id = card().offerId();
        assertThat(candidates.report(caller, JSON.valueToTree(preview(id, item, changed ? 25000 : 18900)))).contains("조건을 카드에");
        var paid = card().lastChoice().conditions().cards().getFirst();
        offers.commitChoice(user, id, 3, new LastChoice.Selection(item, List.of(), 1, 0, paid.id()), ChoiceIntent.BUY);
    }


    private static Order order(OfferView card) {
        return new Order(card.offerId(), card.lastChoice().revision(), "컵", "가게", List.of(), List.of(), 1, 0L, CARD, "집", 18900L, 18900L, true);
    }


    private OfferView card() {
        return offers.list(user, conversation).getLast();
    }


    private CheckoutReport preview(UUID id, String item, long amount) {
        var view = offers.preview(user, id, 1L, new LastChoice.Selection(item, List.of(), 1, 0, null));
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().stream().filter(line -> line.contains("lookupId")).findFirst().orElseThrow();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        return new CheckoutReport(id.toString(), data.path("lookupId").asString(), view.lastChoice().revision(), 0, 0, amount, amount, "집", 1,
            true, Math.max(20000, amount), amount, true, true, true, List.of(), List.of(new ReportedCard("가족카드", "1234")), List.of(new PointCombination(0, 0, amount)));
    }


    /** 비서가 주문서에서 읽어 알리는 조건이다. 도구에 넘길 때만 JSON 으로 바꾼다. */
    private record CheckoutReport(String offerId, String lookupId, long revision, long shippingKrw, long discountKrw, long orderSubtotalKrw,
        long orderTotalKrw, String destination, int quantity, boolean pointsSupported, long balanceKrw, long usableKrw, boolean cardsSupported,
        boolean ready, boolean orderSheet, List<String> options, List<ReportedCard> cards, List<PointCombination> combinations) {
    }

    private record ReportedCard(String issuer, String lastFour) {
    }

    private record PointCombination(long pointsKrw, long discountKrw, long orderTotalKrw) {
    }


    /** 주문서의 결제 단추를 눌렀다. {@code auth} 면 결제사의 인증 화면이 뜬다. */
    private boolean click(AgentExecution caller, Order order, boolean auth) {
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var gate = new BrowserPurchaseGrant(null, grants, tabs, acts, new McpBrowserTabDefinitions(), null, submissions, new BrowserToolSites());
        var actor = new McpCaller(user, caller, new McpCallContext(session, session, "call-1"));
        var read = new PageRead(PageReadStatus.OK, "example.org", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), false, "doc");
        var screen = new ScreenRead("tab", read, null, "https://example.org/checkout", "1");
        when(tabs.screenSince(actor.browserKey())).thenReturn(Optional.of(now));
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(screen);
        gate.remember(actor, gate.assignedRead(actor, screen, List.of(), null));
        when(acts.assigned(any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "tab"));
        var after = new PageRead(PageReadStatus.OK, "example.org", "결과", "", false, List.of(), false, "next", "", true, auth);
        return !gate.submit(actor, PageActScreen.seen(screen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> new ScreenRead(next, after, null), (before, opened) -> Optional.empty()).refused();
    }


    private Long inSubtask() {
        Timestamp at = Timestamp.from(clock.instant());
        String key = "returned-" + UUID.randomUUID();
        Map<String, Object> run = jdbc.queryForMap("select id, agent_id from agent_execution where hermes_session_id = ?", session);
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, current_execution_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', 'RUNNING', ?, ?, ?, ?, ?, ?, ?)",
            key, user.id(), conversation, run.get("agent_id"), at, at, session, session, run.get("id"), at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ? where id = ?", id, id);
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ? where id = ?", id, "delegation-" + id, run.get("id"));
        return id;
    }


    /** 같은 사용자가 주문이나 조회로 맡긴 다른 일이다. */
    private void otherWork(String name, String scope, String status) {
        Timestamp at = Timestamp.from(clock.instant());
        String key = "other-" + UUID.randomUUID();
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, purchase_scope, queued_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " select 0, 0, ?, user_id, conversation_id, agent_id, ?, '다른 일', '[]', ?, ?, ?, ?, ?, ?, ? from delegated_subtask where id = ?",
            key, name, status, scope, at, key, key, at, at, subtaskId);
        jdbc.update("update delegated_subtask set work_id = id where create_key = ?", key);
    }


    @ParameterizedTest(name = "보고 전 입력={0}")
    @ValueSource(strings = {"질문", "화면"})
    @DisplayName("재개한 구매의 조회 보고 전에는 새 답이나 화면 반환으로 한 번만 이어 가고 미보고 상태로 성공 종료하지 않는다")
    void resumeBeforeOrderReport(String kind) throws Exception {
        deferred(true);
        var attempt = flow().choice().attempts().getFirst().id();
        returnScreen(chosenAgain());
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        allowPurchase();
        Long run = currentRun();
        var caller = executions.findById(run).orElseThrow();
        clock.advance(Duration.ofSeconds(1));
        assertThat(submissions.checkOrders(caller, null)).contains("lookupId=");
        boolean question = "질문".equals(kind);
        if (question) {
            Boolean opened = new TransactionTemplate(transactionManager).execute(status -> askOpening.open(run, ORDER_QUESTION));
            assertThat(opened).isTrue();
        } else {
            screenApprovals.handOffScreen(user, run, "new-tab", HandoffNeed.UNEXPECTED_PAGE, "화면을 확인해 주세요", null, true);
        }
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        long before = runs();
        var inputs = new CopyOnWriteArrayList<String>();
        transport.willAnswer(command -> {
            inputs.add(command.input());
            return completedDelivery(command, "확인 중입니다.");
        });
        clock.advance(Duration.ofSeconds(1));
        if (question) {
            askAnswers.answer(user.id(), conversation, subtaskId, run, List.of(List.of("다른 주문이에요")));
        } else {
            var card = actions.findAll().stream().filter(row -> row.handoff() != null && "new-tab".equals(row.handoff().tab())).findFirst().orElseThrow();
            assertThat(handoffCards.close(card, false, HandoffOutcome.DONE)).isTrue();
            // 반환과 다음 실행의 시작이 같은 시각이면 반환이 다음 실행의 입력으로도 잡힌다.
            clock.advance(Duration.ofSeconds(1));
            scheduler.sweepOnce();
        }
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(inputs).hasSize(1);
        scheduler.requestResume(user.id(), subtaskId);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(inputs).singleElement().satisfies(input -> assertThat(input).containsOnlyOnce(question ? ": 다른 주문이에요" : HandoffNeed.UNEXPECTED_PAGE.done()));
        assertThat(runs()).isEqualTo(before + 1);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(flow().choice().attempts()).extracting(row -> row.id()).containsExactly(attempt);
        assertThat(actions.findPaymentRoots(user.id(), conversation)).hasSize(1);
    }


    @ParameterizedTest(name = "반환 전 주문 없음 확인={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("재개한 구매에서 화면을 돌려받은 뒤 새 조회를 생략하면 성공이나 중복 실행 없이 기다린다")
    void missingLookupAfterReturn(boolean earlier) throws Exception {
        deferred(true);
        var attempt = flow().choice().attempts().getFirst().id();
        var caller = chosenAgain();
        if (earlier) {
            returnScreen(caller);
            assertThat(checkedOrders(caller, List.of())).contains("주문 내역에 이 주문이 없다");
        }
        returnScreen(caller);
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        long before = runs();
        endRun("SUCCEEDED", null);
        scheduler.requestResume(user.id(), subtaskId);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(runs()).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from agent_execution where subtask_id = ? and asked_at is not null", Long.class, subtaskId)).isZero();
        assertThat(flow().choice().attempts()).extracting(row -> row.id()).containsExactly(attempt);
        clock.advance(Duration.ofMinutes(31));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).isTrue();
    }


    @Test
    @DisplayName("재개 후 화면을 돌려받고 조회 번호를 받은 뒤 보고 없이 끝나도 성공으로 닫지 않는다")
    void missingReportAfterReturn() throws Exception {
        deferred(true);
        var caller = chosenAgain();
        returnScreen(caller);
        assertThat(submissions.checkOrders(caller, null)).contains("lookupId=");
        assertThat(submissions.doubtfulOrders(caller)).isEmpty();
        long before = runs();
        endRun("SUCCEEDED", null);
        if ("RUNNING".equals(subtaskStatus())) {
            endRun("SUCCEEDED", null);
        }
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(runs()).isLessThanOrEqualTo(before + 1);
        // 보고 전에는 새로 승인한 카드의 기한까지 기다린다.
        clock.advance(Duration.ofMinutes(31));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).isTrue();
        assertThat(flow().choice().attempts()).hasSize(1);
    }


    @Test
    @DisplayName("화면 반환 뒤 이번 주문인지 판단하지 못한 내역을 보고하고 첫 질문을 생략해도 작업을 성공으로 끝내지 않는다")
    void missingQuestionAfterReport() throws Exception {
        deferred(true);
        AgentExecution caller = chosenAgain();
        checkReturnedScreen(caller);
        assertThat(submissions.doubtfulOrders(caller)).isPresent();
        long before = runs();
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(runs()).isEqualTo(before + 1);
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DEFERRED);
        assertThat(todo().paymentResumable()).isTrue();
        assertThat(flow().choice().attempts()).hasSize(1);
    }


    @ParameterizedTest(name = "번호 없이 쓴 답={0}")
    @ValueSource(strings = {"모두 다른 주문이에요", "내역을 다시 보여 주세요"})
    @DisplayName("재개 뒤 후속 실행이 연 질문에 글로 답하면 선택을 추정하지 않고 새 답만 한 번 전달해 다시 묻는다")
    void typedAfterDelayedQuestion(String text) throws Exception {
        deferred(true);
        var attempt = flow().choice().attempts().getFirst().id();
        checkReturnedScreen(chosenAgain());
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("RUNNING");
        allowPurchase();
        Long asking = currentRun();
        var caller = executions.findById(asking).orElseThrow();
        UUID check = openDoubt(caller);
        endRun("SUCCEEDED", null);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(currentRun()).isEqualTo(asking);
        assertThat(waits.of(subtaskId, caller.startedAt()).pending()).contains(check.toString());
        long before = runs();
        scheduler.requestResume(user.id(), subtaskId);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(runs()).isEqualTo(before);
        var inputs = new CopyOnWriteArrayList<String>();
        var repeated = new AtomicReference<UUID>();
        transport.willAnswer(command -> {
            inputs.add(command.input());
            allowPurchase();
            repeated.set(openDoubt(executions.findById(currentRun()).orElseThrow()));
            return completedDelivery(command, "확인 중입니다.");
        });
        clock.advance(Duration.ofSeconds(1));
        askAnswers.answer(user.id(), conversation, subtaskId, asking, List.of(List.of(text)));
        background.awaitIdle(Duration.ofSeconds(20));
        scheduler.requestResume(user.id(), subtaskId);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(storedAsks.pickedDoubt(subtaskId, check)).isEmpty();
        assertThat(inputs).singleElement().satisfies(input -> assertThat(input).containsOnlyOnce(": " + text).doesNotContain("사용자가 카드에서 고른 답이 아직 없다"));
        assertThat(repeated.get()).isEqualTo(check);
        assertThat(runs()).isEqualTo(before + 1);
        assertThat(subtaskStatus()).isEqualTo("PAUSED");
        assertThat(currentRun()).isNotEqualTo(asking);
        deliverAnswer(false);
        assertThat(subtaskStatus()).isEqualTo("SUCCEEDED");
        assertThat(storedAsks.pickedDoubt(subtaskId, check).orElseThrow().answer()).isEqualTo(OrderDoubt.Answer.SAME);
        assertThat(flow().choice().attempts()).extracting(row -> row.id()).containsExactly(attempt);
        assertThat(actions.findPaymentRoots(user.id(), conversation)).hasSize(1);
    }
}
