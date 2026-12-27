package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/** 비서가 하위 작업에서 결제를 보내 결제사의 인증 화면을 사람에게 넘긴 상태를 만든다. */
abstract class SubmittedPurchaseTestBase extends FinancialConnectorTestBase {
    private static final LastChoice.Selection CUP = new LastChoice.Selection("cup", List.of(), 1, 0, null);
    private static final String CARD = "가족카드 •••• 1234";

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
    protected Long conversation;
    protected Long subtaskId;


    @BeforeEach
    void startSubtask() {
        conversation = jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
        subtaskId = inSubtask();
    }


    @AfterEach
    void cleanup() {
        jdbc.update("delete from product_offer where user_id = ?", user.id());
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
    }


    /** 사람이 카드에서 고른 구매를 비서가 제출했고 결제사가 본인 인증을 요구했다. */
    protected void submit() {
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
    }


    protected OfferView card() {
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


    protected Long inSubtask() {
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
