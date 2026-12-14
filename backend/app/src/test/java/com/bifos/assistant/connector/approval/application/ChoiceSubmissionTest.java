package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.application.port.SubtaskWaits;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 카드와 결제 저장소를 쓰고, 격리한 브라우저 대역에 도착한 클릭만 센다. */
class ChoiceSubmissionTest extends FinancialConnectorTestBase {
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
    PaymentFlowCodec codec;
    private Long subtaskId;
    private AgentExecution caller;
    private UUID id;
    private final AtomicInteger clicks = new AtomicInteger();
    private static final LastChoice.Selection CUP = new LastChoice.Selection("cup", List.of(), 1, 0, null);
    private static final String CARD = "가족카드 •••• 1234";


    @BeforeEach
    void start() {
        linkPurchaseQuestion(session);
        subtaskId = inSubtask("RUNNING");
        caller = withChoice("BUY");
        id = openChoice(caller);
    }


    @AfterEach
    void cleanup() {
        if (user != null) {
            jdbc.update("delete from product_offer where user_id = ?", user.id());
            jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
            jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
        }
    }


    private void choose(long points) {
        assertThat(candidates.report(caller, preview(id, 1))).contains("조건을 카드에");
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, points, points == 18900 ? null : card.id()), ChoiceIntent.BUY);
    }


    private Order order(String product, long points, long total, boolean verify) {
        return new Order(id, onlyCard().lastChoice().revision(), product, "가게", List.of(), 1, points, points == 18900 ? null : CARD, "집", total, total - points, verify);
    }


    private PaymentFlow flow() {
        var root = actions.findPaymentRoots(user.id(), conversationId()).getFirst();
        return codec.open(root).orElseThrow();
    }


    private boolean click(Order order, boolean auth) {
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var gate = new BrowserPurchaseGrant(null, grants, tabs, acts, new McpBrowserTabDefinitions(), submissions);
        var actor = new McpCaller(user, caller, new McpCallContext(session, session, "call-1"));
        var read = new PageRead(PageReadStatus.OK, "example.org", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제", "delegatable", true)), false, "doc");
        var screen = new ScreenRead("tab", read, null, "https://example.org/checkout", "1");
        when(tabs.screenSince(user.id())).thenReturn(Optional.of(now));
        when(tabs.readAssigned(any(), any(), any(), any(), any())).thenReturn(screen);
        gate.remember(actor, gate.assignedRead(actor, screen, List.of()));
        when(acts.assigned(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            assertThat(flow().phase()).isEqualTo(PaymentPhase.RESUBMITTING);
            clicks.incrementAndGet();
            return new PageActResult(PageActStatus.DONE, 1, "tab");
        });
        var after = new PageRead(PageReadStatus.OK, "example.org", "결과", "", false, List.of(), false, "next", true, "", true, auth);
        return !gate.submit(actor, PageActScreen.seen(screen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> new ScreenRead(next, after, null)).refused();
    }


    @Test
    @DisplayName("선택 전과 다른 상품은 한 번도 누르지 않고 포인트 일부 사용은 제출을 기록한 뒤 한 번만 누른다")
    void comparesBeforeClick() {
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        choose(2000);
        assertThatThrownBy(() -> click(order("접시", 2000, 18900, false), false)).isInstanceOf(ApiException.class);
        assertThat(clicks).hasValue(0);
        assertThat(click(order("컵", 2000, 18900, false), false)).isTrue();
        assertThat(click(order("컵", 2000, 18900, false), false)).isFalse();
        assertThat(clicks).hasValue(1);
        assertThat(flow().choice().current().chargeKrw()).isEqualTo(16900);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
    }


    @Test
    @DisplayName("포인트 전액 사용은 카드 없이 한 번만 누르고 인증 화면을 같은 결제 묶음에 붙인다")
    void fullPoints() {
        choose(18900);
        assertThat(click(order("컵", 18900, 18900, true), true)).isTrue();
        assertThat(flow().choice().current().chargeKrw()).isZero();
        assertThat(flow().phase()).isEqualTo(PaymentPhase.HANDED);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("즉시 결제에서 인상 뒤 다시 오르면 또 확인받고 거절하면 제출하지 않는다")
    void immediateIncrease() {
        choose(0);
        assertThat(click(order("컵", 0, 19400, false), false)).isFalse();
        offers.confirmPrice(user, id, 5, true);
        assertThat(click(order("컵", 0, 19500, false), false)).isFalse();
        offers.confirmPrice(user, id, 7, false);
        assertThat(click(order("컵", 0, 19500, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("인증에서 확정할 수 있는 인상은 앞뒤 금액을 저장하고 한 번 누른다")
    void increaseWithAuthentication() {
        choose(0);
        assertThat(click(order("컵", 0, 19400, true), true)).isTrue();
        assertThat(onlyCard().lastChoice().change()).isNotNull();
        assertThat(flow().choice().current().orderTotalKrw()).isEqualTo(19400);
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("즉시 결제에서 금액이 내려가면 안내를 저장한 뒤 한 번 누른다")
    void decrease() {
        choose(0);
        assertThat(click(order("컵", 0, 18400, false), false)).isTrue();
        assertThat(onlyCard().lastChoice().change()).isNotNull();
        assertThat(flow().choice().current().orderTotalKrw()).isEqualTo(18400);
        assertThat(clicks).hasValue(1);
    }


    private AgentExecution withChoice(String scope) {
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true where hermes_session_id = ?", session);
        var caller = owners.resolve(profile, session, session);
        jdbc.update("update delegated_subtask set purchase_question_id = ?, purchase_scope = ?, status = 'RUNNING' where id = ?",
            caller.questionMessageId(), scope, subtaskId);
        return caller;
    }


    private static JsonNode cupListing() {
        return JSON.readTree("""
            {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,"options":[]}]}
            """);
    }


    private UUID openChoice(AgentExecution caller) {
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        return onlyCard().offerId();
    }


    private ObjectNode preview(UUID id, long revision) {
        var view = offers.preview(user, id, revision, CUP);
        assertThat(view.lastChoice().loading()).isTrue();
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().getFirst();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", view.lastChoice().revision().longValue()).put("shippingKrw", 0).put("discountKrw", 0).put("destination", "집")
            .put("pointsSupported", true).put("balanceKrw", 20000).put("usableKrw", 18900).put("cardsSupported", true).put("ready", true);
        report.putArray("cards").add(JSON.createObjectNode().put("issuer", "가족카드").put("lastFour", "1234"));
        return report;
    }


    private OfferView onlyCard() {
        var found = offers.list(user, conversationId());
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private Long conversationId() {
        return jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
    }


    private Long inSubtask(String status) {
        Timestamp at = Timestamp.from(clock.instant());
        String key = "offer-subtask-" + UUID.randomUUID();
        Long conversation = conversationId();
        Long agent = jdbc.queryForObject("select agent_id from agent_execution where hermes_session_id = ?", Long.class, session);
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', ?, ?, ?, ?, ?, ?, ?)",
            key, user.id(), conversation, agent, status, at, at, session, session, at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ? where id = ?", id, id);
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ? where hermes_session_id = ?", id, "delegation-" + id,
            session);
        attachExecution(id, session);
        return id;
    }


    private void attachExecution(Long id, String executionSession) {
        Long execution = jdbc.queryForObject("select id from agent_execution where hermes_session_id = ?", Long.class, executionSession);
        jdbc.update("update delegated_subtask set current_execution_id = ? where id = ?", execution, id);
    }

}
