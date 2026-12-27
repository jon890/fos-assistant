package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.application.PaymentHandoffReminders;
import com.bifos.assistant.connector.payment.application.PaymentTodos;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.FollowUpService;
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
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/** 결제 할 일의 "지금 하기" 로 이어 간 실행이 실패했을 때 결제가 할 일로 돌아오고 다시 이어 갈 수 있는지 본다. */
class ReturnedPaymentTodoTest extends FinancialConnectorTestBase {
    private static final LastChoice.Selection CUP = new LastChoice.Selection("cup", List.of(), 1, 0, null);
    private static final String CARD = "가족카드 •••• 1234";
    private static final String AGAIN = "할 일의 \"지금 하기\" 를 누르면 주문 내역부터 다시 확인해요.";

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
    PaymentHandoffReminders reminders;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    FollowUpService followUps;
    @Autowired
    TrackingBackgroundTasks background;
    private Long conversation;
    private Long subtaskId;


    @AfterEach
    void cleanup() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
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


    @ParameterizedTest(name = "끝냄={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("내역 확인이 실패해 할 일로 돌아온 결제는 사용자가 끝냄이나 그만둠으로 닫을 수 있다")
    void returnedPaymentCanBeClosed(boolean done) throws Exception {
        deferred(true);
        resume();
        endRun("FAILED", "FAILED");

        close(done);

        assertThat(flow().phase()).isEqualTo(done ? PaymentPhase.TODO_DONE : PaymentPhase.STOPPED);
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
    @DisplayName("맡을 에이전트를 쓸 수 없어 내역 확인을 시작하지 못해도 결제를 할 일로 돌리고 작업을 끝내지 않는다")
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
        assertThat(notices("오류가 나서 결제를 이어 가지 못하고 할 일로 돌려 뒀어요. " + AGAIN)).isEqualTo(1);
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
        jdbc.update("update delegated_subtask set purchase_question_id = ?, purchase_scope = 'BUY' where id = ?", caller.questionMessageId(), subtaskId);
        assertThat(candidates.receive(caller, JSON.readTree("""
            {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,"options":[]}]}
            """))).contains("사람이 고를 카드");
        UUID id = card().offerId();
        assertThat(candidates.report(caller, preview(id))).contains("조건을 카드에");
        var paid = card().lastChoice().conditions().cards().getFirst();
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, paid.id()), ChoiceIntent.BUY);
        assertThat(click(caller, new Order(id, card().lastChoice().revision(), "컵", "가게", List.of(), List.of(), 1, 0L, CARD, "집", 18900L, 18900L, true))).isTrue();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
    }


    private OfferView card() {
        return offers.list(user, conversation).getFirst();
    }


    private ObjectNode preview(UUID id) {
        var view = offers.preview(user, id, 1L, CUP);
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().stream().filter(line -> line.contains("lookupId")).findFirst().orElseThrow();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", view.lastChoice().revision().longValue()).put("shippingKrw", 0).put("discountKrw", 0)
            .put("orderSubtotalKrw", 18900).put("orderTotalKrw", 18900).put("destination", "집").put("quantity", 1)
            .put("pointsSupported", true).put("balanceKrw", 20000).put("usableKrw", 18900).put("cardsSupported", true).put("ready", true)
            .put("orderSheet", true);
        report.putArray("options");
        report.putArray("cards").add(JSON.createObjectNode().put("issuer", "가족카드").put("lastFour", "1234"));
        report.putArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 0).put("orderTotalKrw", 18900);
        return report;
    }


    /** 주문서의 결제 단추를 누르니 결제사의 인증 화면이 떴다. */
    private boolean click(AgentExecution caller, Order order) {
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
        var after = new PageRead(PageReadStatus.OK, "example.org", "결과", "", false, List.of(), false, "next", "", true, true);
        return !gate.submit(actor, PageActScreen.seen(screen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> new ScreenRead(next, after, null)).refused();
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
}
