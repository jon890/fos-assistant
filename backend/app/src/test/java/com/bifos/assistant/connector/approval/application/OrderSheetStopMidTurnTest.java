package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.testsupport.PaymentReports;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 답이 도는 중 주문서 카드를 그만두면 그 답이 사실을 받는지, 받지 못했을 때만 마무리 답이 한 번 나오는지 본다(mid-turn-message 설계의 「카드에서 그만둔 일 알리기」).
 *
 * <p>카드를 띄운 답은 turn 잠금과 루트 run, 실행 중인 도구 하나만 만들어 흉내 낸다. 마무리 답은 실제 서비스가 대역 Hermes 로 돌린다.
 */
class OrderSheetStopMidTurnTest extends ProductOfferTestBase {

    private static final String STOP_NOTICE = "결제는 하지 않고 그만뒀어요.";
    private static final String STOP_FACT = "사용자가 카드에서 결제하지 않고 이 일을 그만뒀어요.";
    private static final String STOP_REPLY = "알겠어요. 필요하면 다시 말해 주세요.";

    @Autowired
    TurnSteers steers;
    @Autowired
    HermesRunsClient runsClient;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;

    private TurnHandle running;


    @BeforeEach
    void prepareRun() {
        stub().reset();
        stub().willReturn(HermesRunResult.of("run-reply", "session-reply", "completed", STOP_REPLY, "model", "provider", TokenUsage.empty()));
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return null;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
    }


    @AfterEach
    void closeRun() throws InterruptedException {
        if (running != null) {
            turns.close(running);
        }
        background.awaitIdle(Duration.ofSeconds(10));
        stub().reset();
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
    }


    @Test
    @DisplayName("답이 도구를 실행하는 중 그만두면 도는 실행에 사실을 한 번 전하고 마무리 답을 또 내지 않는다")
    void tellsRunningAnswerOnce() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");

        assertThat(stop(sheet)).isEqualTo(HandoffCloseResult.STOPPED);
        assertThat(stop(sheet)).as("두 번 누름").isEqualTo(HandoffCloseResult.ALREADY_CLOSED);

        assertThat(stub().steered()).singleElement().satisfies(sent -> {
            assertThat(sent.runId()).isEqualTo("run-1");
            assertThat(sent.text()).contains(STOP_FACT).doesNotContain("두유", "가게", "\n");
        });
        endAnswer(null);
        assertThat(stub().received()).as("마무리 답을 열지 않는다").isEmpty();
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
        assertThat(rows()).as("사용자 말풍선을 만들지 않는다").noneMatch(row -> row.steerState() != null);
        assertThat(paymentHandoffs.open(user.id(), origin(), "TAB7", PaymentHandoffs.Stage.ORDER_SHEET, null).opened())
            .as("그만둔 주문서는 다시 넘기지 않는다").isFalse();
    }


    @Test
    @DisplayName("도구가 끝나고 첫 글자가 오기 전이면 도는 실행에 보내지 않고 답이 닫힌 뒤 마무리 답을 한 번만 낸다")
    void repliesOnceBeforeFirstLetter() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");
        steers.observed(running, toolEvent(RunEventKind.TOOL_COMPLETED));

        assertHeldUntilAnswerEnds(sheet);
    }


    @Test
    @DisplayName("사건 스트림이 끊겨 도구가 도는지 모르면 보내지 않고 답이 닫힌 뒤 마무리 답을 한 번만 낸다")
    void repliesOnceWhenStreamIsLost() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");
        steers.observationEnded(running);

        assertHeldUntilAnswerEnds(sheet);
    }


    private void assertHeldUntilAnswerEnds(ConnectorAction sheet) throws InterruptedException {
        stop(sheet);
        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).as("답이 도는 동안에는 열지 않는다").isEmpty();

        endAnswer(null);

        assertStopReplyOnce();
        assertThat(contents(MessageRole.ASSISTANT)).as("쓰던 답도 남는다").contains("주문서를 띄웠어요.");
        assertThat(paymentHandoffs.open(user.id(), origin(), "TAB7", PaymentHandoffs.Stage.ORDER_SHEET, null).opened()).isFalse();
        assertThat(phaseOf(sheet)).isEqualTo(PaymentPhase.STOPPED);
    }


    @Test
    @DisplayName("서버가 다시 뜬 뒤 다시 붙은 답에서 중지 요청 중 그만두면, 정상으로 닫힐 때만 마무리 답을 한 번 낸다")
    void decidesAtCloseForReattachedAnswer() throws Exception {
        ConnectorAction first = openSheet("TAB7");
        ConnectorAction second = openSheet("TAB8", "김치");
        reattachAnswer();
        turns.cancel(running);
        stop(first);
        assertThat(stub().received()).as("닫히기 전에는 열지 않는다").isEmpty();
        turns.markStopped(running);
        closeAnswer();
        assertThat(stub().received()).as("멈춘 답에는 마무리 답을 열지 않는다").isEmpty();

        reattachAnswer();
        turns.cancel(running);
        stop(second);
        messages.saveAndFlush(ChatMessage.fromAssistant(conversationId(), "주문서를 띄웠어요.", null, clock.instant()));
        closeAnswer();

        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).as("마무리 답은 한 번이다").singleElement()
            .satisfies(command -> assertThat(command.input()).contains(STOP_FACT));
    }


    private void reattachAnswer() {
        running = turns.openRecovered(user.id(), conversationId());
        turns.rekey(running, origin());
    }


    @Test
    @DisplayName("한 답이 주문서를 둘 띄웠으면 몇 번째 것을 그만뒀는지 전하고 다른 주문서는 그대로 둔다")
    void tellsWhichSheetStopped() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction first = openSheet("TAB7");
        ConnectorAction second = openSheet("TAB8", "김치");

        stop(second);

        assertThat(stub().steered()).singleElement()
            .satisfies(sent -> assertThat(sent.text()).contains(STOP_FACT, "주문서 2개 중 2번째").doesNotContain("김치", "가게", "\n"));
        assertThat(phaseOf(first)).isNotEqualTo(PaymentPhase.STOPPED);
        endAnswer(null);
    }


    @Test
    @DisplayName("도는 실행이 거절하면 답이 닫힌 뒤 마무리 답을 한 번만 낸다")
    void repliesOnceWhenRejected() throws Exception {
        stub().willSteer(SteerOutcome.REJECTED);
        startAnswer(conversationId(), origin());
        stop(openSheet("TAB7"));

        endAnswer(null);

        assertStopReplyOnce();
    }


    @Test
    @DisplayName("답이 정리까지 마치고 닫히기 직전에 그만둬도 마무리 답을 한 번만 낸다")
    void repliesOnceBetweenSettleAndClose() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");
        settleAnswer(null);

        stop(sheet);
        assertThat(stub().steered()).isEmpty();
        closeAnswer();

        assertStopReplyOnce();
    }


    @Test
    @DisplayName("전달됐는지 모르면 답이 두 번 나오지 않게 알림 줄만 남긴다")
    void leavesNoticeWhenUnknown() throws Exception {
        stub().willSteer(SteerOutcome.UNKNOWN);
        startAnswer(conversationId(), origin());
        stop(openSheet("TAB7"));

        endAnswer(null);

        assertThat(stub().received()).isEmpty();
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
    }


    @Test
    @DisplayName("답이 끝난 뒤에 그만두면 전처럼 알림 줄만 남긴다")
    void keepsNoticeAfterAnswerEnded() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");
        endAnswer(null);

        assertThat(stop(sheet)).isEqualTo(HandoffCloseResult.STOPPED);
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).isEmpty();
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
    }


    @Test
    @DisplayName("하위 작업이 띄운 주문서는 그 하위 작업만 그만두고 도는 답에 알리지 않는다")
    void subtaskCardStopsOnlySubtask() throws Exception {
        startAnswer(conversationId(), origin());
        Long subtask = purchaseSubtask();
        ConnectorAction sheet = openSheet("TAB7");

        assertThat(stop(sheet)).isEqualTo(HandoffCloseResult.STOPPED);
        endAnswer(null);

        assertThat(jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtask)).isEqualTo("STOPPED");
        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).isEmpty();
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
    }


    @Test
    @DisplayName("다른 대화에서 답이 돌면 그 답에 알리지 않는다")
    void doesNotTellOtherConversation() throws Exception {
        ConnectorAction sheet = openSheet("TAB7");
        Long agent = jdbc.queryForObject("select agent_id from agent_execution where id = ?", Long.class, origin());
        Long other = conversations.saveAndFlush(Conversation.startedBy(user.id(), "다른 대화", agent, now)).id();
        startAnswer(other, Long.MAX_VALUE);

        assertThat(stop(sheet)).isEqualTo(HandoffCloseResult.STOPPED);
        endAnswer(null);

        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(other)).extracting(ChatMessage::role).doesNotContain(MessageRole.SYSTEM);
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
    }


    @Test
    @DisplayName("같은 대화에서 다른 질문의 답이 돌면 그 답에 알리지 않는다")
    void doesNotTellOtherQuestion() throws Exception {
        ConnectorAction sheet = openSheet("TAB7");
        startAnswer(conversationId(), Long.MAX_VALUE);

        stop(sheet);
        endAnswer(null);

        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("이미 결제된 카드를 그만두려 해도 결제 상태를 바꾸지 않고 도는 답에 알리지 않는다")
    void paidCardStaysPaid() throws Exception {
        startAnswer(conversationId(), origin());
        ConnectorAction sheet = openSheet("TAB7");
        // 완료 화면을 보지 못해 주문 내역에서 결제를 확인한다
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(paymentScreens).judge(any(), any(), any(), any(), any());
        handoffButtons.close(user, conversationId(), sheet.publicId(), HandoffCloseOutcome.DONE);
        PaymentFlow lookup = flowOf(sheet);
        judgeOrdersAs("FOUND");
        paymentHandoffs.report(user.id(), origin(), lookup.lookup().lookupId(), PaymentReports.handed(true,
            List.of(new PaymentHandoffs.Line("두유", 18900L, 2, lookup.orderSince(), null, "ORDERS", "주문접수"))));
        assertThat(phaseOf(sheet)).isEqualTo(PaymentPhase.DONE);

        assertThat(stop(sheet)).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);
        endAnswer(null);

        assertThat(phaseOf(sheet)).isEqualTo(PaymentPhase.DONE);
        assertThat(stub().steered()).isEmpty();
        assertThat(stub().received()).isEmpty();
        assertThat(contents(MessageRole.SYSTEM)).doesNotContain(STOP_NOTICE);
    }


    @ParameterizedTest(name = "둘째 카드={0}")
    @EnumSource(value = HandoffCloseOutcome.class, names = {"DONE", "STOP"})
    @DisplayName("첫 결제를 확인하기 전에 도는 답이 둘째 결제를 넘기고 끝나면, 둘째 카드를 닫은 뒤에 첫 결제의 확인을 한 번 연다")
    void checksFirstPaymentAfterSecondCardCloses(HandoffCloseOutcome outcome) throws Exception {
        browserRunning();
        doCallRealMethod().when(continuations).request(any(), any());
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(paymentScreens).judge(any(), any(), any(), any(), any());
        startAnswer(conversationId(), origin());
        ConnectorAction first = openSheet("TAB7");
        assertThat(handoffButtons.close(user, conversationId(), first.publicId(), HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.CHECKING);
        assertThat(phaseOf(first)).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(paymentHandoffs.open(user.id(), origin(), "TAB8", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 5000L, true)).opened()).isTrue();
        ConnectorAction second = actions.findAll().stream().filter(row -> row.handoff() != null && "TAB8".equals(row.handoff().tab())).findFirst().orElseThrow();

        endAnswer(null);
        assertThat(checks()).as("둘째 카드가 열려 있어 읽지 못한다").isEmpty();

        handoffButtons.close(user, conversationId(), second.publicId(), outcome);
        background.awaitIdle(Duration.ofSeconds(10));

        String firstId = flowOf(first).lookup().lookupId().toString();
        assertThat(checks()).as("첫 결제부터, 한 번만 연다").hasSize(outcome == HandoffCloseOutcome.DONE ? 2 : 1)
            .first().satisfies(input -> assertThat(input).contains(firstId));
        assertThat(checks()).filteredOn(input -> input.contains(firstId)).hasSize(1);
    }


    /** 비서에게 시킨 결제 내역 확인의 글이다. */
    private List<String> checks() {
        return stub().received().stream().map(command -> command.input()).filter(input -> input.contains("[결제 확인]")).toList();
    }


    /** 알림 줄 하나와 비서의 마무리 답 하나만 남고, 마무리 답은 그만둔 사실을 받았다. */
    private void assertStopReplyOnce() {
        assertThat(stub().received()).singleElement().satisfies(command -> assertThat(command.input()).contains(STOP_FACT));
        assertThat(contents(MessageRole.ASSISTANT)).containsOnlyOnce(STOP_REPLY);
        assertThat(contents(MessageRole.SYSTEM)).containsExactly(STOP_NOTICE);
        assertThat(turns.findByConversation(conversationId())).isEmpty();
    }


    private void startAnswer(Long conversationId, Long root) {
        running = turns.open(user.id(), conversationId);
        turns.rekey(running, root);
        turns.markIntent(running, new TurnIntent.Fresh(List.of()));
        steers.turnStarted(running, root);
        turns.trackRootRun(root, new RuntimeTarget(RuntimeKind.HERMES, "http://localhost", profile), "run-1");
        steers.observed(running, toolEvent(RunEventKind.TOOL_STARTED));
    }


    /** 답이 부른 도구 하나의 사건이다. */
    private static RunEvent toolEvent(RunEventKind kind) {
        return new RunEvent(kind, null, "tool", null, null, null, null, null, null, null, null, null, null, null, null, null, null, "call-1");
    }


    private void endAnswer(String pendingSteer) throws InterruptedException {
        settleAnswer(pendingSteer);
        closeAnswer();
    }


    /** 답을 저장하고 run 의 결과로 정리한다. 대화 잠금은 아직 쥔다. */
    private void settleAnswer(String pendingSteer) {
        messages.saveAndFlush(ChatMessage.fromAssistant(running.getConversationId(), "주문서를 띄웠어요.", null, clock.instant()));
        steers.runEnded(running, new RunResult("run-1", session, RunOutcome.SUCCEEDED, "completed", "주문서를 띄웠어요.", "model", "provider", null, null,
            null, pendingSteer, true, false));
        steers.turnEnded(running, running.getConversationId());
    }


    private void closeAnswer() throws InterruptedException {
        turns.close(running);
        running = null;
        background.awaitIdle(Duration.ofSeconds(10));
    }


    private HandoffCloseResult stop(ConnectorAction sheet) {
        return handoffButtons.close(user, conversationId(), sheet.publicId(), HandoffCloseOutcome.STOP);
    }


    private ConnectorAction openSheet(String tab) {
        return openSheet(tab, "두유");
    }


    private ConnectorAction openSheet(String tab, String item) {
        var opened = paymentHandoffs.open(user.id(), origin(), tab, PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", item, List.of("빨강"), 2, 18900L));
        assertThat(opened.opened()).isTrue();
        return actions.findAll().stream().filter(row -> row.handoff() != null && tab.equals(row.handoff().tab())).findFirst().orElseThrow();
    }


    private PaymentFlow flowOf(ConnectorAction sheet) {
        var row = actions.findByPublicId(sheet.publicId()).orElseThrow();
        return codec.open(actions.findById(row.paymentRootId()).orElseThrow()).orElseThrow();
    }


    private PaymentPhase phaseOf(ConnectorAction sheet) {
        return flowOf(sheet).phase();
    }


    private Long purchaseSubtask() {
        String key = "payment-test-" + UUID.randomUUID();
        Timestamp at = Timestamp.from(clock.instant());
        Long agent = jdbc.queryForObject("select agent_id from agent_execution where id = ?", Long.class, origin());
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', 'PAUSED', ?, ?, ?, ?, ?, ?)", key, user.id(), conversationId(), agent, at, at, key,
            key, at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ?, current_execution_id = ? where id = ?", id, origin(), id);
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ? where id = ?", id, "delegation-" + id, origin());
        return id;
    }


    private Long origin() {
        return jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
    }


    private List<ChatMessage> rows() {
        return messages.findByConversationIdOrderByIdAsc(conversationId());
    }


    private List<String> contents(MessageRole role) {
        return rows().stream().filter(row -> row.role() == role).map(ChatMessage::content).toList();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)runsClient;
    }
}
