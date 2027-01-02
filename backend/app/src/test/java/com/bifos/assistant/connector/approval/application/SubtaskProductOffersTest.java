package com.bifos.assistant.connector.approval.application;

import java.util.concurrent.TimeoutException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.connector.action.application.port.LoginCardChoices;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionClaims;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionClaimInput;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.JsonNode;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import static org.mockito.Mockito.when;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.shared.contract.common.LastChoiceView;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalStatus;
import com.bifos.assistant.shared.contract.common.PurchaseChoiceGroup;
import com.bifos.assistant.shared.contract.common.PurchaseChoiceOption;
import com.bifos.assistant.shared.contract.common.PurchaseFact;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStatusTool;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStatusArguments;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/**
 * 하위 작업이 띄운 상품 고르기 카드를 그 하위 작업의 기다림으로 읽는지 공개 진입점(정책 판정, 카드 서비스, 기다림 port, 카드 응답)으로 본다
 * (docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」, 스펙 REQ14, REQ15).
 *
 * <p>대역 토스 플러그인의 읽기 도구 하나를 카드 도구로 바꾼 선언을 쓴다({@link ProductOffersTest#offered}). 카드를 띄운 실행에 하위 작업 줄을 붙여
 * 하위 작업 실행으로 만든다.
 */
class SubtaskProductOffersTest extends FinancialConnectorTestBase {
    @Autowired
    PurchasePreparationGrants preparation;
    @Autowired
    SubtaskOfferWaits offerWaits;
    @Autowired
    ConnectorPolicyService publicPolicy;
    @Autowired
    ProductOffers offers;
    @Autowired
    ConnectorCatalogCache cache;
    @Autowired
    SubtaskWaits waits;
    @Autowired
    WorkViews works;
    @Autowired
    DelegatedTaskCards cards;
    @Autowired
    TrackingBackgroundTasks background;
    @Autowired
    SubtaskScheduler scheduler;
    @Autowired
    ConnectorApprovalResume resumes;
    @Autowired
    SessionOwnerResolver owners;
    @Autowired
    OfferApprovals offerApprovals;
    @Autowired
    HandoffButtons buttons;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    ConnectorHandoffs handoffs;
    @Autowired
    ConnectorExecutionClaims claims;
    /** 담당이 고른 값을 쓸 수 없어 카드를 열어 둔 답과 판매처가 최종 결제 승인을 쓰지 못해 버린 답이다({@code ProductOfferIntakeService}). */
    static final String PICK_UNUSABLE = "고른 값이 카드에 없어 사람이 고르게 카드를 열어 두었다.";
    static final String PICK = "{\"seller_url\":\"" + ProductOffersTest.SELLER_URL
        + "\",\"options\":{\"색상\":\"빨강\"},\"quantity\":2,\"reason\":\"delegated\"}";
    ObjectNode offer;
    final AtomicInteger offerCalls = new AtomicInteger();
    /** 플러그인 카드 도구와 준비 대역이 마지막으로 받은 인자다. */
    final AtomicReference<String> offerArgs = new AtomicReference<>();
    Long subtaskId;

    @Autowired
    PurchaseCandidates candidates;
    @Autowired
    LastChoiceOffers lastChoices;
    @Autowired
    McpAgentStatusTool statusTool;
    @Autowired
    LoginCardReopens loginReopens;
    @Autowired
    LoginCardExpirySweep expirySweep;
    @Autowired
    LoginCardChoices loginChoices;
    @Autowired
    PlatformTransactionManager transactionManager;
    private static final LastChoice.Selection CUP = new LastChoice.Selection("cup", List.of(), 1, 0, null);


    @Test
    @DisplayName("옛 카탈로그와 설치가 남아 있어도 쇼핑 카드 선택과 도구 호출을 거절한다")
    void staleShoppingCatalogCannotChooseOfferOrCallTool() {
        showCard(UUID.randomUUID().toString());
        UUID card = onlyCard().offerId();
        String removed = "naver-shopping";
        jdbc.update("update product_offer set connector_id = ? where user_id = ?", removed, user.id());
        jdbc.update("update connector_connection set connector_id = ? where id = ?", removed, connectionId);
        jdbc.update("update agent_connector_binding set mcp_server = ? where id = ?", removed, bindingId);
        var oldManifest = new ConnectorManifest(removed, "네이버 쇼핑", "", List.of(), "find_products", removed, 2,
            List.of(new ConnectorTool("find_products", "READ", "none", null, null)));
        when(hermes.readCatalog()).thenReturn(List.of(oldManifest));
        resetCache();

        assertThatThrownBy(() -> offers.choose(user, card, new OfferChoice(0, Map.of("색상", "빨강"), 1)))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND));
        assertThat(storedStatus(card)).isEqualTo("OPEN");
        var decision = publicPolicy.decide(profile, session, session, UUID.randomUUID().toString(),
            "mcp__naver_shopping__find_products", "find_products", "{}");
        assertThat(decision.allowed()).isFalse();
        assertThat(decision.actionId()).isNull();
        assertThat(decision.message()).contains("접수가 끝났어요");
    }


    @Test
    @DisplayName("범용 후보는 한 장만 열고 이전 미리 읽기와 중복 보고를 버리며 마지막 선택 뒤에도 결제를 제출하지 않는다")
    void choiceFollowsLatestPreview() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        assertThat(openChoice(caller)).isEqualTo(id);
        long messages = messageCount();
        var first = preview(id, 1);
        var latest = preview(id, 2);
        assertThat(candidates.report(caller, first)).contains("조회만");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
        assertThat(candidates.report(caller, latest)).contains("조건을 카드에", "ask_user 로 또 묻지 않는다");
        assertThat(candidates.report(caller, latest)).contains("조회만");
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        assertThat(card.label()).isEqualTo("가족카드 •••• 1234");
        var selection = new LastChoice.Selection("cup", List.of(), 1, 2000, card.id());
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of(), 1))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> offers.commitChoice(user, id, 3, selection, ChoiceIntent.BUY)).isInstanceOf(ApiException.class);
        var chosen = offers.commitChoice(user, id, 4, selection, ChoiceIntent.BUY);
        assertThat(chosen.lastChoice().chargeKrw()).isEqualTo(16900);
        assertThat(chosen.choice()).isNull();
        assertThat(chosen.purchaseApproval()).isNull();
        assertThatThrownBy(() -> offers.commitChoice(user, id, 4, selection, ChoiceIntent.BUY)).isInstanceOf(ApiException.class);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains("16900", "제출하지 않는다").doesNotContain(card.id().toString());
        assertThat(approvalRows()).isZero();
        assertThat(messageCount()).isEqualTo(messages);
    }


    @Test
    @DisplayName("구매 단계는 후보를 올린 때가 아니라 고른 때 상품 선택으로 남고, 상품 화면만 읽은 보고로는 오르지 않으며, 주문서를 열어 결제할 수 있는 카드가 뜨면 결제 카드가 된다")
    void recordsPurchaseStages() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        assertThat(reached("example.com")).isEmpty();

        var productOnly = preview(id, 1).put("orderSheet", false);
        assertThat(reached("example.com")).isEqualTo("ITEM");
        assertThat(candidates.report(caller, productOnly)).contains("조건을 카드에");
        assertThat(reached("example.com")).isEqualTo("ITEM");

        var unread = preview(id, 3).put("orderSheet", true).put("ready", false).put("failureReason", "금액을 읽지 못했다");
        unread.remove(List.of("shippingKrw", "orderSubtotalKrw", "orderTotalKrw"));
        assertThat(candidates.report(caller, unread)).contains("확인하지 못한 조건");
        assertThat(reached("example.com")).isEqualTo("ORDER_SHEET");

        assertThat(candidates.report(caller, preview(id, 5).put("orderSheet", true))).contains("조건을 카드에");
        assertThat(reached("example.com")).isEqualTo("PAY_CARD");
    }


    @Test
    @DisplayName("결제까지 맡긴 일이 후보를 올리면 결제가 확인되지 않은 사이트를 한 번만 알리고, 후보를 다시 올려도 되풀이하지 않는다")
    void tellsUnpaidSiteWithCandidates() {
        // 같은 그룹의 다른 검사 사용자가 남긴 실제 결제가 이 안내를 끄지 않게 한다
        jdbc.update("delete from user_purchase_reach");
        var caller = withChoice("BUY");

        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드", "\"purchase_reach\"", "\"site\":\"example.com\"");
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드").doesNotContain("purchase_reach");
    }


    @Test
    @DisplayName("알릴 사이트를 저장하지 못해도 후보 카드는 안내 없이 그대로 열린다")
    void opensCardWhenNoticeIsNotSaved() {
        jdbc.update("delete from user_purchase_reach");
        var caller = withChoice("BUY");
        jdbc.execute("alter table execution_context_source add constraint offer_notice_failure check (execution_id <> " + caller.id() + ")");
        try {
            assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드").doesNotContain("purchase_reach");
        } finally {
            jdbc.execute("alter table execution_context_source drop constraint offer_notice_failure");
        }
        assertThat(onlyCard().lastChoice()).isNotNull();
    }


    @Test
    @DisplayName("주문서까지만 맡긴 일의 후보에는 사이트 안내가 없다")
    void doesNotTellSiteWhenPreparing() {
        assertThat(candidates.receive(withChoice("PREPARE"), cupListing())).contains("사람이 고를 카드").doesNotContain("purchase_reach");
    }


    @Test
    @DisplayName("주문서까지만 맡긴 일은 조건을 모두 읽어도 결제 카드가 아니라 주문서 단계로 남는다")
    void preparedOrderStopsAtOrderSheet() {
        var caller = withChoice("PREPARE");
        UUID id = openChoice(caller);
        assertThat(candidates.report(caller, preview(id, 1).put("orderSheet", true))).contains("조건을 카드에");
        assertThat(reached("example.com")).isEqualTo("ORDER_SHEET");
    }


    @Test
    @DisplayName("로그인 넘기기를 마침으로 닫으면 구매를 맡은 하위 작업의 사이트만 로그인 단계로 남고, 그만두거나 조회만 맡긴 일의 로그인은 남지 않는다")
    void recordsLoginOfPurchaseOnly() {
        var caller = withChoice("LOOKUP");
        closeLogin(caller, "example.net", HandoffOutcome.DONE);
        assertThat(reached("example.net")).isEmpty();

        withChoice("BUY");
        closeLogin(caller, "example.org", HandoffOutcome.STOPPED);
        assertThat(reached("example.org")).isEmpty();
        closeLogin(caller, "example.org", HandoffOutcome.DONE_UNCONFIRMED);
        assertThat(reached("example.org")).as("로그인됐는지 확인하지 못한 채 이어 간 사이트는 로그인 단계로 올리지 않는다").isEmpty();
        closeLogin(caller, "example.org", HandoffOutcome.DONE);
        assertThat(reached("example.org")).isEqualTo("LOGIN");
        closeLogin(caller, "example.edu", HandoffOutcome.RELOGGED);
        assertThat(reached("example.edu")).isEqualTo("LOGIN");

        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where id = ?", caller.id());
        closeLogin(caller, "example.net", HandoffOutcome.DONE);
        assertThat(reached("example.net")).isEmpty();
    }


    @Test
    @DisplayName("비서가 띄운 로그인 카드를 구매 하위 작업이 함께 기다렸으면 로그인 단계가 남고, 조회만 맡은 일이 기다렸으면 남지 않는다")
    void recordsLoginThatPurchaseWaitedFor() {
        var caller = withChoice("BUY");
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where id = ?", caller.id());
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        closeLogin(caller, "example.org", HandoffOutcome.DONE, subtaskId);
        assertThat(reached("example.org")).isEqualTo("LOGIN");

        jdbc.update("update delegated_subtask set status = 'PAUSED', purchase_scope = 'LOOKUP' where id = ?", subtaskId);
        closeLogin(caller, "example.net", HandoffOutcome.DONE, subtaskId);
        assertThat(reached("example.net")).isEmpty();
    }


    private void closeLogin(AgentExecution origin, String site, HandoffOutcome outcome) {
        closeLogin(origin, site, outcome, null);
    }


    /** 비서가 띄운 로그인 카드 한 줄을 넣고, 함께 기다릴 하위 작업이 있으면 연결한 뒤 그 까닭으로 닫는다. */
    private void closeLogin(AgentExecution origin, String site, HandoffOutcome outcome, Long waiting) {
        UUID publicId = openLogin(origin, site);
        if (waiting != null) {
            jdbc.update("update delegated_subtask set login_wait_handoff_id = ?, login_wait_execution_id = ? where id = ?", bytes(publicId), origin.id(),
                waiting);
        }
        assertThat(handoffs.close(actions.findByPublicId(publicId).orElseThrow(), false, outcome)).isTrue();
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    /** 그 실행이 띄운 열린 로그인 카드 한 줄을 넣는다. */
    private UUID openLogin(AgentExecution origin, String site) {
        String key = Sha256.hex(UUID.randomUUID().toString());
        UUID publicId = UUID.randomUUID();
        String args = new ServiceConnectArgs(site).json();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("insert into connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision, passed,"
            + " origin_execution_id, conversation_id, dedupe_key, args_json, args_sha256, created_at, handoff_need, handoff_tab, handoff_at)"
            + " values (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', true, ?, ?, ?, ?, ?, ?, 'LOGIN', 'TAB', ?)",
            bytes(publicId), user.id(), origin.agentId(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN), origin.id(), origin.conversationId(), key, args, Sha256.hex(args), now, now);
        return publicId;
    }


    /** 구매 단계 기록에 남은 그 사이트의 단계다. 없으면 빈 글이다. */
    private String reached(String site) {
        return jdbc.queryForList("select stage from user_purchase_reach where user_id = ? and site = ?", String.class, user.id(), site).stream()
            .findFirst().orElse("");
    }


    @Test
    @DisplayName("서버가 대조한 인상만 한 번 수락하며 수락해도 결제 승인을 만들지 않는다")
    void confirmPriceOnce() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        // 선택 기한 30분 가운데 29분에 맡기고, 처음 기한이 지난 뒤에 금액을 대조하고 확인한다.
        // 맡긴 때부터 준비와 제출 시간을 다시 세므로 카드 행과 봉인한 선택 모두 기한 지남으로 거절하지 않는다.
        clock.set(clock.instant().plus(Duration.ofMinutes(29)));
        var chosen = offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, card.id()), ChoiceIntent.BUY);
        assertThat(chosen.lastChoice().expiresAt()).isEqualTo(clock.instant().plus(LastChoice.CHECKOUT_WINDOW));
        clock.advance(Duration.ofMinutes(2));
        assertThatThrownBy(() -> offers.confirmPrice(user, id, 4, true)).isInstanceOf(ApiException.class);
        lastChoices.compare(caller, id, 4, new LastChoice.Price(19900, 19900));
        assertThat(waits.of(subtaskId, Instant.EPOCH).human()).isTrue();
        assertThat(offers.confirmPrice(user, id, 5, true).lastChoice().chargeKrw()).isEqualTo(19900);
        assertThatThrownBy(() -> offers.confirmPrice(user, id, 5, true)).isInstanceOf(ApiException.class);
        // 맡긴 때부터 30분이 지나면 늘어난 기한도 끝나 금액 대조를 받지 않는다.
        clock.set(chosen.lastChoice().expiresAt());
        assertThatThrownBy(() -> lastChoices.compare(caller, id, 6, new LastChoice.Price(19900, 19900)))
            .isInstanceOf(RuntimeException.class);
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("오른 금액을 다시 확인받는 구매 카드는 그 화면을 연 브라우저에서만 사람을 기다리는 것이고, 확인했거나 기한이 지나면 아니다")
    void raisedPriceWaitsForPerson() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        clock.set(clock.instant().plus(Duration.ofMinutes(29)));
        var chosen = offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, card.id()), ChoiceIntent.BUY);
        // 카드를 띄운 뒤 브라우저가 다시 켜졌고, 그 브라우저의 화면에서 금액을 대조한다.
        clock.advance(Duration.ofMinutes(2));
        Instant screen = clock.instant();
        assertThat(preparation.bind(caller, "TAB1", screen, "document", true)).isPresent();
        assertThat(offerWaits.waitingForPerson(user.id(), screen)).as("비서가 주문서를 준비하는 중").isFalse();
        assertThat(offerWaits.waitingOf(user.id(), conversationId())).as("비서가 주문서를 준비하는 중").isEmpty();

        lastChoices.compare(caller, id, 4, new LastChoice.Price(19900, 19900));
        assertThat(offerWaits.waitingForPerson(user.id(), screen)).as("오른 금액을 확인받는 중").isTrue();
        assertThat(offerWaits.waitingOf(user.id(), conversationId())).as("오른 금액을 확인받는 중").singleElement().returns(id, ProductOffer::publicId);
        assertThat(offerWaits.waitingOf(user.id() + 1, conversationId())).as("남의 카드").isEmpty();
        assertThat(offerWaits.waitingForPerson(user.id(), screen.plusSeconds(1))).as("화면을 본 뒤 다시 켠 브라우저").isFalse();
        assertThat(offerWaits.waitingForPerson(user.id() + 1, screen)).as("남의 카드").isFalse();

        Instant now = clock.instant();
        clock.set(chosen.lastChoice().expiresAt());
        assertThat(offerWaits.waitingForPerson(user.id(), screen)).as("기한이 지난 카드").isFalse();
        clock.set(now);
        offers.confirmPrice(user, id, 5, true);
        assertThat(offerWaits.waitingForPerson(user.id(), screen)).as("확인한 카드").isFalse();
        assertThat(offerWaits.waitingOf(user.id(), conversationId())).as("확인한 카드").isEmpty();
    }


    @Test
    @DisplayName("맡긴 뒤 다시 골라도 새 카드는 처음 선택 기한을 물려받아, 맡기기와 다시 고르기를 되풀이해 카드 수명을 늘리지 못한다")
    void reselectKeepsSelectionDeadline() {
        clock.set(clock.instant());
        var start = clock.instant();
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var card = onlyCard().lastChoice().conditions().cards().getFirst();
        clock.set(start.plus(Duration.ofMinutes(29)));
        var chosen = offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 0, card.id()), ChoiceIntent.BUY);
        assertThat(chosen.lastChoice().expiresAt()).isEqualTo(start.plus(Duration.ofMinutes(59)));

        clock.set(start.plus(Duration.ofSeconds(29 * 60 + 30)));
        var again = offers.preview(user, id, chosen.lastChoice().revision(), CUP);
        assertThat(again.offerId()).isNotEqualTo(id);
        assertThat(again.expiresAt()).isEqualTo(start.plus(Duration.ofMinutes(30)));

        // 처음 선택 기한이 지나면 맡긴 카드에서도 다시 고르기를 열지 않고, 새 카드도 더 고를 수 없다.
        clock.set(start.plus(Duration.ofMinutes(31)));
        assertThatThrownBy(() -> offers.preview(user, again.offerId(), again.lastChoice().revision(), CUP)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("주문서 준비로 맡긴 일은 구매로 넓히지 못하고 취소 뒤에는 늦은 보고로 재개하지 않는다")
    void cannotUpgradeOrReviveChoice() {
        var caller = withChoice("PREPARE");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        assertThatThrownBy(() -> offers.commitChoice(user, id, 3, CUP, ChoiceIntent.BUY)).isInstanceOf(ApiException.class);
        var pending = preview(id, 3);
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        offers.cancel(user, id);
        assertThat(candidates.report(caller, pending)).contains("조회만");
        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
        assertThat(subtaskStatus()).isEqualTo("STOPPED");
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).isEmpty();
    }


    @Test
    @DisplayName("새 주문은 플러그인에 후보를 요청하지 않고 기본 비서가 보낸 후보만 받는다")
    void onlyBrowserCandidatesForNewOrders() {
        var caller = withChoice("BUY");
        assertThat(showCard(session, UUID.randomUUID().toString(), PICK)).contains("기본 비서");
        assertThat(offerCalls.get()).isZero();
        assertThat(offers.list(user, conversationId())).isEmpty();

        UUID id = openChoice(caller);
        assertThat(onlyCard().offerId()).isEqualTo(id);
        assertThat(onlyCard().lastChoice().candidates().getFirst().id()).isEqualTo("cup");
        assertThat(waits.of(subtaskId, Instant.EPOCH).human()).isTrue();
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("후보가 스무 개를 넘으면 화면이 그리지 못하므로 카드를 만들지 않고 형식을 다시 보내게 한다")
    void tooManyCandidatesAreRefused() {
        var listing = JSON.createObjectNode();
        var list = listing.putArray("candidates");
        for (int i = 0; i < 21; i++) {
            list.addObject().put("id", "cup" + i).put("title", "컵").put("store", "가게").put("url", "https://example.com/cup" + i)
                .put("priceKrw", 18900).put("available", true).putArray("options");
        }
        assertThat(candidates.receive(withChoice("BUY"), listing)).contains("형식을 확인");
        assertThat(candidates.receive(withChoice("BUY"), cupListing())).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("조회만 맡긴 일에는 카드를 만들지 않고 이전 형식 카드에 새 선택 API를 허용하지 않는다")
    void legacyAndReadOnlyCannotOpenChoice() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        assertThat(onlyCard().lastChoice()).isNull();
        assertThatThrownBy(() -> offers.preview(user, id, 1, CUP)).isInstanceOf(ApiException.class);
        assertThat(candidates.receive(withChoice("LOOKUP"), cupListing())).contains("조회만");
        assertThat(onlyCard().lastChoice()).isNull();
    }


    @Test
    @DisplayName("미리 읽기를 반복해도 만료가 늦춰지지 않고 다시 찾기를 눌러야 새 검색이 시작된다")
    void choiceExpires() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        preview(id, 1);
        clock.set(clock.instant().plus(Duration.ofMinutes(29)));
        var pending = preview(id, 2);
        clock.set(clock.instant().plus(Duration.ofMinutes(2)));
        assertThat(candidates.report(caller, pending)).contains("조회만");
        assertThat(waits.of(subtaskId, Instant.EPOCH).timedOut()).isTrue();
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        assertThat(offers.retry(user, id).status()).isEqualTo("RETRIED");
        assertThat(offers.retry(user, id).status()).isEqualTo("RETRIED");
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains("다시 찾기");
    }


    @Test
    @DisplayName("제출 전에 다시 고르면 이전 카드를 닫고 같은 작업의 새 카드에서 조건부터 다시 읽는다")
    void reselectRevokesChoice() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 18900, null), ChoiceIntent.BUY);
        var next = offers.preview(user, id, 4, CUP);
        assertThat(next.offerId()).isNotEqualTo(id);
        assertThat(next.lastChoice().loading()).isTrue();
        assertThat(next.lastChoice().conditions()).isNull();
        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> offers.preview(user, id, 4, CUP)).isInstanceOf(ApiException.class);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains(next.offerId().toString()).doesNotContain(id.toString());
    }


    @Test
    @DisplayName("비교한 후보의 값과 조합별 적립, 기본 카드와 포인트를 저장해 응답하지만 사람이 고르기 전에는 이어 갈 입력이 없다")
    void savesComparisonAndDefaults() {
        var caller = withChoice("BUY");
        var listing = (ObjectNode)cupListing();
        listing.put("quantity", 2).putArray("comparisons").addObject().put("title", "컵").put("candidateId", "cup").put("expectedTotalKrw", 37800)
            .put("discountKrw", 1000).put("consentCouponKrw", 500).putArray("optionIds");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        UUID id = onlyCard().offerId();
        var report = preview(id, 1);
        report.putArray("rewards").addObject().put("pointsKrw", 5000).put("expectedRewardKrw", 130).set("card", familyCard("1234"));
        report.withArray("rewards").addObject().put("pointsKrw", 0).put("expectedRewardKrw", 180).set("card", familyCard("9999"));
        report.withArray("rewards").addObject().put("pointsKrw", "모름").put("expectedRewardKrw", 180);
        report.putObject("preferred").put("pointsKrw", 5000).put("reason", "늘 쓰는 카드예요").set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");

        var card = onlyCard();
        var choice = card.lastChoice();
        assertThat(card.status()).isEqualTo("OPEN");
        assertThat(choice.requestedQuantity()).isEqualTo(2);
        assertThat(choice.comparisons()).singleElement().satisfies(row -> {
            assertThat(row.candidateId()).isEqualTo("cup");
            assertThat(row.optionIds()).isEmpty();
            assertThat(row.discountKrw()).isEqualTo(1000);
            assertThat(row.consentCouponKrw()).isEqualTo(500);
        });
        UUID cardId = choice.conditions().cards().getFirst().id();
        assertThat(choice.cardId()).isEqualTo(cardId);
        assertThat(choice.pointsKrw()).isEqualTo(5000);
        assertThat(choice.chargeKrw()).isEqualTo(13900);
        assertThat(choice.conditions().defaultReason()).isEqualTo("늘 쓰는 카드예요");
        assertThat(choice.conditions().leaveCardEmpty()).isNull();
        assertThat(choice.conditions().defaultCardChanged()).isNull();
        assertThat(choice.conditions().rewards()).singleElement().satisfies(row -> {
            assertThat(row.cardId()).isEqualTo(cardId);
            assertThat(row.expectedRewardKrw()).isEqualTo(130);
        });
        assertThat(choice.consents()).isNull();
        assertThat(waits.of(subtaskId, Instant.EPOCH).human()).isTrue();
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).isEmpty();
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("목록에 없는 기본 카드와 한도를 넘는 포인트는 비우고 카드를 비워 둔 표시만 남긴 채 조건을 받는다")
    void dropsUnlistedDefaultCard() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = preview(id, 1);
        report.put("rewards", "모름").putObject("preferred").put("pointsKrw", 18901).put("reason", "늘 쓰는 카드예요").set("card", familyCard("9999"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var choice = onlyCard().lastChoice();
        assertThat(choice.canCommit()).isTrue();
        assertThat(choice.cardId()).isNull();
        assertThat(choice.pointsKrw()).isZero();
        assertThat(choice.conditions().leaveCardEmpty()).isTrue();
        assertThat(choice.conditions().defaultReason()).isNull();
        assertThat(choice.conditions().rewards()).isNull();
    }


    /** 두 명이 보면 60,000원인 예매를 비서가 보고한 후보 값과 결제 예상액이다. */
    private static ObjectNode movieForTwo(long priceKrw, long expectedTotalKrw) {
        var listing = (ObjectNode)JSON.readTree("""
            {"quantity":2,"candidates":[{"id":"movie","title":"합성 영화 19:30","store":"합성극장","url":"https://example.com/movie","available":true,"options":[],"slotGroup":"합성극장 별관, 화요일","slotLabel":"19:30 2관"}]}
            """);
        ((ObjectNode)listing.path("candidates").get(0)).put("priceKrw", priceKrw);
        listing.putArray("comparisons").addObject().put("title", "합성 영화 19:30").put("candidateId", "movie").put("expectedTotalKrw", expectedTotalKrw);
        return listing;
    }


    @Test
    @DisplayName("비서가 두 명 값을 이미 곱해 보내면 카드를 만들지 않고 한 명 값으로 고치게 하며, 고친 60,000원이 카드와 승인한 금액에 한 번만 곱해져 남는다")
    void multipliesPeopleOnce() {
        var caller = withChoice("BUY");
        assertThat(candidates.receive(caller, movieForTwo(60000, 60000))).contains("후보 movie", "120000원", "60000원", "priceKrw", "expectedTotalKrw", "다시 보고");
        assertThat(offers.list(user, conversationId())).isEmpty();
        assertThat(candidates.receive(caller, movieForTwo(30000, 60000))).contains("사람이 고를 카드");

        var listed = onlyCard();
        var candidate = listed.lastChoice().candidates().getFirst();
        assertThat(candidate.priceKrw() * listed.lastChoice().quantity()).isEqualTo(60000);
        assertThat(listed.lastChoice().comparisons().getFirst().expectedTotalKrw()).isEqualTo(60000);
        UUID id = listed.offerId();
        offers.preview(user, id, 1, new LastChoice.Selection("movie", List.of(), 2, 0, null));
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().getFirst();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", data.path("revision").longValue()).put("shippingKrw", 0).put("discountKrw", 0).put("orderSubtotalKrw", 60000)
            .put("orderTotalKrw", 60000).put("quantity", 2).put("pointsSupported", false).put("cardsSupported", true).put("ready", true);
        report.putArray("options");
        report.putArray("cards").add(familyCard("1234"));
        report.putArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 0).put("orderTotalKrw", 60000).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var ready = onlyCard().lastChoice();
        assertThat(ready.orderTotalKrw()).isEqualTo(60000);
        var approved = offers.commitChoice(user, id, ready.revision(),
            new LastChoice.Selection("movie", List.of(), 2, 0, ready.conditions().cards().getFirst().id()), ChoiceIntent.BUY).lastChoice();
        assertThat(approved.orderTotalKrw()).isEqualTo(60000);
        assertThat(approved.chargeKrw()).isEqualTo(60000);
    }


    /** 같은 극장과 날짜의 회차 둘과, 금액이 보이는 다른 극장의 회차다. */
    private static JsonNode showtimes() {
        return JSON.readTree("""
            {"quantity":2,"quantityUnit":"명","candidates":[
            {"id":"early","title":"합성 영화 09:20","store":"극장 A","url":"https://example.com/early","noShipping":true,"available":true,"options":[],"slotGroup":"극장 A, 화요일","slotLabel":"09:20"},
            {"id":"noon","title":"합성 영화 11:50","store":"극장 A","url":"https://example.com/noon","noShipping":true,"available":true,"options":[],"slotGroup":"극장 A, 화요일","slotLabel":"11:50"},
            {"id":"movie","title":"합성 영화 15:00","store":"극장 B","url":"https://example.com/movie","priceKrw":30000,"noShipping":true,"available":true,"options":[]}],
            "comparisons":[{"title":"합성 영화 09:20","candidateId":"early"}]}
            """);
    }


    private UUID pickShowtime(AgentExecution caller) {
        assertThat(candidates.receive(caller, showtimes())).contains("사람이 고를 카드");
        UUID id = onlyCard().offerId();
        offers.preview(user, id, 1, new LastChoice.Selection("early", List.of(), 2, 0, null));
        return id;
    }


    /** 사람이 고른 뒤 같은 하위 작업을 이어 가는 실행이다. */
    private AgentExecution resumedChoice() {
        clock.set(clock.instant().plusSeconds(5));
        String next = sessionIn(subtaskId);
        // 카드를 띄운 실행은 끝났고, 이어 가는 실행은 구매를 맡긴 처음 질문에 그대로 매인다
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where hermes_session_id = ?", session);
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true, question_message_id = (select purchase_question_id from delegated_subtask where id = ?) where hermes_session_id = ?",
            subtaskId, next);
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        return owners.resolve(profile, next, next);
    }


    @Test
    @DisplayName("금액을 모르는 회차를 고르면 결제 승인이 아니라고 알리며 같은 일을 이어 가고, 맡기기와 결제 화면 묶기, 다 읽었다는 보고가 모두 거절된다")
    void pickingUnpricedShowtimeNeverPays() {
        var caller = withChoice("BUY");
        UUID id = pickShowtime(caller);
        var view = onlyCard().lastChoice();
        assertThat(view.candidates().getFirst().priceKrw()).isNull();
        assertThat(view.canCommit()).isFalse();
        assertThat(view.orderTotalKrw()).isNull();
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString()
            .contains("이 회차를 골랐다", "결제 승인이 아니다", "회차를 다시 묻지 않는다", "09:20", "극장 A, 화요일", "purchase_candidates", "수량을 세는 말을 quantityUnit 으로 다시 넣어", "\"quantityUnit\":\"명\"",
                "그대로인 회차는 title, slotGroup, slotLabel 을 받은 값 그대로", "다른 시각으로 옮겨졌거나 없어졌으면 읽지 못한 것이 아니다", "같은 영화, 극장, 날짜에서 지금 파는 회차",
                "어느 회차로 할지 ask_user 로 묻지 않는다", "넣을 회차가 하나도 없거나 읽지 못했으면");

        var report = readyReport(id);
        report.put("quantity", 2);
        assertThat(candidates.report(caller, report)).contains("구매를 맡길 수 없다", "purchase_candidates");
        assertThat(onlyCard().lastChoice().conditions()).isNull();
        for (var intent : ChoiceIntent.values()) {
            assertThatThrownBy(() -> offers.commitChoice(user, id, view.revision(), new LastChoice.Selection("early", List.of(), 2, 0, null), intent)).isInstanceOf(ApiException.class);
        }
        assertThat(preparation.bind(caller, "TAB1", clock.instant(), "document", true)).isEmpty();
        assertThat(storedStatus(id)).isEqualTo("OPEN");
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("고른 회차의 자리와 금액을 읽은 실행이 새 카드를 띄우면 앞 카드를 접고, 새 카드에서 처음부터 승인받는다")
    void pricedCardReplacesPickedShowtime() {
        var caller = withChoice("BUY");
        UUID id = pickShowtime(caller);
        assertThat(candidates.receive(caller, movieForTwo(12000, 24000))).as("카드를 띄운 실행은 바꾸지 못한다").contains(id.toString());
        var resumed = resumedChoice();
        assertThat(candidates.receive(resumed, showtimes())).contains("이미 고른 회차");
        assertThat(storedStatus(id)).isEqualTo("OPEN");

        for (String missing : List.of("slotGroup", "slotLabel")) {
            var hidden = pricedMovie("slotGroup".equals(missing) ? null : "합성극장 별관, 화요일", "slotLabel".equals(missing) ? null : "19:30 2관");
            assertThat(receive(resumed, hidden)).contains("candidates[0]." + missing, "사람이 고른 회차", "지점, 별관까지", "시각과 상영관");
            assertThat(storedStatus(id)).as("앞 카드를 접지 않는다").isEqualTo("OPEN");
        }

        assertThat(candidates.receive(resumed, movieForTwo(12000, 24000))).contains("사람이 고를 카드").doesNotContain(id.toString());
        assertThat(storedStatus(id)).isEqualTo("FOLDED");
        var next = offers.list(user, conversationId()).stream().filter(card -> !card.offerId().equals(id)).findFirst().orElseThrow();
        assertThat(next.lastChoice().stage().name()).isEqualTo("CANDIDATES");
        assertThat(next.lastChoice().candidateId()).isNull();
        assertThat(next.lastChoice().candidates().getFirst().slotGroup()).isEqualTo("합성극장 별관, 화요일");
        assertThat(next.lastChoice().candidates().getFirst().slotLabel()).isEqualTo("19:30 2관");
        assertThat(next.lastChoice().canCommit()).isFalse();
        assertThat(preparation.bind(resumed, "TAB1", clock.instant(), "document", true)).isEmpty();
        assertThat(waits.of(subtaskId, clock.instant()).human()).isTrue();
        assertThat(candidates.receive(resumed, movieForTwo(12000, 24000))).as("같은 실행은 새 카드를 또 만들지 않는다").contains(next.offerId().toString());
    }


    /** 비서가 {@code purchase_candidates} 로 보내는 후보 보고다. */
    private record CandidateReport(int quantity, List<LastChoice.Candidate> candidates) {
    }


    /** 도구가 받는 JSON 으로 바꾸는 한곳이다. */
    private String receive(AgentExecution caller, LastChoice.Candidate... rows) {
        return candidates.receive(caller, JSON.valueToTree(new CandidateReport(2, List.of(rows))));
    }


    /** 고른 09:20 과 같은 시각의 상영관이다. 금액을 읽지 못했다. */
    private static LastChoice.Candidate hall(String hall) {
        return new LastChoice.Candidate(hall, "합성 영화 09:20 " + hall, "극장 A", "https://example.com/early", null, null, null, null, true, null, null, null, true,
            List.of(), "극장 A, 화요일", "09:20 " + hall, null);
    }


    /** 금액을 읽은 19:30 회차다. */
    private static LastChoice.Candidate pricedMovie(String slotGroup, String slotLabel) {
        return new LastChoice.Candidate("movie", "합성 영화 19:30", "합성극장", "https://example.com/movie", null, null, 12000L, null, true, null, null, null, true,
            List.of(), slotGroup, slotLabel, null);
    }


    @Test
    @DisplayName("상영관 없이 고른 시각에 상영관이 여럿이면 고르는 카드를 한 번 더 띄우고, 고른 뒤에는 금액 없는 카드를 거절하며, 금액이 든 카드의 회차가 다르면 승인 전에 알린다")
    void asksForHallOnceThenTellsMovedShowtime() {
        UUID first = pickShowtime(withChoice("BUY"));
        var resumed = resumedChoice();
        assertThat(receive(resumed, hall("2관"))).contains("이미 고른 회차", "상영관이 둘 이상이면");
        assertThat(receive(resumed, hall("2관"), hall("3관"))).contains("사람이 고를 카드");
        assertThat(storedStatus(first)).isEqualTo("FOLDED");
        var second = offers.list(user, conversationId()).stream().filter(card -> !card.offerId().equals(first)).findFirst().orElseThrow();
        assertThat(second.lastChoice().canCommit()).isFalse();
        var chosen = offers.preview(user, second.offerId(), second.lastChoice().revision(), new LastChoice.Selection("3관", List.of(), 2, 0, null)).lastChoice();
        assertThat(chosen.changedShowtime()).isNull();
        assertThat(chosen.canCommit()).isFalse();

        // 상영관 카드를 띄운 실행도 끝난 뒤에 다음 실행이 이어 간다
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where id = ?", resumed.id());
        var again = resumedChoice();
        assertThat(receive(again, hall("2관"), hall("3관"))).contains("이미 고른 회차");
        assertThat(receive(again, pricedMovie("합성극장 별관, 화요일", "19:30 2관"))).contains("사람이 고를 카드");
        var third = offers.list(user, conversationId()).stream().filter(card -> !card.offerId().equals(first) && !card.offerId().equals(second.offerId())).findFirst().orElseThrow();
        assertThat(third.lastChoice().changedShowtime()).isNull();
        var moved = offers.preview(user, third.offerId(), third.lastChoice().revision(), new LastChoice.Selection("movie", List.of(), 2, 0, null)).lastChoice();
        assertThat(moved.changedShowtime().picked()).isEqualTo("합성 영화 · 극장 A, 화요일 09:20 3관");
        assertThat(moved.changedShowtime().current()).isEqualTo("합성 영화 · 합성극장 별관, 화요일 19:30 2관");
        assertThat(moved.canCommit()).as("알림은 승인을 대신하지 않는다").isFalse();
        assertThat(approvalRows()).isZero();
    }


    /** 고른 회차와 같은 극장과 날짜의, 금액을 읽은 회차다. */
    private static LastChoice.Candidate pricedAt(String title, String slotLabel) {
        return new LastChoice.Candidate("movie", title + " " + slotLabel, "극장 A", "https://example.com/movie", null, null, 12000L, null, true, null, null, null, true,
            List.of(), "극장 A, 화요일", slotLabel, null);
    }


    /** 같은 대화의 다음 메시지로 새로 맡긴 구매의 실행이다. 앞 일의 실행은 끝났다. */
    private AgentExecution purchaseAgain() {
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where subtask_id = ?", subtaskId);
        subtaskId = newSubtask();
        String next = sessionIn(subtaskId);
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true where hermes_session_id = ?", next);
        var caller = owners.resolve(profile, next, next);
        jdbc.update("update delegated_subtask set purchase_question_id = ?, purchase_scope = 'BUY', status = 'RUNNING' where id = ?", caller.questionMessageId(), subtaskId);
        return caller;
    }


    /** 가장 새 카드에서 그 후보를 골라 본 화면이다. */
    private LastChoiceView pickNewest(String candidateId) {
        var card = offers.list(user, conversationId()).getLast();
        return offers.preview(user, card.offerId(), card.lastChoice().revision(), new LastChoice.Selection(candidateId, List.of(), 2, 0, null)).lastChoice();
    }


    @Test
    @DisplayName("같은 영화의 예매를 새 일로 다시 맡기면 앞 일에서 고른 회차를 물려받아, 그만둔 일이어도 금액이 든 첫 카드의 회차가 다르면 알린다")
    void newTaskTellsShowtimeMovedFromEarlierTask() {
        pickShowtime(withChoice("BUY"));
        jdbc.update("update product_offer set status = 'CANCELLED' where user_id = ?", user.id());
        var again = purchaseAgain();
        assertThat(receive(again, pricedAt("합성 영화", "11:50"))).contains("사람이 고를 카드");
        var moved = pickNewest("movie");
        assertThat(moved.changedShowtime().picked()).isEqualTo("합성 영화 · 극장 A, 화요일 09:20");
        assertThat(moved.changedShowtime().current()).contains("극장 A, 화요일 11:50");
        assertThat(moved.canCommit()).isFalse();
    }


    @Test
    @DisplayName("새 일의 첫 카드가 앞 일에서 고른 회차를 금액 없이 다시 보여도 막지 않고, 그 회차에서 상영관이 정해지기만 했으면 알리지 않는다")
    void newTaskMayAskSameShowtimeAgain() {
        pickShowtime(withChoice("BUY"));
        assertThat(receive(purchaseAgain(), hall("2관"))).contains("사람이 고를 카드");
        assertThat(receive(purchaseAgain(), pricedAt("합성 영화", "09:20 2관"))).contains("사람이 고를 카드");
        assertThat(pickNewest("movie").changedShowtime()).isNull();
    }


    @Test
    @DisplayName("새 일의 첫 카드에서 앞 일보다 자세한 회차를 골랐어도, 이 일에서 묻지 않은 상영관은 한 번 더 고르게 한다")
    void newTaskStillAsksHallOnce() {
        pickShowtime(withChoice("BUY"));
        assertThat(receive(purchaseAgain(), hall("IMAX"))).contains("사람이 고를 카드");
        pickNewest("IMAX");
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where subtask_id = ?", subtaskId);
        assertThat(receive(resumedChoice(), hall("IMAX 2관"), hall("IMAX 5관"))).contains("사람이 고를 카드");
        pickNewest("IMAX 5관");
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where subtask_id = ?", subtaskId);
        assertThat(receive(resumedChoice(), hall("IMAX 5관 일반"), hall("IMAX 5관 특별"))).as("이 일에서 이미 물었다").contains("이미 고른 회차");
    }


    @Test
    @DisplayName("새 일에서 금액이 있는 회차를 누르기만 하고 다시 찾았어도, 앞 일에서 물려받은 회차로 상영관 고르기를 막지 않는다")
    void inheritedPickNeverSettlesHall() {
        pickShowtime(withChoice("BUY"));
        assertThat(receive(purchaseAgain(), pricedAt("합성 영화", "11:50"))).contains("사람이 고를 카드");
        pickNewest("movie");
        jdbc.update("update product_offer set status = 'RETRIED' where public_id = ?", (Object)bytes(offers.list(user, conversationId()).getLast().offerId()));
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where subtask_id = ?", subtaskId);
        assertThat(receive(resumedChoice(), hall("IMAX"))).contains("사람이 고를 카드");
        pickNewest("IMAX");
        jdbc.update("update agent_execution set status = 'SUCCEEDED' where subtask_id = ?", subtaskId);
        assertThat(receive(resumedChoice(), hall("IMAX 2관"), hall("IMAX 5관"))).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("같은 영화의 회차를 물려받은 새 일의 첫 카드는 후보마다 견줄 두 칸을 채우게 한다")
    void newTaskNeedsShowtimeOfEveryCandidate() {
        pickShowtime(withChoice("BUY"));
        var again = purchaseAgain();
        assertThat(candidates.receive(again, showtimes())).contains("candidates[2].slotGroup", "사람이 고른 회차");
        assertThat(receive(again, pricedAt("합성 영화", "11:50"))).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("다른 영화이거나 예매가 아니거나 앞 카드를 읽지 못하면 앞 일에서 고른 회차와 견주지 않고 카드를 띄운다")
    void newTaskLeavesUnrelatedPickAlone() {
        UUID first = pickShowtime(withChoice("BUY"));
        assertThat(receive(purchaseAgain(), pricedAt("다른 영화", "11:50"))).contains("사람이 고를 카드");
        assertThat(pickNewest("movie").changedShowtime()).isNull();
        assertThat(candidates.receive(purchaseAgain(), cupListing())).as("예매가 아니면 회차 칸을 요구하지 않는다").contains("사람이 고를 카드");

        jdbc.update("delete from product_offer where public_id <> ?", (Object)bytes(first));
        jdbc.update("update product_offer set checkout_draft = 'broken' where public_id = ?", (Object)bytes(first));
        assertThat(receive(purchaseAgain(), pricedAt("합성 영화", "11:50"))).as("읽지 못하는 앞 카드").contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("하루가 지난 카드에서 고른 회차는 새 일의 카드와 견주지 않는다")
    void newTaskForgetsPickAfterDay() {
        pickShowtime(withChoice("BUY"));
        clock.set(clock.instant().plus(Duration.ofDays(1)).plusSeconds(1));
        assertThat(receive(purchaseAgain(), pricedAt("합성 영화", "11:50"))).contains("사람이 고를 카드");
        assertThat(pickNewest("movie").changedShowtime()).isNull();
    }


    @Test
    @DisplayName("회차를 고른 카드의 기한이 지나면 금액을 읽어 와도 카드를 표시했다고 하지 않고 다시 찾으라고 답한다")
    void expiredPickAsksToSearchAgain() {
        UUID id = pickShowtime(withChoice("BUY"));
        var resumed = resumedChoice();
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        assertThat(candidates.receive(resumed, movieForTwo(12000, 24000))).contains("기한이 지나", "다시 찾기").doesNotContain("사람이 고를 카드", id.toString());
        assertThat(onlyCard().offerId()).isEqualTo(id);
        assertThat(onlyCard().lastChoice().stage().name()).isEqualTo("EXPIRED");
    }


    @Test
    @DisplayName("같은 묶음에 같은 시각의 같은 영화가 둘이면 상영관을 넣어 고치라고 거절하고, 상영관이나 영화가 다르면 받는다")
    void refusesShowtimesThatLookTheSame() {
        var caller = withChoice("BUY");
        var report = showtimes();
        var second = (ObjectNode)report.path("candidates").path(1);
        second.put("slotLabel", " 09:20").put("title", "합성 영화 09:20");
        assertThat(candidates.receive(caller, report)).contains("candidates[1].slotLabel", "시각과 상영관", "title 에 영화 이름");
        assertThat(offers.list(user, conversationId())).isEmpty();
        second.put("title", "합성 영화 (09:20)");
        assertThat(candidates.receive(caller, report)).as("시각을 달리 적은 같은 영화").contains("candidates[1].slotLabel");
        second.put("title", "다른 영화 09:20");
        assertThat(candidates.receive(caller, report)).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("같은 영화의 같은 시각도 상영관을 적으면 받는다")
    void acceptsShowtimesInDifferentHalls() {
        var report = showtimes();
        ((ObjectNode)report.path("candidates").path(1)).put("slotLabel", "09:20 2관").put("title", "합성 영화 09:20");
        assertThat(candidates.receive(withChoice("BUY"), report)).contains("사람이 고를 카드");
    }


    @Test
    @DisplayName("이어 가는 사이 사람이 다른 회차를 고르면 앞 실행의 새 카드로 새 선택을 덮지 않는다")
    void laterPickSurvivesOlderRun() {
        var caller = withChoice("BUY");
        UUID id = pickShowtime(caller);
        var resumed = resumedChoice();
        clock.set(clock.instant().plusSeconds(5));
        long revision = onlyCard().lastChoice().revision();
        offers.preview(user, id, revision, new LastChoice.Selection("noon", List.of(), 2, 0, null));
        assertThat(candidates.receive(resumed, movieForTwo(12000, 24000))).contains(id.toString());
        assertThat(storedStatus(id)).isEqualTo("OPEN");
        assertThat(onlyCard().lastChoice().candidateId()).isEqualTo("noon");
    }


    @Test
    @DisplayName("금액을 읽지 못했다고 보고하면 까닭을 보이고 구매 단추 없이 같은 회차를 다시 읽을 수 있다")
    void unreadShowtimeCanBeReadAgain() {
        var caller = withChoice("BUY");
        UUID id = pickShowtime(caller);
        var unread = readyReport(id).put("quantity", 2).put("ready", false).put("failureReason", "좌석 화면을 읽지 못함");
        assertThat(candidates.report(caller, unread)).contains("확인하지 못한 조건");
        var view = onlyCard().lastChoice();
        assertThat(view.canCommit()).isFalse();
        assertThat(view.orderTotalKrw()).isNull();
        assertThat(view.conditions().failureReason()).isEqualTo("좌석 화면을 읽지 못함");
        assertThat(offers.preview(user, id, view.revision(), new LastChoice.Selection("early", List.of(), 2, 0, null)).lastChoice().loading()).isTrue();
    }


    @Test
    @DisplayName("비서가 알린 수량을 세는 말과 추천과 다른 점을 카드에 그대로 보내고, 회차마다 후보를 따로 둔다")
    void sendsWordsForCard() {
        var caller = withChoice("BUY");
        var listing = movieForTwo(30000, 60000).put("quantityUnit", "명");
        var late = ((ObjectNode)listing.path("candidates").get(0)).deepCopy();
        late.put("id", "late").put("title", "합성 영화 21:50").put("priceKrw", 28000).put("difference", "4,000원 싸지만 두 시간 늦게 시작해요");
        listing.withArray("candidates").add(late);
        listing.putObject("recommendation").put("candidateId", "movie").put("reason", "원하신 시간이에요").putArray("optionIds");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        var choice = onlyCard().lastChoice();
        assertThat(choice.quantityUnit()).isEqualTo("명");
        assertThat(choice.candidates()).extracting(row -> row.id(), row -> row.difference())
            .containsExactly(tuple("movie", null), tuple("late", "4,000원 싸지만 두 시간 늦게 시작해요"));
    }


    @Test
    @DisplayName("수량을 세는 말과 추천과 다른 점이 없거나 빈 글이면 짐작하지 않고 카드에서 빼며, 너무 길면 틀린 칸을 알린다")
    void leavesOutWordsNotTold() {
        var caller = withChoice("BUY");
        var listing = movieForTwo(30000, 60000).put("quantityUnit", "함께 보는 사람의 수 명");
        assertThat(candidates.receive(caller, listing)).contains("틀린 칸: quantityUnit.", "10자까지");
        listing.put("quantityUnit", "");
        ((ObjectNode)listing.path("candidates").get(0)).put("difference", "");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        var choice = onlyCard().lastChoice();
        assertThat(choice.quantityUnit()).isNull();
        assertThat(choice.candidates()).singleElement().satisfies(row -> {
            assertThat(row.difference()).isNull();
            assertThat(row.noShipping()).as("배송 여부를 알리지 않았으면 배송이 있는 일이다").isNull();
        });
    }


    @Test
    @DisplayName("수량을 세는 말에 숫자가 들면 카드를 만들지 않고 까닭을 알려, 세는 말만 다시 보내면 카드를 만든다")
    void refusesNumberInQuantityUnit() {
        var caller = withChoice("BUY");
        for (String unit : List.of("2명", "２명")) {
            assertThat(candidates.receive(caller, movieForTwo(30000, 60000).put("quantityUnit", unit)))
                .contains("틀린 칸: quantityUnit.", "화면이 수량을 앞에 붙이므로 숫자 없이 세는 말만", "다시 보고");
        }
        assertThat(offers.list(user, conversationId())).isEmpty();
        assertThat(candidates.receive(caller, movieForTwo(30000, 60000).put("quantityUnit", "명"))).contains("사람이 고를 카드");
        assertThat(onlyCard().lastChoice().quantityUnit()).isEqualTo("명");
    }


    @Test
    @DisplayName("우선 카드가 없어 다른 카드를 골랐다는 표시를 카드에 보내고, 함께 쓸 수 없는 포인트만 비워도 그 표시는 남는다")
    void tellsDefaultCardChanged() {
        var caller = withChoice("BUY");
        var report = comboReport(openChoice(caller), 1);
        report.putObject("preferred").put("pointsKrw", 3200).put("reason", "우선 카드가 없어 바꿨어요").put("cardChanged", true).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에").doesNotContain("모르는 칸");
        var choice = onlyCard().lastChoice();
        assertThat(choice.cardId()).isNotNull();
        assertThat(choice.conditions().refusedPointsKrw()).isEqualTo(3200);
        assertThat(choice.conditions().defaultCardChanged()).isTrue();
    }


    @Test
    @DisplayName("비서가 결제 예상액에 한 명 값만 적으면 카드를 만들지 않고 두 명 전체 금액으로 고치게 한다")
    void refusesTotalForOnePerson() {
        assertThat(candidates.receive(withChoice("BUY"), movieForTwo(30000, 30000))).contains("priceKrw", "expectedTotalKrw", "다시 보고");
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("비교가 후보에 없는 상품을 가리키면 카드를 만들지 않고 어느 칸을 고칠지 알린다")
    void refusesComparisonOfUnknownCandidate() {
        var listing = (ObjectNode)cupListing();
        listing.putArray("comparisons").addObject().put("title", "컵").put("candidateId", "mug");
        assertThat(candidates.receive(withChoice("BUY"), listing)).contains("candidateId", "비우고");
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("카드 이름에 숫자가 섞이면 저장하지 않되 카드 이름만 고치라고 알려, 고쳐 보낸 보고의 적립과 기본 카드가 남는다")
    void namesTheCardFieldToFix() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = preview(id, 1);
        report.putArray("rewards").addObject().put("pointsKrw", 0).put("expectedRewardKrw", 180);
        report.putObject("preferred").put("pointsKrw", 0).set("card", familyCard("1234"));
        var named = report.deepCopy();
        ((ObjectNode)named.path("cards").get(0)).put("issuer", "가족 36 카드");
        assertThat(candidates.report(caller, named)).contains("issuer", "글자, 공백", "빼지 말고");
        assertThat(onlyCard().lastChoice().conditions()).isNull();
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        assertThat(onlyCard().lastChoice().cardId()).isNotNull();
        assertThat(onlyCard().lastChoice().conditions().rewards()).hasSize(1);
    }


    @Test
    @DisplayName("비교의 후보 칸을 빈 값으로 보내면 연결하지 않은 비교로 받아 카드를 만든다")
    void blankComparisonLinkMeansNone() {
        var listing = (ObjectNode)cupListing();
        var rows = listing.putArray("comparisons");
        rows.addObject().put("title", "머그").put("candidateId", "").put("optionIds", "").put("discountKrw", "").put("consentCouponKrw", "");
        rows.addObject().put("title", "잔").putArray("optionIds");
        assertThat(candidates.receive(withChoice("BUY"), listing)).contains("사람이 고를 카드");
        assertThat(onlyCard().lastChoice().comparisons()).hasSize(2).allSatisfy(row -> {
            assertThat(row.candidateId()).isNull();
            assertThat(row.optionIds()).isNull();
            assertThat(row.discountKrw()).isNull();
        });
    }


    @Test
    @DisplayName("후보와 비교의 선택 칸이 빈 글이면 없는 값으로 받아 카드를 만들고, 필수 칸이 빈 글이면 만들지 않는다")
    void blankOptionalCandidateFieldsMeanNone() {
        var caller = withChoice("BUY");
        for (String required : List.of("title", "store")) {
            var broken = (ObjectNode)cupListing();
            ((ObjectNode)broken.path("candidates").get(0)).put(required, "");
            assertThat(candidates.receive(caller, broken)).contains("형식을 확인");
        }
        var listing = (ObjectNode)cupListing();
        listing.put("budgetKrw", "");
        var cup = (ObjectNode)listing.path("candidates").get(0);
        List.of("imageUrl", "compareUrl", "shippingKrw", "noShipping", "arrival", "lastPriceKrw", "lastPaidAt").forEach(key -> cup.put(key, ""));
        var row = listing.putArray("comparisons").addObject().put("title", "머그");
        List.of("store", "configuration", "unitCount", "unitLabel", "expectedTotalKrw", "expectedRewardKrw", "conditionalRewardKrw", "rewardConditions",
            "excludedReason").forEach(key -> row.put(key, ""));
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        assertThat(onlyCard().lastChoice().comparisons()).singleElement().satisfies(saved -> {
            assertThat(saved.store()).isNull();
            assertThat(saved.rewardConditions()).isNull();
            assertThat(saved.excludedReason()).isNull();
            assertThat(saved.expectedTotalKrw()).isNull();
        });
    }


    @Test
    @DisplayName("상품을 고르면 조건을 읽는 지시에 주문서나 옵션 창을 여는 단추를 누르고, 바로 결제될 수 있거나 알 수 없으면 구매 승인부터 받으라고 적는다")
    void warnsLookupAboutInstantOrderButtons() {
        preview(openChoice(withChoice("BUY")), 1);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString()
            .contains("읽지 못한 값은 주문서나 옵션 창을 여는 단추를 눌러 읽는다. 누르면 바로 결제될 수 있거나 알 수 없으면 구매 승인부터 받고, 승인받으면 누른다.");
    }


    @Test
    @DisplayName("주문서까지만 맡긴 일에서 조건을 읽을 때는 바로 결제될 수 있는 단추를 누르지 말고 읽은 금액만 보고하라고 적고, 구매 승인을 받으면 누르라고 하지 않는다")
    void neverPressesInstantOrderButtonWhenPreparing() {
        preview(openChoice(withChoice("PREPARE")), 1);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString()
            .contains("누르면 바로 결제될 수 있거나 알 수 없으면 누르지 않고 읽은 금액과 수량만 보고한다.").doesNotContain("승인받으면 누른다");
    }


    @Test
    @DisplayName("배송 없음, 배송비 0원, 배송비 모름을 따로 받아 카드에 보내고, 배송이 없다면서 배송비가 있는 후보는 받지 않는다")
    void separatesNoShippingFromFreeAndUnknown() {
        var caller = withChoice("BUY");
        var listing = JSON.readTree("""
            {"candidates":[
            {"id":"movie","title":"합성 영화 19:30","store":"합성극장","url":"https://example.com/movie","priceKrw":15000,"noShipping":true,"available":true,"options":[]},
            {"id":"free","title":"컵","store":"가게","url":"https://example.com/free","priceKrw":9000,"shippingKrw":0,"noShipping":false,"available":true,"options":[]},
            {"id":"unknown","title":"접시","store":"가게","url":"https://example.com/unknown","priceKrw":8000,"available":true,"options":[]}]}
            """);
        var movie = (ObjectNode)listing.path("candidates").get(0);
        movie.put("shippingKrw", 3000);
        assertThat(candidates.receive(caller, listing)).contains("틀린 칸: candidates[0].shippingKrw.");
        movie.remove("shippingKrw");
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        assertThat(onlyCard().lastChoice().candidates()).extracting(row -> row.noShipping(), row -> row.shippingKrw())
            .containsExactly(tuple(true, null), tuple(null, 0L), tuple(null, null));
    }


    @Test
    @DisplayName("배송 없는 상품을 고르면 조건을 읽는 지시에 배송이 없다고 알린다")
    void tellsLookupThatNothingShips() {
        var caller = withChoice("BUY");
        var listing = cupListing();
        ((ObjectNode)listing.path("candidates").get(0)).put("noShipping", true);
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        preview(onlyCard().offerId(), 1);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains("\"noShipping\":true");
    }


    @Test
    @DisplayName("배송이 없다고 알리지 않은 상품을 고르면 조건을 읽는 지시에 배송 없음 칸을 넣지 않는다")
    void leavesLookupSilentWhenShippingIsPossible() {
        preview(openChoice(withChoice("BUY")), 1);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains("lookupId").doesNotContain("noShipping");
    }


    @Test
    @DisplayName("후보 보고의 수량이나 추천이 빈 글이면 하나나 추천 없음으로 짐작하지 않고, 틀린 칸의 이름과 받는 값을 답한다")
    void namesBlankQuantityAndRecommendation() {
        var caller = withChoice("BUY");
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("quantity", ""))).contains("틀린 칸: quantity.", "1부터 99까지의 정수");
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("quantity", 100))).contains("틀린 칸: quantity.", "1부터 99까지의 정수");
        assertThat(candidates.receive(caller, ((ObjectNode)cupListing()).put("recommendation", "")))
            .contains("틀린 칸: recommendation.", "candidateId, optionIds, reason");
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("후보, 옵션, 추천, 비교의 형식이 틀리면 몇 번째 줄의 어느 칸인지 답하고 틀린 값은 되돌려 쓰지 않는다")
    void namesNestedCandidateField() {
        var caller = withChoice("BUY");
        assertThat(refusedCandidate(caller, cup -> cup.put("url", "http://wrong.example"))).contains("틀린 칸: candidates[0].url.", "https").doesNotContain("wrong.example");
        assertThat(refusedCandidate(caller, cup -> cup.put("priceKrw", "18,900원"))).contains("틀린 칸: candidates[0].priceKrw.", "정수").doesNotContain("18,900");
        assertThat(refusedCandidate(caller, cup -> cup.put("color", "파랑"))).contains("틀린 칸: candidates[0].color.", "없는 칸");
        assertThat(refusedCandidate(caller, cup -> cup.putArray("options").addObject().put("id", "blue").put("group", "색").put("label", "").put("soldOut", false)))
            .contains("틀린 칸: candidates[0].options[0].label.");
        assertThat(refusedCandidate(caller, cup -> cup.put("title", ""))).contains("틀린 칸: candidates[0].title.", "200자까지").doesNotContain("2048");
        assertThat(refusedCandidate(caller, cup -> cup.put("url", ""))).contains("틀린 칸: candidates[0].url.", "https", "2048자까지");

        var recommended = (ObjectNode)cupListing();
        recommended.putObject("recommendation").put("candidateId", "mug").put("reason", "가장 싸다").putArray("optionIds");
        assertThat(candidates.receive(caller, recommended)).contains("틀린 칸: recommendation.candidateId.");
        var optioned = (ObjectNode)cupListing();
        optioned.putObject("recommendation").put("candidateId", "cup").put("reason", "가장 싸다").putArray("optionIds").add("blue");
        assertThat(candidates.receive(caller, optioned)).contains("틀린 칸: recommendation.optionIds.");
        var compared = (ObjectNode)cupListing();
        var rows = compared.putArray("comparisons");
        rows.addObject().put("title", "컵");
        rows.addObject().put("title", "머그").put("unitCount", 0);
        assertThat(candidates.receive(caller, compared)).contains("틀린 칸: comparisons[1].unitCount.", "1 이상");
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("조건 보고의 칸이 틀리면 그 칸의 이름을 답하고 조회를 열어 두어, 고친 보고를 받는다")
    void namesConditionField() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        assertThat(candidates.report(caller, report.deepCopy().put("quantity", ""))).contains("틀린 칸: quantity.", "1부터 99까지의 정수");
        assertThat(candidates.report(caller, report.deepCopy().put("shippingKrw", -1))).contains("틀린 칸: shippingKrw.", "0 이상");
        assertThat(candidates.report(caller, report.deepCopy().put("lookupId", "모름"))).contains("틀린 칸: lookupId.");
        var untold = report.deepCopy();
        untold.remove("ready");
        assertThat(candidates.report(caller, untold)).contains("틀린 칸: ready.", "true 또는 false");
        assertThat(onlyCard().lastChoice().conditions()).isNull();
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
    }


    @Test
    @DisplayName("적립과 기본값의 빈 칸은 없는 것으로 받아 적립과 기본 카드가 남고, 버린 값이 있다고 답하지 않는다")
    void blankRewardAndDefaultFieldsMeanNone() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        report.putArray("rewards").addObject().put("card", "").put("pointsKrw", 0).put("expectedRewardKrw", 180).put("conditionalRewardKrw", "")
            .put("rewardConditions", "");
        report.putObject("preferred").put("pointsKrw", "").put("reason", "").put("leaveCardEmpty", "").put("cardChanged", "").set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에").doesNotContain("저장하지 않은 값");
        var choice = onlyCard().lastChoice();
        assertThat(choice.cardId()).isNotNull();
        assertThat(choice.conditions().rewards()).singleElement().satisfies(row -> {
            assertThat(row.expectedRewardKrw()).isEqualTo(180);
            assertThat(row.rewardConditions()).isNull();
        });
    }


    @Test
    @DisplayName("적립 줄이나 기본값을 버리면 어느 값을 까닭과 함께 버렸는지 비서에게 답한다")
    void answersWhatWasDropped() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        var rows = report.putArray("rewards");
        rows.addObject().put("pointsKrw", "").put("expectedRewardKrw", 100);
        rows.addObject().put("pointsKrw", 0).put("expectedRewardKrw", 180);
        rows.addObject().put("pointsKrw", 0).put("expectedRewardKrw", 200);
        report.putObject("preferred").put("pointsKrw", 18901).put("reason", "늘 쓰는 카드예요").set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("저장하지 않은 값", "rewards 1번째 줄", "rewards 3번째 줄", "preferred.pointsKrw", "preferred.reason")
            .doesNotContain("rewards 2번째 줄", "preferred.card");
        assertThat(onlyCard().lastChoice().cardId()).isNotNull();
    }


    @Test
    @DisplayName("주문서 준비만 맡긴 일은 기본값을 적용하지 않고 그 사실을 답한다")
    void answersWhatPreparationDrops() {
        var caller = withChoice("PREPARE");
        var report = preview(openChoice(caller), 1);
        report.putObject("preferred").put("pointsKrw", 0).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("저장하지 않은 값", "주문서 준비만");
    }


    @Test
    @DisplayName("합계를 읽지 못한 조회는 적립과 쓸 포인트를 저장하지 않고 그 사실을 답한다")
    void answersWhatUnreadTotalDrops() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        report.remove("orderTotalKrw");
        report.put("ready", false).put("failureReason", "합계를 읽지 못했어요");
        report.putArray("rewards").addObject().put("pointsKrw", 0).put("expectedRewardKrw", 180);
        report.putObject("preferred").put("pointsKrw", 0).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("저장하지 않은 값", "rewards 전체", "preferred.pointsKrw(조건을 다 읽지 못해");
    }


    /** 가족카드는 2,000원 할인을 주지만 포인트와 함께 쓸 수 없고, 다른카드는 포인트를 쓸 수 있으나 합계를 하나만 읽은 20,000원 주문서다. */
    private ObjectNode comboReport(UUID id, long revision) {
        var report = preview(id, revision);
        report.put("orderSubtotalKrw", 20000).put("orderTotalKrw", 20000).put("balanceKrw", 3200).put("usableKrw", 3200);
        report.withArray("cards").add(otherCard());
        var rows = report.putArray("combinations");
        rows.addObject().put("pointsKrw", 0).put("discountKrw", 2000).put("orderTotalKrw", 18000).set("card", familyCard("1234"));
        rows.addObject().put("unavailableReason", "카드 할인은 포인트와 함께 쓸 수 없어요").set("card", familyCard("1234"));
        rows.addObject().put("pointsKrw", 3200).put("discountKrw", 0).put("orderTotalKrw", 20000).set("card", otherCard());
        return report;
    }


    private static ObjectNode otherCard() {
        return JSON.createObjectNode().put("issuer", "다른카드").put("lastFour", "5678");
    }


    private static LastChoice.Selection paying(long points, UUID card) {
        return new LastChoice.Selection("cup", List.of(), 1, points, card);
    }


    @Test
    @DisplayName("카드 할인과 포인트 사용이 겹치지 않는 주문은 읽은 조합의 합계로만 맡기고 할인과 포인트를 함께 뺀 금액이나 읽지 않은 조합은 거절한다")
    void commitsOnlyReadCombinations() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        assertThat(candidates.report(caller, comboReport(id, 1))).contains("조건을 카드에");
        var choice = onlyCard().lastChoice();
        UUID family = choice.conditions().cards().getFirst().id();
        UUID other = choice.conditions().cards().getLast().id();
        assertThat(choice.conditions().combinations()).hasSize(3);
        assertThat(choice.conditions().combinations().get(1).unavailableReason()).contains("함께 쓸 수 없어요");
        assertThat(choice.chargeKrw()).isNull();
        long revision = choice.revision();
        for (var refused : List.of(paying(3200, family), paying(0, other), paying(1000, other))) {
            assertThatThrownBy(() -> offers.commitChoice(user, id, revision, refused, ChoiceIntent.BUY)).isInstanceOf(ApiException.class);
        }
        var chosen = offers.commitChoice(user, id, revision, paying(3200, other), ChoiceIntent.BUY).lastChoice();
        assertThat(chosen.orderTotalKrw()).isEqualTo(20000);
        assertThat(chosen.chargeKrw()).isEqualTo(16800);
    }


    @Test
    @DisplayName("맡기기 전에는 맡긴 표시가 없고, 맡긴 뒤에는 카드를 그만두어 닫혀도 맡긴 표시와 맡긴 합계가 남는다")
    void keepsCommittedMark() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, comboReport(id, 1));
        var ready = onlyCard().lastChoice();
        assertThat(ready.committed()).isNull();
        offers.commitChoice(user, id, ready.revision(), paying(0, ready.conditions().cards().getFirst().id()), ChoiceIntent.BUY);
        assertThat(onlyCard().lastChoice().committed()).isTrue();
        var closed = offers.cancel(user, id).lastChoice();
        assertThat(closed.stage()).isEqualTo(ChoiceStage.CLOSED);
        assertThat(closed.committed()).isTrue();
        assertThat(closed.orderTotalKrw()).isEqualTo(18000);
    }


    @Test
    @DisplayName("사람이 할인한 합계보다 큰 포인트로 합계를 물으면 비서가 그 카드의 합계를 보고했을 때 다시 요구하지 않고 조회를 끝낸다")
    void acceptsPointsAboveTotal() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = comboReport(id, 1).put("balanceKrw", 30000).put("usableKrw", 30000);
        candidates.report(caller, report);
        var choice = onlyCard().lastChoice();
        offers.preview(user, id, choice.revision(), paying(19000, choice.conditions().cards().getFirst().id()));
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().getFirst();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        report.put("lookupId", data.path("lookupId").asString()).put("revision", data.path("revision").longValue());
        report.putArray("combinations").addObject().put("discountKrw", 2000).put("orderTotalKrw", 18000).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var reread = onlyCard().lastChoice();
        assertThat(reread.loading()).isFalse();
        assertThat(reread.chargeKrw()).isNull();
        assertThatThrownBy(() -> offers.commitChoice(user, id, reread.revision(), paying(19000, reread.cardId()), ChoiceIntent.BUY)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("포인트 전액을 고르려는데 카드의 줄만 보고하면 카드를 비운 줄을 요구하고, 그 줄을 보고하면 카드 없이 청구액 0원으로 맡긴다")
    void asksCardlessRowForWholePoints() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = comboReport(id, 1).put("balanceKrw", 30000).put("usableKrw", 30000);
        report.putArray("combinations").addObject().put("discountKrw", 0).put("orderTotalKrw", 20000).set("card", familyCard("1234"));
        report.putObject("preferred").put("pointsKrw", 20000).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("빠진 조합: 카드 없이, 포인트 20000원");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
        report.withArray("combinations").addObject().put("pointsKrw", 20000).put("discountKrw", 0).put("orderTotalKrw", 20000);
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var choice = onlyCard().lastChoice();
        assertThat(choice.cardId()).isNull();
        assertThat(offers.commitChoice(user, id, choice.revision(), paying(20000, null), ChoiceIntent.BUY).lastChoice().chargeKrw()).isZero();
    }


    @Test
    @DisplayName("비서가 고른 카드와 포인트의 줄이 없으면 그 카드와 포인트를, 카드를 정하지 않았으면 포인트만 짚어 다시 보고하게 한다")
    void namesMissingCombination() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = comboReport(id, 1);
        report.putObject("preferred").put("pointsKrw", 1000).set("card", otherCard());
        assertThat(candidates.report(caller, report)).contains("빠진 조합: 카드 다른카드 •••• 5678, 포인트 1000원");
        report.putObject("preferred").put("pointsKrw", 1000);
        report.withArray("combinations").remove(1);
        assertThat(candidates.report(caller, report)).contains("빠진 조합: cards 의 카드 가운데 하나, 포인트 1000원");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
    }


    @Test
    @DisplayName("기억한 포인트가 카드 할인과 함께 쓸 수 없으면 포인트를 비우고 할인한 합계와 까닭을 응답한다")
    void clearsConflictingDefaultPoints() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = comboReport(id, 1);
        report.putObject("preferred").put("pointsKrw", 3200).put("reason", "포인트를 모두 써요").set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("조건을 카드에", "preferred.pointsKrw");
        var choice = onlyCard().lastChoice();
        assertThat(choice.pointsKrw()).isZero();
        assertThat(choice.conditions().refusedPointsKrw()).isEqualTo(3200);
        assertThat(choice.chargeKrw()).isEqualTo(18000);
        assertThat(choice.conditions().defaultReason()).isNull();
        var chosen = offers.commitChoice(user, id, choice.revision(), paying(0, choice.cardId()), ChoiceIntent.BUY).lastChoice();
        assertThat(chosen.orderTotalKrw()).isEqualTo(18000);
    }


    @Test
    @DisplayName("합계를 읽지 않은 카드로 다시 읽기를 청하면 그 카드와 포인트를 비서에게 알리고 그 조합이 든 보고만 받는다")
    void rereadsAskedCombination() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, comboReport(id, 1));
        var choice = onlyCard().lastChoice();
        UUID other = choice.conditions().cards().getLast().id();
        offers.preview(user, id, choice.revision(), paying(0, other));
        String input = waits.of(subtaskId, Instant.EPOCH).inputs().getFirst();
        assertThat(input).contains("다른카드 •••• 5678", "combinations");
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", data.path("revision").longValue()).put("shippingKrw", 0).put("discountKrw", 0).put("orderSubtotalKrw", 20000)
            .put("orderTotalKrw", 20000).put("quantity", 1).put("pointsSupported", false).put("cardsSupported", true).put("ready", true);
        report.putArray("options");
        report.putArray("cards").add(familyCard("1234")).add(otherCard());
        report.putObject("preferred").put("pointsKrw", 0).put("reason", "늘 쓰는 카드예요").set("card", familyCard("1234"));
        report.putArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 2000).put("orderTotalKrw", 18000).set("card", familyCard("1234"));
        assertThat(candidates.report(caller, report)).contains("combinations", "다시 보고", "빠진 조합: 카드 다른카드 •••• 5678, 포인트 0원");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
        report.withArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 500).put("orderTotalKrw", 19500).set("card", otherCard());
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
        var reread = onlyCard().lastChoice();
        assertThat(reread.cardId()).isEqualTo(reread.conditions().cards().getLast().id());
        assertThat(reread.chargeKrw()).isEqualTo(19500);
        assertThat(reread.conditions().defaultReason()).isNull();
    }


    @Test
    @DisplayName("조합의 합계가 맞지 않거나 목록에 없는 카드이거나 조합을 보내지 않으면 저장하지 않고 고칠 칸을 알린다")
    void refusesBrokenCombinations() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var report = comboReport(id, 1);
        var wrongTotal = report.deepCopy();
        ((ObjectNode)wrongTotal.path("combinations").get(0)).put("orderTotalKrw", 14800);
        var unlisted = report.deepCopy();
        ((ObjectNode)unlisted.path("combinations").get(0)).set("card", familyCard("9999"));
        var both = report.deepCopy();
        ((ObjectNode)both.path("combinations").get(0)).put("unavailableReason", "까닭");
        var missing = report.deepCopy();
        missing.remove("combinations");
        for (var broken : List.of(wrongTotal, unlisted, both, missing)) {
            assertThat(candidates.report(caller, broken)).contains("combinations", "다시 보고");
            assertThat(onlyCard().lastChoice().loading()).isTrue();
        }
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
    }


    @Test
    @DisplayName("조합 줄의 칸 하나가 틀리면 몇 번째 줄의 어느 칸인지 답하고, 줄의 구성이나 합계가 틀리면 조합의 규칙을 답하며, 모두 조회를 열어 둔다")
    void namesCombinationField() {
        var caller = withChoice("BUY");
        var report = comboReport(openChoice(caller), 1);
        assertThat(brokenCombination(caller, report, row -> row.set("card", familyCard("9999")))).contains("틀린 칸: combinations[0].card.", "cards 에 넣은 카드").doesNotContain("9999");
        assertThat(brokenCombination(caller, report, row -> row.put("orderTotalKrw", "18,000원"))).contains("틀린 칸: combinations[0].orderTotalKrw.", "정수").doesNotContain("18,000");
        assertThat(brokenCombination(caller, report, row -> row.put("pointsKrw", -1))).contains("틀린 칸: combinations[0].pointsKrw.", "0 이상");
        assertThat(brokenCombination(caller, report, row -> row.put("color", "파랑"))).contains("틀린 칸: combinations[0].color.", "없는 칸");
        assertThat(brokenCombination(caller, report, row -> row.put("orderTotalKrw", 14800))).contains("combinations 의 줄이 틀렸다", "orderSubtotalKrw 에 shippingKrw 를 더하고");
        assertThat(brokenCombination(caller, report, row -> row.put("unavailableReason", "까닭"))).contains("combinations 의 줄이 틀렸다", "unavailableReason 만 넣는다");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
        assertThat(candidates.report(caller, report)).contains("조건을 카드에");
    }


    private String brokenCombination(AgentExecution caller, ObjectNode report, Consumer<ObjectNode> broken) {
        var copy = report.deepCopy();
        broken.accept((ObjectNode)copy.path("combinations").get(0));
        return candidates.report(caller, copy);
    }


    private static ObjectNode familyCard(String lastFour) {
        return JSON.createObjectNode().put("issuer", "가족카드").put("lastFour", lastFour);
    }


    /** 조회 결과 없이 동의만 적는다. 기록 번호를 돌려준다. */
    private String tryConsent(AgentExecution caller, JsonNode lookup) {
        String saved = candidates.report(caller, consentReport(lookup, JSON.createObjectNode().put("coupon", "소식 쿠폰").put("state", "TRYING")));
        assertThat(saved).contains("state=");
        return saved.substring(saved.indexOf("consentId=") + 10, saved.indexOf("consentId=") + 46);
    }


    private String settle(AgentExecution caller, JsonNode lookup, String consentId, String state) {
        return candidates.report(caller, consentReport(lookup, JSON.createObjectNode().put("consentId", consentId).put("state", state)));
    }


    private static ObjectNode consentReport(JsonNode lookup, ObjectNode consent) {
        var body = JSON.createObjectNode().put("offerId", lookup.path("offerId").asString()).put("lookupId", lookup.path("lookupId").asString())
            .put("revision", lookup.path("revision").longValue());
        body.set("consent", consent);
        return body;
    }


    @Test
    @DisplayName("동의 기록은 조회 결과와 따로 남고 같은 판매처와 쿠폰은 한 줄이며, 바뀔 수 있는 줄만 다음 조회의 입력에 넣는다")
    void recordsConsentApartFromConditions() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var first = preview(id, 1);
        String consent = tryConsent(caller, first);
        assertThat(tryConsent(caller, first)).isEqualTo(consent);
        assertThat(onlyCard().lastChoice().revision()).isEqualTo(first.path("revision").longValue());
        assertThat(onlyCard().lastChoice().consents()).singleElement().satisfies(row -> {
            assertThat(row.store()).isEqualTo("가게");
            assertThat(row.state().name()).isEqualTo("TRYING");
        });

        // 기록한 뒤에도 같은 조회 번호로 조건을 보고하고, 다시 읽어도 기록이 남는다.
        assertThat(candidates.report(caller, first)).contains("조건을 카드에");
        var second = preview(id, 3);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains(consent, "TRYING", "소식 쿠폰");
        // 앞 조회의 시도는 이미 소식을 받는 중이라는 것만으로 누르지 않은 것이 되지 않는다.
        assertThat(settle(caller, second, consent, "ALREADY")).contains("TRYING");
        assertThat(settle(caller, second, consent, "RECEIVED")).contains("RECEIVED", "다시 누르지 않는다");
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().doesNotContain(consent);
        assertThat(candidates.report(caller, second)).contains("조건을 카드에");
        assertThat(onlyCard().lastChoice().consents()).singleElement().satisfies(row -> assertThat(row.state().name()).isEqualTo("RECEIVED"));
    }


    @Test
    @DisplayName("동의 단추는 시도를 새로 적었을 때만 누르게 하고, 같은 조회나 수량을 바꾼 조회에서 다시 시도하면 결과만 확인하게 한다")
    void allowsPressOnlyForNewTry() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var first = preview(id, 1);
        var attempt = JSON.createObjectNode().put("coupon", "소식 쿠폰").put("state", "TRYING");
        assertThat(candidates.report(caller, consentReport(first, attempt))).contains("state=TRYING", "한 번 누르고");
        assertThat(candidates.report(caller, consentReport(first, attempt))).contains("state=TRYING", "앞에서 시도한 기록", "누르지 않고").doesNotContain("한 번 누르고");
        var second = preview(id, 2);
        assertThat(candidates.report(caller, consentReport(second, attempt))).contains("state=TRYING", "앞에서 시도한 기록").doesNotContain("한 번 누르고");
        assertThat(onlyCard().lastChoice().consents()).hasSize(1);
    }


    @Test
    @DisplayName("동의와 함께 조건을 보내며 ready 를 빠뜨리면 조건을 저장하지 않았다고 알린다")
    void tellsConditionsWithoutReadyAreDropped() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        var attempt = JSON.createObjectNode().put("coupon", "소식 쿠폰").put("state", "TRYING");
        assertThat(candidates.report(caller, consentReport(report, attempt))).doesNotContain("저장하지 않았다");
        report.remove("ready");
        report.set("consent", attempt);
        assertThat(candidates.report(caller, report)).contains("consentId=", "조건은 저장하지 않았다");
        assertThat(onlyCard().lastChoice().loading()).isTrue();
    }


    @Test
    @DisplayName("새 동의 시도와 함께 온 조건은 저장하지 않고 조회를 열어 두며, 결과 갱신과 함께 온 조건은 저장한다")
    void keepsLookupOpenWhenConditionsComeWithNewTry() {
        var caller = withChoice("BUY");
        var report = preview(openChoice(caller), 1);
        var together = report.deepCopy();
        together.set("consent", JSON.createObjectNode().put("coupon", "소식 쿠폰").put("state", "TRYING"));
        String answer = candidates.report(caller, together);
        assertThat(answer).contains("한 번 누르고", "조건은 저장하지 않았다").doesNotContain("조건을 카드에");
        assertThat(onlyCard().lastChoice().loading()).isTrue();

        String consent = answer.substring(answer.indexOf("consentId=") + 10, answer.indexOf("consentId=") + 46);
        report.set("consent", JSON.createObjectNode().put("consentId", consent).put("state", "RECEIVED"));
        assertThat(candidates.report(caller, report)).contains("state=RECEIVED", "조건을 카드에");
        assertThat(onlyCard().lastChoice().loading()).isFalse();
    }


    @Test
    @DisplayName("이미 소식을 받던 판매처는 응답에 넣지 않고, 지난 조회나 없는 기록 번호로는 동의를 새로 적지 못한다")
    void hidesAlreadySubscribedAndRefusesStaleTry() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var first = preview(id, 1);
        assertThat(settle(caller, first, tryConsent(caller, first), "ALREADY")).contains("ALREADY");
        assertThat(onlyCard().lastChoice().consents()).isNull();
        var second = preview(id, 2);
        var other = JSON.createObjectNode().put("coupon", "다른 쿠폰").put("state", "TRYING");
        assertThat(candidates.report(caller, consentReport(first, other))).contains("누르지 않는다").doesNotContain("consentId=");
        assertThat(settle(caller, second, UUID.randomUUID().toString(), "RECEIVED")).contains("적지 않았다");
        assertThat(onlyCard().lastChoice().consents()).isNull();
        assertThat(onlyCard().lastChoice().loading()).isTrue();
    }


    @Test
    @DisplayName("맡긴 뒤 다시 고르면 동의 기록을 새 카드로 옮기고, 늦게 온 결과는 닫힌 카드와 새 카드의 원래 판매처에 함께 적는다")
    void consentSurvivesReselect() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var first = preview(id, 1);
        String consent = tryConsent(caller, first);
        candidates.report(caller, first);
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 18900, null), ChoiceIntent.BUY);
        var next = offers.preview(user, id, 4, CUP);
        assertThat(next.offerId()).isNotEqualTo(id);
        assertThat(next.lastChoice().consents()).singleElement().satisfies(row -> assertThat(row.id()).hasToString(consent));

        assertThat(settle(caller, first, consent, "NOT_RECEIVED")).contains("NOT_RECEIVED");
        assertThat(offers.list(user, conversationId())).hasSize(2).allSatisfy(card -> assertThat(card.lastChoice().consents()).singleElement()
            .satisfies(row -> {
                assertThat(row.store()).isEqualTo("가게");
                assertThat(row.state().name()).isEqualTo("NOT_RECEIVED");
            }));
        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
        assertThat(next.lastChoice().loading()).isTrue();
    }


    @Test
    @DisplayName("조회 중에 그만두면 새 동의는 받지 않고, 이미 시도한 동의는 닫힌 카드에 남아 늦은 결과로만 바뀐다")
    void consentSurvivesCancel() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var pending = preview(id, 1);
        String consent = tryConsent(caller, pending);
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        offers.cancel(user, id);
        assertThat(onlyCard().lastChoice().consents()).singleElement().satisfies(row -> assertThat(row.state().name()).isEqualTo("TRYING"));

        var other = JSON.createObjectNode().put("coupon", "다른 쿠폰").put("state", "TRYING");
        assertThat(candidates.report(caller, consentReport(pending, other))).contains("누르지 않는다").doesNotContain("consentId=");
        assertThat(settle(caller, pending, consent, "RECEIVED")).contains("RECEIVED");
        assertThat(onlyCard().lastChoice().consents()).singleElement().satisfies(row -> assertThat(row.state().name()).isEqualTo("RECEIVED"));
        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
        assertThat(subtaskStatus()).isEqualTo("STOPPED");
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).isEmpty();
    }


    @Test
    @DisplayName("선택 기한이 지나도 동의 기록과 늦은 결과가 남고, 다시 찾기로 새로 만든 카드도 그 기록을 이어받는다")
    void consentSurvivesExpiry() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var pending = preview(id, 1);
        String consent = tryConsent(caller, pending);
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        var other = JSON.createObjectNode().put("coupon", "다른 쿠폰").put("state", "TRYING");
        assertThat(candidates.report(caller, consentReport(pending, other))).contains("누르지 않는다").doesNotContain("consentId=");
        assertThat(settle(caller, pending, consent, "NOT_RECEIVED")).contains("NOT_RECEIVED");
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        assertThat(offers.retry(user, id).lastChoice().consents()).singleElement().satisfies(row -> assertThat(row.state().name()).isEqualTo("NOT_RECEIVED"));
        // 다시 찾기로 이어 가는 새 실행이 새 카드를 만든다.
        String resumed = sessionIn(subtaskId);
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true, question_message_id = ? where hermes_session_id = ?",
            caller.questionMessageId(), resumed);
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        var searching = owners.resolve(profile, resumed, resumed);
        assertThat(candidates.receive(searching, cupListing())).contains("사람이 고를 카드");
        assertThat(consentStates()).containsExactly(List.of("NOT_RECEIVED"), List.of("NOT_RECEIVED"));
        assertThat(settle(searching, pending, consent, "RECEIVED")).contains("RECEIVED");
        assertThat(consentStates()).containsExactly(List.of("RECEIVED"), List.of("RECEIVED"));
    }


    /** 이 대화의 카드마다 응답에 남은 동의 기록의 상태다. */
    private List<List<String>> consentStates() {
        return offers.list(user, conversationId()).stream()
            .map(card -> card.lastChoice().consents() == null ? List.<String>of() : card.lastChoice().consents().stream().map(row -> row.state().name()).toList())
            .toList();
    }


    @Test
    @DisplayName("두 기기가 같은 주문서 준비를 확정하면 한 번만 저장하고 타인과 예전 결제 승인 경로는 거절한다")
    void concurrentPreparation() throws Exception {
        var caller = withChoice("PREPARE");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var stranger = new CurrentUser(otherUser(), "other@example.com", "다른 사용자", 1L, UserRole.MEMBER);
        assertThatThrownBy(() -> offers.preview(stranger, id, 3, CUP))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND));
        assertThatThrownBy(() -> offers.commitChoice(stranger, id, 3, CUP, ChoiceIntent.PREPARE))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND));
        var results = race(() -> offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE),
            () -> offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE));
        assertThat(results).containsExactlyInAnyOrder(true, false);
        var previous = new PurchaseApprovalDecision(4, PurchaseApprovalDecision.Decision.APPROVE, null, null);
        assertThatThrownBy(() -> offers.decidePurchase(user, id, previous)).isInstanceOf(ApiException.class);
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).singleElement().asString().contains("PREPARE");
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("선택과 취소가 겹치면 취소된 카드에는 다시 실행할 입력을 남기지 않는다")
    void cancelWhileCommitting() throws Exception {
        var caller = withChoice("PREPARE");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var results = race(() -> offers.commitChoice(user, id, 3, CUP, ChoiceIntent.PREPARE), () -> offers.cancel(user, id));
        assertThat(results.getLast()).isTrue();
        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
        assertThat(waits.of(subtaskId, Instant.EPOCH).inputs()).isEmpty();
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("브라우저와 플러그인이 동시에 보내도 브라우저 카드만 열고 자동 선택하지 않는다")
    void concurrentCandidateSources() throws Exception {
        var caller = withChoice("BUY");
        var browser = new AtomicReference<String>();
        var plugin = new AtomicReference<String>();

        var results = race(() -> browser.set(candidates.receive(caller, cupListing())),
            () -> plugin.set(showCard(session, UUID.randomUUID().toString(), PICK)));

        assertThat(results).containsExactly(true, true);
        var card = onlyCard();
        assertThat(card.status()).isEqualTo("OPEN");
        assertThat(browser.get()).contains(card.offerId().toString());
        assertThat(plugin.get()).contains("기본 비서");
        assertThat(offerCalls.get()).isZero();
        assertThat(waits.of(subtaskId, Instant.EPOCH).human()).isTrue();
        assertThat(approvalRows()).isZero();
    }


    private static List<Boolean> race(Runnable first, Runnable second) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> runTogether(start, first));
            var right = pool.submit(() -> runTogether(start, second));
            return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        }
    }


    private static boolean runTogether(CyclicBarrier start, Runnable action) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return true;
        } catch (ApiException ex) {
            return false;
        }
    }


    @Test
    @DisplayName("배송지와 카드 정보는 봉인하고 봉인을 읽지 못하면 카드와 선택 권한을 내주지 않는다")
    void sealedChoiceRequired() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        var stored = jdbc.queryForMap("select choice, checkout_draft from product_offer where user_id = ?", user.id());
        assertThat(stored.get("choice")).isNull();
        assertThat(stored.get("checkout_draft").toString()).doesNotContain("가족카드", "집", "lastFour");
        jdbc.update("update product_offer set checkout_draft = 'broken' where user_id = ?", user.id());
        assertThat(offers.list(user, conversationId())).isEmpty();
        assertThatThrownBy(() -> offers.preview(user, id, 3, CUP)).isInstanceOf(ApiException.class);
        assertThat(approvalRows()).isZero();
    }


    @Autowired
    PurchaseRequests purchases;


    @Test
    @DisplayName("플러그인을 먼저 부른 질문도 그 뒤에 구매를 한 번 등록하고, 등록만으로는 고를 카드나 결제 승인이 생기지 않는다")
    void registersPurchaseAfterPluginRead() {
        var caller = owners.resolve(profile, session, session);
        jdbc.update("update agent_execution set last_choice = true where id = ?", caller.id());

        assertThat(showCard(session, UUID.randomUUID().toString(), null)).contains("기본 비서");

        assertThat(offerCalls.get()).isZero();
        assertThat(registerPurchase(caller)).contains(caller.questionMessageId());
        assertThat(registerPurchase(caller)).as("한 질문에 한 번").isEmpty();
        assertThat(offers.list(user, conversationId())).isEmpty();
        assertThat(approvalRows()).isZero();
    }


    private Optional<Long> registerPurchase(AgentExecution caller) {
        return tx().execute(status -> purchases.register(user.id(), caller.conversationId(), caller.id()));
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


    private String refusedCandidate(AgentExecution caller, Consumer<ObjectNode> broken) {
        var listing = cupListing();
        broken.accept((ObjectNode)listing.path("candidates").get(0));
        return candidates.receive(caller, listing);
    }


    private UUID openChoice(AgentExecution caller) {
        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드");
        return onlyCard().offerId();
    }


    private ObjectNode preview(UUID id, long revision) {
        var view = offers.preview(user, id, revision, CUP);
        assertThat(view.lastChoice().loading()).isTrue();
        return readyReport(id);
    }


    /** 지금 열린 조회의 번호와 개정으로 조건을 모두 읽었다는 보고다. */
    private ObjectNode readyReport(UUID id) {
        String input = offerWaits.of(subtaskId, null).inputs().getFirst();
        var data = JSON.readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1));
        var report = JSON.createObjectNode().put("offerId", id.toString()).put("lookupId", data.path("lookupId").asString())
            .put("revision", data.path("revision").longValue()).put("shippingKrw", 0).put("discountKrw", 0)
            .put("orderSubtotalKrw", 18900).put("orderTotalKrw", 18900).put("destination", "집").put("quantity", 1)
            .put("pointsSupported", true).put("balanceKrw", 20000).put("usableKrw", 18900).put("cardsSupported", true).put("ready", true);
        report.putArray("options");
        report.putArray("cards").add(JSON.createObjectNode().put("issuer", "가족카드").put("lastFour", "1234"));
        report.putArray("combinations").addObject().put("pointsKrw", 0).put("discountKrw", 0).put("orderTotalKrw", 18900);
        report.withArray("combinations").addObject().put("discountKrw", 0).put("orderTotalKrw", 18900);
        return report;
    }


    @BeforeEach
    void offerCatalog() throws Exception {
        linkPurchaseQuestion(session, false);
        offer = (ObjectNode)JSON.readTree(Files.readString(Path.of("../test/resources/offer-snapshot-v1.json"))).get("cases").get(0)
            .get("payload").deepCopy();
        ObjectNode first = (ObjectNode)offer.get("sellers").get(0);
        first.put("url", ProductOffersTest.SELLER_URL).put("price_krw", 10000);
        ObjectNode color = JSON.createObjectNode().put("name", "색상");
        color.putArray("values").add(JSON.createObjectNode().put("label", "빨강").put("extra_krw", 0).put("sold_out", false));
        first.putArray("options").add(color);
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::offered).toList()).when(hermes).readCatalog();
        doAnswer(invocation -> {
            offerCalls.incrementAndGet();
            offerArgs.set(invocation.getArgument(3));
            return CallResult.success(offer);
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        resetCache();
        subtaskId = inSubtask("PAUSED");
    }


    @AfterEach
    void forget() {
        resetCache();
    }


    @Test
    @DisplayName("하위 작업이 띄운 열린 카드는 사람 손 기다림이라 줄이 확인 필요이고, 하나짜리 일도 곧바로 카드로 보이며 줄에 카드 번호가 있다")
    void openOfferIsHumanWait() {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();

        var state = waits.of(subtaskId, since);
        assertThat(state.human()).isTrue();
        assertThat(state.timedOut()).isFalse();
        assertThat(state.blocked()).isTrue();

        TaskCardView card = workCard();
        assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(card.subtasks().getFirst().state()).isEqualTo(SubtaskLineState.NEEDS_ACTION);
        assertThat(card.subtasks().getFirst().offerIds()).containsExactly(offerId);
    }


    @Test
    @DisplayName("카드의 수명이 지나면 사람 손이 아니라 시간 지남으로 멈추고, 줄과 카드가 시간 지남이다")
    void expiredOfferTimesOut() {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        var state = waits.of(subtaskId, since);
        assertThat(state.human()).isFalse();
        assertThat(state.timedOut()).isTrue();
        assertThat(state.blocked()).as("시간 지남도 다시 실행하지 않는다").isTrue();
        assertThat(state.inputs()).isEmpty();

        TaskCardView card = workCard();
        assertThat(card.state()).isEqualTo(TaskCardState.TIMED_OUT);
        assertThat(card.subtasks().getFirst().state()).isEqualTo(SubtaskLineState.TIMED_OUT);

        StatusLine line = statusLine();
        assertThat(line.status()).isEqualTo("TIMED_OUT");
        assertThat(line.note()).contains("새 사용자 구매 요청은 새 일로 바로 맡긴다");
        assertThat(line.waiting()).isFalse();
    }


    @Test
    @DisplayName("사용자가 이미 고른 카드의 기한이 지나면 상태 조회가 정하지 않았다고 하지 않고, 기한이 지난 것과 다시 찾기를 알린다")
    void expiredPickedCardDoesNotBlameUser() {
        pickShowtime(withChoice("BUY"));
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        assertThat(onlyCard().lastChoice().stage().name()).isEqualTo("EXPIRED");
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);

        StatusLine line = statusLine();
        assertThat(line.status()).isEqualTo("TIMED_OUT");
        assertThat(line.note()).startsWith("카드의 기한이 지나 멈췄다.").contains("「다시 찾기」를 누르면 이어 가고", "새로 부탁해도 된다")
            .doesNotContain("정하지 않", "고르지 않");
    }


    /** 새 대화 답이 상태 조회로 읽은 그 하위 작업의 줄이다. {@code waiting} 은 기다리는 것이 적혔는지다. */
    private record StatusLine(String status, String note, boolean waiting) {
    }


    private StatusLine statusLine() {
        String answerSession = "new-request-" + UUID.randomUUID();
        var base = owners.resolve(profile, session, session);
        var answer = runs.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(base.agentId()).profileName(profile)
            .conversationId(base.conversationId()).hermesSessionId(answerSession).costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
        var actor = new McpCaller(user, answer, new McpCallContext(answerSession, answerSession, "status"));
        var status = statusTool.call(actor, new AgentStatusArguments(null, subtaskId, null));
        var line = JSON.readTree(status.text()).path("subtasks").get(0);
        return new StatusLine(line.path("status").asString(), line.path("note").asString(), line.has("waiting_for"));
    }


    @Test
    @DisplayName("같은 하위 작업이 새 카드를 띄우면 수명이 지난 앞 카드는 시간 지남으로 세지 않아, 새 카드를 고른 뒤 하위 작업이 멈춘 채 남지 않는다")
    void supersededExpiredOfferDoesNotBlock() throws Exception {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        showCard(UUID.randomUUID().toString());
        UUID fresh = offers.list(user, conversationId()).getLast().offerId();

        var waiting = waits.of(subtaskId, since);
        assertThat(waiting.timedOut()).isFalse();
        assertThat(waiting.human()).isTrue();
        assertThat(workCard().subtasks().getFirst().state()).isEqualTo(SubtaskLineState.NEEDS_ACTION);

        offers.choose(user, fresh, new OfferChoice(0, Map.of("색상", "빨강"), 1));
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(waits.of(subtaskId, since).blocked()).as("고른 뒤에는 옛 카드 때문에 멈추지 않는다").isFalse();
    }


    @Test
    @DisplayName("하위 작업이 다른 에이전트에게 맡겨 그 손자가 띄운 카드를 고르면, 다시 실행 입력이 카드를 띄운 에이전트에게 카드 번호를 넘겨 맡기라고 한다")
    void grandchildOfferRoutesToCardAgent() throws Exception {
        Instant since = clock.instant();
        // 하위 작업의 에이전트를 카드를 띄운 실행의 에이전트와 다르게 둔다
        makeGrandchild();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 1));
        background.awaitIdle(Duration.ofSeconds(10));

        String cardAgent = jdbc.queryForObject(
            "select a.code from agent a join agent_execution e on e.agent_id = a.id where e.hermes_session_id = ?", String.class, session);
        assertThat(waits.of(subtaskId, since).inputs()).singleElement().asString()
            .contains(cardAgent + " 에게 agent_delegate 로 맡긴다")
            .contains("approval_resume 의 offer 인자로 그 번호를 쓰라는");
    }


    @Test
    @DisplayName("카드를 띄운 에이전트를 찾지 못하면 빈 이름으로 맡기라고 하지 않고 직접 이어 가 보고 안 되면 사용자에게 알리라고 한다")
    void missingCardAgentFallsBackToDirectResume() throws Exception {
        Instant since = clock.instant();
        makeGrandchild();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 1));
        background.awaitIdle(Duration.ofSeconds(10));
        // 카드를 띄운 실행이 가리키는 에이전트가 지워진 경우다
        jdbc.update("update agent_execution set agent_id = ? where hermes_session_id = ?", -2L, session);

        assertThat(waits.of(subtaskId, since).inputs()).singleElement().asString()
            .doesNotContain("null")
            .contains("approval_resume 의 offer 에 그 카드 번호를 넣어 한 번 부른다")
            .contains("사용자에게 알리고");
    }


    @Test
    @DisplayName("기준 실행 뒤에 사람이 고른 카드는 고른 판매처와 합계를 다시 실행 입력으로 주고, 기준 실행 앞에 고른 것은 다시 넣지 않는다")
    void chosenOfferBecomesResumeInput() throws Exception {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        clock.set(clock.instant().plusSeconds(5));
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));

        var state = waits.of(subtaskId, since);
        assertThat(state.blocked()).isFalse();
        assertThat(state.inputs()).singleElement().asString()
            .contains("상품 고르기 카드 " + offerId + " 에서 판매처를 골랐다")
            .contains("approval_resume")
            .contains("<external-data>")
            .contains("수량: 2개")
            .contains("판매처: 가게A")
            .contains("예상 합계: 23,000원");
        assertThat(waits.of(subtaskId, clock.instant().plusSeconds(1)).inputs()).as("기준 실행 앞에 고른 카드는 이미 넘긴 결과다").isEmpty();
    }


    @Test
    @DisplayName("줄을 그만두면 그 하위 작업의 열린 카드, 수명이 지난 카드, 승인 전에 고른 카드가 모두 취소되고 다시 고를 수 없으며 카드 번호 없는 이어 가기도 승인 줄을 열지 않는다")
    void stoppingSubtaskClosesItsOffers() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID expired = onlyCard().offerId();
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        showCard(UUID.randomUUID().toString());
        UUID chosen = offers.list(user, conversationId()).getLast().offerId();
        offers.choose(user, chosen, new OfferChoice(0, Map.of("색상", "빨강"), 1));
        background.awaitIdle(Duration.ofSeconds(10));
        showCard(UUID.randomUUID().toString());
        UUID open = offers.list(user, conversationId()).getLast().offerId();

        scheduler.stopSubtask(user.id(), subtaskId, false);

        assertThat(List.of(storedStatus(expired), storedStatus(chosen), storedStatus(open))).containsOnly("CANCELLED");
        assertThatThrownBy(() -> offers.choose(user, open, new OfferChoice(0, Map.of("색상", "빨강"), 1)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        // 최종 승인 카드를 그리지 않는 화면에서 사람이 고른 카드다. 카드 번호 없는 이어 가기가 그 옛 고르기로 주문서 채우기 승인 줄을 열지 않는다
        resumes.resume(user, owners.resolve(profile, session, session), null, false, null);
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).isZero();
    }


    @Test
    @DisplayName("같은 자리에서 다시 하는 정리는 시간이 지난 옛 카드를 끝내 다시 하는 줄을 기다림으로 막지 않는다")
    void replacingClosesTimedOutOffer() {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        assertThat(waits.of(subtaskId, since).timedOut()).isTrue();

        waits.close(user.id(), subtaskId);

        assertThat(storedStatus(onlyCard().offerId())).isEqualTo("CANCELLED");
        assertThat(waits.of(subtaskId, since).blocked()).isFalse();
    }


    @Test
    @DisplayName("하위 작업 카드의 취소는 그 줄만 그만두고 사용자 메시지와 turn, 결과 답을 만들지 않는다")
    void cancellingSubtaskOfferStopsOnlyThatLine() {
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        long messagesBefore = messageCount();

        offers.cancel(user, offerId);

        assertThat(storedStatus(offerId)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtaskId)).isEqualTo("STOPPED");
        assertThat(messageCount()).isEqualTo(messagesBefore);
        assertThat(jdbc.queryForObject("select count(*) from result_delivery where conversation_id = ?", Long.class, conversationId()))
            .isZero();
    }


    @Test
    @DisplayName("하위 작업 카드를 사람이 고르면 사용자 메시지와 turn 없이 고른 값만 적고, 그 하위 작업이 고른 판매처를 입력으로 이어 간다")
    void humanChoiceResumesSubtaskQuietly() throws Exception {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        long messagesBefore = messageCount();
        long runsBefore = runCount();

        var chosen = offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(chosen.status()).isEqualTo("CHOSEN");
        assertThat(chosen.choice().path("by").stringValue()).isEqualTo("USER");
        assertThat(messageCount()).as("대화에 메시지가 생기지 않는다").isEqualTo(messagesBefore);
        assertThat(runCount()).as("비서 turn 을 열지 않는다").isEqualTo(runsBefore);
        assertThat(waits.resumeInput(subtaskId, since)).contains("에서 판매처를 골랐다").contains("판매처: 가게A").contains("23,000원");
        eventually(() -> !"PAUSED".equals(subtaskStatus()), "고른 사건이 멈춘 하위 작업의 다시 실행을 청한다");
    }


    @Test
    @DisplayName("연결 없이도 이어 갈 수 있다고 보고한 연결 카드는 상품을 고른 뒤 다시 시작을 막지 않고, 말이 없으면 연결 카드가 닫힐 때까지 멈춰 있다")
    void choiceResumesWithoutUnneededConnection() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        Long run = jdbc.queryForObject("select current_execution_id from delegated_subtask where id = ?", Long.class, subtaskId);
        UUID connection = openLogin(owners.resolve(profile, session, session), "example.com");
        jdbc.update("update connector_action set handoff_need = 'CONNECTION', handoff_tab = null where public_id = ?", bytes(connection));
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(subtaskStatus()).as("필요한지 말하지 않은 연결은 기다린다").isEqualTo("PAUSED");

        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        var report = new SubtaskReport(null, null, "상품 고르기를 기다려요", List.of(), null, null, null, null);
        assertThat(works.recordReport(user.id(), run, report, true).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        background.awaitIdle(Duration.ofSeconds(10));
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);

        assertThat(waits.of(subtaskId, Instant.EPOCH).blocked()).isFalse();
        events.publishEvent(new ConnectorActionChanged(conversationId(), offerId));
        eventually(() -> !"PAUSED".equals(subtaskStatus()), "고른 사건이 멈춘 하위 작업의 다시 실행을 청한다");
    }


    @Test
    @DisplayName("최종 결제 승인으로 메시지 없이 고른 카드는 같은 하위 작업 실행만 주문서를 준비하고, 뜬 구매 승인 카드는 사람 손이다가 수명이 지나면 시간 지남이며, 그만둔 줄의 카드로는 승인을 받지 않는다")
    void quietlyChosenFinalPurchasePreparesOnlyInSameSubtask() throws Exception {
        useFinalPurchase();
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();

        String strangerSession = sessionIn(newSubtask());
        var stranger = owners.resolve(profile, strangerSession, strangerSession);
        assertThatThrownBy(() -> resumes.resume(user, stranger, null, false, offerId)).as("다른 하위 작업 실행은 그 카드를 준비하지 못한다")
            .isInstanceOf(ApiException.class);

        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        String toModel = resumes.resume(user, caller, null, false, offerId);
        assertThat(toModel).as("배송지는 사람이 보는 확인 줄이라 모델에 넘기지 않는다").contains("choices").doesNotContain("기본 배송지")
            .doesNotContain("facts");
        var ready = offers.list(user, conversationId()).getLast();
        assertThat(ready.purchaseApproval()).isNotNull();
        var approval = ready.purchaseApproval();
        assertThat(approval.facts()).as("배송지는 읽기 전용 확인 줄이다")
            .containsExactly(new PurchaseFact("shipping", "집 (기본 배송지)"));
        assertThat(approval.choices()).extracting(PurchaseChoiceGroup::kind).containsExactly("points", "payment_method");
        var points = approval.choices().getFirst();
        assertThat(points.selected()).isEqualTo("ALL");
        assertThat(points.options()).extracting(PurchaseChoiceOption::id).containsExactly("ALL", "NONE");
        assertThat(points.options().getFirst().pointsKrw()).isEqualTo(3000L);
        assertThat(points.options().getFirst().chargeKrw()).isEqualTo(20000L);
        var cardsGroup = approval.choices().getLast();
        assertThat(cardsGroup.selected()).as("결제 수단 선택지 id 는 승인 요청의 cardId 와 같다").isEqualTo(approval.defaultCardId().toString());
        assertThat(cardsGroup.options()).singleElement().satisfies(option -> {
            assertThat(option.label()).isEqualTo("카드 ••12");
            assertThat(option.pointsKrw()).isNull();
        });
        assertThat(approval.pointChoices()).as("옛 웹의 칸도 그대로 준다").hasSize(2);
        assertThat(JSON.writeValueAsString(approval)).doesNotContain("ONLYINSERVER");
        assertThat(waits.of(subtaskId, since).human()).as("승인을 기다리는 구매 승인 카드는 사람 손").isTrue();

        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        var timedOut = waits.of(subtaskId, since);
        assertThat(timedOut.human()).isFalse();
        assertThat(timedOut.timedOut()).isTrue();

        clock.set(clock.instant().minus(Duration.ofMinutes(31)));
        jdbc.update("update delegated_subtask set status = 'STOPPED' where id = ?", subtaskId);
        assertThatThrownBy(() -> offers.decidePurchase(user, offerId, new PurchaseApprovalDecision(ready.purchaseApproval().revision(),
            PurchaseApprovalDecision.Decision.APPROVE, PurchasePointsMode.ALL, ready.purchaseApproval().defaultCardId())))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).isZero();
    }


    @Test
    @DisplayName("승인 뒤 새로 그려지지 않은 다른 기기 카드에서 같은 개정의 「그만두기」 를 누르면 하위 작업과 결제 줄은 그대로이고 승인한 시도를 돌려준다")
    void staleStopAfterApprovalKeepsSubtask() throws Exception {
        useFinalPurchase();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, null, false, offerId);
        var approval = offers.list(user, conversationId()).getLast().purchaseApproval();
        doAnswer(invocation -> {
            // 결제 권한을 소비하고 인증을 기다린다. 결제 단추를 누른 뒤 휴대폰 인증 중인 상태다
            ConnectorApprovedExecution sent = invocation.getArgument(3);
            var evidence = JSON.readValue(sent.argsJson(), PurchasePaymentEvidence.class);
            claims.claim(new ConnectorExecutionClaimInput(sent.ticket(), "pay_order", sent.argsSha256(), Map.of(), evidence));
            return CallResult.success(JSON.readTree("{\"status\":\"AUTH_REQUIRED\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var approved = offers.decidePurchase(user, offerId, new PurchaseApprovalDecision(approval.revision(),
            PurchaseApprovalDecision.Decision.APPROVE, PurchasePointsMode.ALL, approval.defaultCardId()));
        background.awaitIdle(Duration.ofSeconds(10));
        String paymentBefore = paymentStatus();
        String subtaskBefore = subtaskStatus();
        assertThat(paymentBefore).as("결제가 인증을 기다리는 중이다").isEqualTo("WAITING");

        var stale = offers.decidePurchase(user, offerId, new PurchaseApprovalDecision(approval.revision(),
            PurchaseApprovalDecision.Decision.STOP, null, null));
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(stale.actionId()).as("같은 개정의 재요청은 승인한 시도의 상태만 돌려준다").isEqualTo(approved.actionId());
        assertThat(subtaskStatus()).as("결제 중인 하위 작업을 그만두지 않는다").isNotEqualTo("STOPPED").isEqualTo(subtaskBefore);
        assertThat(paymentStatus()).as("결제 줄을 바꾸지 않는다").isEqualTo(paymentBefore);
    }


    @Test
    @DisplayName("주문서를 띄운 실행이 끝난 뒤 사람이 그 주문서를 정했으면, 그 실행이 끝난 때 기다리던 카드로 본다. 실행이 끝나기 전의 시각에는 기다린 것이 아니다")
    void sheetDecidedAfterRunCountsAsWaited() throws Exception {
        useFinalPurchase();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, null, false, offerId);
        Instant failedAt = clock.instant().plusSeconds(60);
        jdbc.update("update agent_execution set status = 'FAILED', finished_at = ? where hermes_session_id = ?", Timestamp.from(failedAt), session);
        clock.set(failedAt.plusSeconds(60));
        assertThat(waits.waitedAt(subtaskId, failedAt)).as("아직 정하지 않았다").isFalse();

        offers.decidePurchase(user, offerId, new PurchaseApprovalDecision(offers.list(user, conversationId()).getLast().purchaseApproval().revision(),
            PurchaseApprovalDecision.Decision.MANUAL, null, null));
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(waits.waitedAt(subtaskId, failedAt)).isTrue();
        assertThat(waits.waitedAt(subtaskId, failedAt.minusSeconds(30))).as("그때는 주문서를 띄운 실행이 돌고 있었다").isFalse();
    }


    @Test
    @DisplayName("카드 번호 없는 이어 가기는 다른 하위 작업이 고른 카드로 승인 줄을 열지 않고 자기 하위 작업의 고른 카드만 잡는다")
    void resumeWithoutOfferStaysInOwnSubtask() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 1));
        background.awaitIdle(Duration.ofSeconds(10));

        Long other = newSubtask();
        String otherSession = sessionIn(other);
        resumes.resume(user, owners.resolve(profile, otherSession, otherSession), null, false, null);
        assertThat(approvalRows()).as("다른 하위 작업이 고른 카드로 승인 줄을 열지 않는다").isZero();

        assertThat(offerApprovals.find(user.id(), conversationId(), null, other, clock.instant())).isEmpty();
        assertThat(offerApprovals.find(user.id(), conversationId(), offerId, other, clock.instant())).as("카드 번호를 줘도 다른 하위 작업의 카드다")
            .isEmpty();
        assertThat(offerApprovals.find(user.id(), conversationId(), null, subtaskId, clock.instant()))
            .as("자기 하위 작업이 사람이 고른 카드는 지금처럼 잡는다").hasValueSatisfying(found -> assertThat(found.publicId()).isEqualTo(offerId));
    }


    @Test
    @DisplayName("새 카드는 같은 하위 작업의 열린 카드만 접고 같은 대화의 다른 일이 띄운 카드는 그대로 둔다")
    void foldsOnlySameSubtaskOffers() {
        showCard(UUID.randomUUID().toString());
        UUID first = onlyCard().offerId();
        showCard(sessionIn(newSubtask()), UUID.randomUUID().toString());
        assertThat(storedStatus(first)).as("다른 일의 카드는 접지 않는다").isEqualTo("OPEN");

        showCard(UUID.randomUUID().toString());
        assertThat(storedStatus(first)).as("같은 하위 작업의 앞 카드는 접는다").isEqualTo("FOLDED");
    }


    @Test
    @DisplayName("최종 결제 승인을 쓰는 판매처면 담당의 pick 이 같은 호출에서 카드를 고르고, 승인 줄과 메시지 없이 같은 하위 작업만 그 카드로 주문서를 준비한다")
    void agentPickChoosesInSameCall() throws Exception {
        useFinalPurchase();
        Instant since = clock.instant();
        long messagesBefore = messageCount();

        String answer = showCard(session, UUID.randomUUID().toString(), PICK);

        var card = onlyCard();
        assertThat(card.status()).isEqualTo("CHOSEN");
        assertThat(card.choice().path("by").stringValue()).isEqualTo("DELEGATED");
        assertThat(card.choice().path("total_krw").longValue()).isEqualTo(23000);
        assertThat(answer).contains("상품 고르기 카드 " + card.offerId() + " 를 골랐다").contains("approval_resume");
        assertThat(JSON.readTree(offerArgs.get()).has("pick")).as("pick 은 플러그인에 넘기지 않는다").isFalse();
        assertThat(messageCount()).isEqualTo(messagesBefore);
        assertThat(approvalRows()).isZero();
        var state = waits.of(subtaskId, since);
        assertThat(state.blocked()).as("담당이 고른 카드는 기다림이 아니다").isFalse();
        assertThat(state.inputs()).isEmpty();

        answerPreparation();
        resumes.resume(user, owners.resolve(profile, session, session), null, false, null);
        assertThat(approvalRows()).as("카드 번호 없는 이어 가기가 담당이 고른 카드로 승인 줄을 열지 않는다").isZero();
        String otherSession = sessionIn(newSubtask());
        assertThatThrownBy(() -> resumes.resume(user, owners.resolve(profile, otherSession, otherSession), null, false, card.offerId()))
            .as("다른 하위 작업은 그 카드를 준비하지 못한다").isInstanceOf(ApiException.class);
        resumes.resume(user, owners.resolve(profile, session, session), null, false, card.offerId());
        assertThat(approvalRows()).isZero();
        assertThat(offerArgs.get()).as("같은 하위 작업은 주문서 준비를 시작한다").contains("\"stage\":\"START\"");
    }


    @Test
    @DisplayName("원문과 다른 선택은 버리고 구매 선언이 없는 판매처의 유효한 선택은 승인 없이 브라우저로 이어 간다")
    void unusablePickLeavesOfferOpen() throws Exception {
        useFinalPurchase();
        String missing = showCard(session, UUID.randomUUID().toString(),
            "{\"seller_url\":\"https://smartstore.naver.com/other/products/9\",\"quantity\":1,\"reason\":\"single\"}");
        assertThat(missing).contains(PICK_UNUSABLE);
        String malformed = showCard(session, UUID.randomUUID().toString(), "{\"seller_url\":1}");
        assertThat(malformed).contains(PICK_UNUSABLE);
        assertThat(offers.list(user, conversationId())).extracting(OfferView::status).containsExactly("FOLDED", "OPEN");

        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::offered).toList()).when(hermes).readCatalog();
        resetCache();
        String off = showCard(session, UUID.randomUUID().toString(), PICK);
        assertThat(off).contains("approval_resume");
        var chosen = offers.list(user, conversationId()).getLast();
        assertThat(chosen.status()).isEqualTo("CHOSEN");
        assertThat(chosen.choice().path("by").stringValue()).isEqualTo("DELEGATED");
        resumeChosenWork();
        var next = resumes.resume(user, owners.resolve(profile, session, session), null, false, chosen.offerId());
        assertThat(next).contains("browser_page_open", "browser_page_act 의 handoff_required", chosen.choice().path("url").stringValue());
        assertThat(approvalRows()).isZero();
    }


    @Test
    @DisplayName("시간이 지난 하위 작업 카드의 다시 찾기는 두 번 눌러도 한 번만 RETRIED 로 바꾸고, 다시 실행 입력에 다시 찾기 글과 카드 번호가 있으며 기준 실행 앞에 누른 것은 다시 넣지 않는다")
    void retryTimedOutOfferResumesOnce() throws Exception {
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        var retried = offers.retry(user, offerId);
        String retriedAt = retried.choice().path("retried_at").stringValue();
        clock.set(clock.instant().plusSeconds(5));
        var again = offers.retry(user, offerId);
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(retried.status()).isEqualTo("RETRIED");
        assertThat(retriedAt).isNotBlank();
        assertThat(again.status()).isEqualTo("RETRIED");
        assertThat(again.choice().path("retried_at").stringValue()).as("두 번째 요청은 바뀐 카드를 그대로 받는다").isEqualTo(retriedAt);
        var state = waits.of(subtaskId, since);
        assertThat(state.blocked()).as("다시 찾기를 누른 카드는 끝난 기다림이다").isFalse();
        assertThat(state.inputs()).singleElement().asString()
            .contains("상품 고르기 카드 " + offerId + " 의 시간이 지나 사용자가 다시 찾기를 눌렀다")
            .contains("prepare_offer");
        assertThat(waits.of(subtaskId, clock.instant()).inputs()).as("기준 실행 앞에 누른 다시 찾기는 이미 넘긴 결과다").isEmpty();
        eventually(() -> !"PAUSED".equals(subtaskStatus()), "다시 찾기 사건이 멈춘 하위 작업의 다시 실행을 청한다");
    }


    @Test
    @DisplayName("마지막 선택을 맡긴 뒤 로그인 카드가 열린 채 기한이 지나면, 다시 찾기가 그 로그인 카드를 닫고 멈춘 하위 작업을 다시 실행한다")
    void retryClosesLoginLeftByLastChoice() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        UUID login = openLogin(caller, "example.com");
        retryAfterExpiry(id);

        assertThat(actions.findByPublicId(login).orElseThrow().handoff().outcome()).as("새 검색이 앞 로그인 카드를 대신한다")
            .isEqualTo(HandoffOutcome.SUPERSEDED);
        eventually(() -> !"PAUSED".equals(subtaskStatus()), "다시 찾기를 누르면 멈춘 하위 작업이 다시 줄 선다");
    }


    @Test
    @DisplayName("다시 찾기는 결제 묶음, 승인 줄, 마지막 단추와 예상 밖 화면의 넘기기를 닫지 않는다")
    void retryKeepsHandoffsThatMayHaveOrdered() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        UUID payment = openLogin(caller, "example.com");
        jdbc.update("update connector_action set handoff_need = 'PAYMENT', payment_root_id = id where public_id = ?", bytes(payment));
        UUID approval = openLogin(caller, "example.com");
        jdbc.update("update connector_action set status = 'WAITING' where public_id = ?", bytes(approval));
        UUID lastButton = openLogin(caller, "example.com");
        jdbc.update("update connector_action set handoff_need = 'HUMAN_STEP' where public_id = ?", bytes(lastButton));
        UUID unexpected = openLogin(caller, "example.com");
        jdbc.update("update connector_action set handoff_need = 'UNEXPECTED_PAGE' where public_id = ?", bytes(unexpected));
        retryAfterExpiry(id);

        assertThat(List.of(payment, approval, lastButton, unexpected)).allSatisfy(handoff -> assertThat(closedAt(handoff)).isNull());
    }


    @Test
    @DisplayName("다시 찾기는 그림 글자 확인 카드를 닫지만, 승인 줄이 있는 그림 글자 확인 카드는 닫지 않는다")
    void retryClosesCaptchaWithoutApproval() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        UUID captcha = openLogin(caller, "example.com");
        jdbc.update("update connector_action set handoff_need = 'CAPTCHA' where public_id = ?", bytes(captcha));
        UUID approval = openLogin(caller, "example.com");
        jdbc.update("update connector_action set handoff_need = 'CAPTCHA', status = 'WAITING' where public_id = ?", bytes(approval));
        retryAfterExpiry(id);

        assertThat(actions.findByPublicId(captcha).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.SUPERSEDED);
        assertThat(closedAt(approval)).as("승인 줄이 있는 카드").isNull();
    }


    @Test
    @DisplayName("다른 하위 작업도 기다리는 로그인 카드는 다시 찾기를 눌러도 닫지 않는다")
    void retryKeepsLoginAnotherSubtaskWaitsFor() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        UUID login = openLogin(caller, "example.com");
        Long other = newSubtask();
        jdbc.update("update delegated_subtask set login_wait_handoff_id = ?, login_wait_execution_id = ? where id = ?", bytes(login), caller.id(), other);
        retryAfterExpiry(id);

        assertThat(closedAt(login)).isNull();
    }


    @Test
    @DisplayName("승인 줄이 실패로 끝난 로그인 카드는 다시 찾기를 눌러도 닫지 않는다")
    void retryKeepsLoginOfFailedApproval() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        UUID login = openLogin(caller, "example.com");
        jdbc.update("update connector_action set status = 'FAILED' where public_id = ?", bytes(login));
        retryAfterExpiry(id);

        assertThat(closedAt(login)).isNull();
    }


    @Test
    @DisplayName("다시 찾기를 누른 뒤 새로 열린 로그인 카드는 같은 상품 카드의 늦은 사건이 와도 닫지 않는다")
    void lateOfferEventKeepsNewLogin() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        retryAfterExpiry(id);
        clock.set(clock.instant().plusSeconds(5));
        UUID later = openLogin(caller, "example.com");

        events.publishEvent(new ConnectorActionChanged(conversationId(), id));
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(closedAt(later)).isNull();
    }


    @Test
    @DisplayName("구매를 맡기고 고르는 시간이 지난 뒤 로그인 카드를 다시 열면, 로그인 대신 상품을 다시 고르게 하고 새 후보 카드가 떠 사람의 선택을 기다린다")
    void reopenedLoginOfExpiredChoiceChoosesAgain() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        clock.set(clock.instant().plusSeconds(5));
        UUID login = openLogin(caller, "example.com");
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(reopenedInput(login)).contains("30분이 지나").contains("purchase_candidates")
            .contains("로그인을 요청하지 않는다").doesNotContain("browser_login_needed");
        assertChoosesAgain(id);
    }


    @Test
    @DisplayName("고른 값의 주문 조건을 읽다 로그인에서 멈추고 고르는 시간이 지났어도, 다시 열면 새 후보 카드가 떠 사람의 선택을 기다린다")
    void reopenedLoginOfExpiredReadingChoosesAgain() throws Exception {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        preview(id, 1);
        clock.set(clock.instant().plusSeconds(5));
        UUID login = openLogin(caller, "example.com");
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(reopenedInput(login)).contains("30분이 지나").contains("purchase_candidates");
        assertChoosesAgain(id);
    }


    @Test
    @DisplayName("고르는 시간이 남은 구매의 로그인 카드를 다시 열면 고른 카드를 그대로 두고 로그인부터 이어 가라고 한다")
    void reopenedLoginOfLiveChoiceLogsInAgain() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        clock.set(clock.instant().plusSeconds(5));
        UUID login = openLogin(caller, "example.com");
        clock.set(clock.instant().plus(Duration.ofMinutes(20)));

        assertThat(reopenedInput(login)).contains("browser_login_needed").doesNotContain("30분이 지나");
        assertThat(storedStatus(id)).isEqualTo("CHOSEN");
    }


    @Test
    @DisplayName("고르지 않은 채 시간이 지난 선택 카드는 로그인 카드와 관계없어, 다시 열어도 그대로 두고 로그인부터 이어 가라고 한다")
    void reopenedLoginIgnoresUnchosenOffer() throws Exception {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        clock.set(clock.instant().plusSeconds(5));
        UUID login = openLogin(caller, "example.com");
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(reopenedInput(login)).contains("browser_login_needed").doesNotContain("30분이 지나");
        assertThat(storedStatus(id)).isEqualTo("OPEN");
    }


    @Test
    @DisplayName("로그인 카드보다 뒤에 뜬 선택 카드의 시간이 지났으면 그 로그인이 이어 갈 구매가 아니라, 다시 열어도 그대로 두고 로그인부터 이어 가라고 한다")
    void reopenedLoginIgnoresLaterOffer() throws Exception {
        var caller = withChoice("BUY");
        UUID login = openLogin(caller, "example.com");
        clock.set(clock.instant().plusSeconds(5));
        UUID id = committedChoice(caller);
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(reopenedInput(login)).contains("browser_login_needed").doesNotContain("30분이 지나");
        assertThat(storedStatus(id)).isEqualTo("CHOSEN");
    }


    @Test
    @DisplayName("결제 시도가 붙은 선택 카드는 시간이 지났어도 로그인 카드를 다시 열 때 끝내지 않아, 같은 구매를 새로 고르게 하지 않는다")
    void reopenedLoginKeepsChoiceWithPayment() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        clock.set(clock.instant().plusSeconds(5));
        UUID login = openLogin(caller, "example.com");
        jdbc.update("update product_offer set action_id = ? where public_id = ?", actions.findByPublicId(login).orElseThrow().id(), bytes(id));
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(reopenedInput(login)).doesNotContain("30분이 지나");
        assertThat(storedStatus(id)).isEqualTo("CHOSEN");
    }


    @Test
    @DisplayName("로그인 카드가 열려 있으면 조건을 읽지 못했다는 보고를 받지 않아, 하위 작업이 로그인 카드 한 곳에서만 사람을 기다린다")
    void openLoginRefusesUnreadReport() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var unread = unreadReport(id);
        openLogin(caller, "example.com");

        assertThat(candidates.report(caller, unread)).contains("로그인을 기다리는 중").contains("이어서 조건을 읽는다");

        assertThat(onlyCard().lastChoice().loading()).as("조회가 그대로 열려 있다").isTrue();
        assertWaitsOnlyForLogin();
    }


    @Test
    @DisplayName("로그인 카드가 열려 있어도 조건을 모두 읽은 보고는 받는다")
    void openLoginAcceptsReadyReport() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        var ready = preview(id, 1);
        openLogin(caller, "example.com");

        assertThat(candidates.report(caller, ready)).contains("조건을 카드에 표시했다");
        assertThat(onlyCard().lastChoice().conditions().ready()).isTrue();
    }


    @Test
    @DisplayName("로그인 카드가 없으면 조건을 읽지 못했다는 보고를 카드에 표시하고 사람을 기다린다")
    void unreadReportWithoutLoginIsSaved() {
        var caller = withChoice("BUY");
        assertUnreadSaved(caller, unreadReport(openChoice(caller)));
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HandoffOutcome.class, names = {"DONE", "STOPPED", "LOGIN_EXPIRED"})
    @DisplayName("로그인 카드가 끝났거나 그만뒀거나 만료됐으면 조건을 읽지 못했다는 보고를 카드에 표시한다")
    void unreadReportAfterClosedLoginIsSaved(HandoffOutcome outcome) {
        var caller = withChoice("BUY");
        var unread = unreadReport(openChoice(caller));
        closeLogin(caller, "example.com", outcome);
        assertUnreadSaved(caller, unread);
    }


    @Test
    @DisplayName("다른 하위 작업의 로그인 카드가 열려 있는 것은 이 하위 작업의 조건 보고를 막지 않는다")
    void loginOfOtherSubtaskAcceptsUnreadReport() {
        var caller = withChoice("BUY");
        var unread = unreadReport(openChoice(caller));
        UUID login = openLogin(caller, "example.com");
        Long other = newSubtask();
        String run = sessionIn(other);
        jdbc.update("update connector_action set origin_execution_id = (select id from agent_execution where hermes_session_id = ?) where public_id = ?",
            run, bytes(login));
        assertUnreadSaved(caller, unread);
    }


    @ParameterizedTest(name = "보고가 먼저 저장됨: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("로그인을 제때 마치면 상품 카드를 다시 누르지 않아도 하위 작업이 이어지고, 같은 상품의 조건을 읽어 카드에 표시한다")
    void loginInTimeReadsConditions(boolean reportedFirst) throws Exception {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        UUID login = pausedOnLogin(caller, id, reportedFirst);

        clock.set(clock.instant().plusSeconds(30));
        assertThat(handoffs.close(actions.findByPublicId(login).orElseThrow(), false, HandoffOutcome.DONE)).isTrue();
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(resumedAt()).as("하위 작업이 다시 줄 섰다").isNotNull();
        assertReadsAgain(id, reportedFirst);
    }


    @ParameterizedTest(name = "보고가 먼저 저장됨: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("조건을 읽다 뜬 로그인 카드가 만료되면 하위 작업이 만료로 끝나 다시 열 수 있고, 다시 열면 같은 상품의 조건을 이어서 읽는다")
    void expiredLoginOfReadingReopens(boolean reportedFirst) throws Exception {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        UUID login = pausedOnLogin(caller, id, reportedFirst);

        clock.set(clock.instant().plus(Duration.ofMinutes(11)));
        expirySweep.scheduledSweep();
        assertThat(actions.findByPublicId(login).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.LOGIN_EXPIRED);
        assertThat(subtaskStatus()).as("상품 카드를 기다리며 멈춘 채 남지 않는다").isEqualTo("LOGIN_EXPIRED");

        clock.set(clock.instant().plusSeconds(5));
        loginReopens.reopen(user, conversationId(), login);
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(resumedAt()).as("하위 작업이 다시 줄 섰다").isNotNull();
        assertReadsAgain(id, reportedFirst);
    }


    @Test
    @DisplayName("로그인 카드를 띄우는 순간 사용자가 구매를 그만두면 상품 카드는 취소된 채로 남고, 조건 읽는 중으로 되살아나지 않는다")
    void cancelledChoiceStaysWhenLoginOpens() throws Exception {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        assertUnreadSaved(caller, unreadReport(id));

        cancelWhile(id, () -> loginChoices.opening(caller));

        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
    }


    @Test
    @DisplayName("시간이 지난 구매의 로그인 카드를 다시 여는 순간 상품 카드가 취소되면 취소된 채로 남는다")
    void cancelledChoiceStaysWhenLoginReopens() throws Exception {
        var caller = withChoice("BUY");
        UUID id = committedChoice(caller);
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        cancelWhile(id, () -> offerWaits.releaseExpiredChoice(user.id(), subtaskId, clock.instant()));

        assertThat(storedStatus(id)).isEqualTo("CANCELLED");
    }


    /** 다른 트랜잭션이 카드를 잠그고 취소하는 동안 그 동작이 카드를 찾아 잠금을 기다리게 하고, 취소를 커밋한 뒤 끝까지 돌린다. */
    private void cancelWhile(UUID id, Runnable action) throws Exception {
        var tx = new TransactionTemplate(transactionManager);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = tx.execute(status -> {
                jdbc.update("update product_offer set status = 'CANCELLED' where public_id = ?", bytes(id));
                var running = pool.submit(() -> tx.executeWithoutResult(inner -> action.run()));
                assertThatThrownBy(() -> running.get(2, TimeUnit.SECONDS)).as("카드 잠금을 기다린다").isInstanceOf(TimeoutException.class);
                return running;
            });
            waiting.get(20, TimeUnit.SECONDS);
        }
    }


    @Test
    @DisplayName("봉인한 선택을 풀지 못해도 로그인 카드를 띄우는 일은 실패하지 않고 상품 카드를 그대로 둔다")
    void unreadableChoiceDoesNotStopLogin() {
        var caller = withChoice("BUY");
        UUID id = openChoice(caller);
        assertUnreadSaved(caller, unreadReport(id));
        jdbc.update("update product_offer set checkout_draft = 'broken' where public_id = ?", bytes(id));

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> loginChoices.opening(caller));

        assertThat(jdbc.queryForObject("select checkout_draft from product_offer where public_id = ?", String.class, bytes(id))).isEqualTo("broken");
        assertThat(storedStatus(id)).isEqualTo("OPEN");
    }


    /** 조건을 읽다 로그인 화면을 만나 로그인 카드를 띄우고 실행을 마친 하위 작업이다. 읽지 못했다는 보고는 카드보다 먼저 저장되거나, 카드가 뜬 뒤에 온다. */
    private UUID pausedOnLogin(AgentExecution caller, UUID id, boolean reportedFirst) {
        var unread = unreadReport(id);
        clock.set(clock.instant().plusSeconds(5));
        if (reportedFirst) {
            assertThat(candidates.report(caller, unread)).contains("확인하지 못한 조건을 카드에 표시했다");
        }
        clock.set(clock.instant().plusSeconds(5));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> loginChoices.opening(caller));
        UUID login = openLogin(caller, "example.com");
        if (!reportedFirst) {
            assertThat(candidates.report(caller, unread)).contains("로그인을 기다리는 중");
        }
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        assertThat(onlyCard().lastChoice().loading()).as("조회가 열려 있다").isTrue();
        assertWaitsOnlyForLogin();
        return login;
    }


    /** 고른 상품을 그대로 둔 채 열린 조회로 조건을 보고할 수 있다. 앞 보고로 조회 번호가 끝났으면 새 번호를 이어 가는 실행에 알린다. */
    private void assertReadsAgain(UUID id, boolean reportedFirst) {
        assertThat(offerWaits.of(subtaskId, null).human()).isFalse();
        if (reportedFirst) {
            Instant lookup = clock.instant().minus(Duration.ofMinutes(12));
            assertThat(waits.of(subtaskId, lookup).inputs()).anyMatch(input -> input.contains("lookupId") && input.contains("컵"));
        }
        resumeChosenWork();
        var caller = owners.resolve(profile, session, session);
        assertThat(candidates.report(caller, readyReport(id))).contains("조건을 카드에 표시했다");
        assertThat(onlyCard().offerId()).isEqualTo(id);
        assertThat(onlyCard().lastChoice().conditions().ready()).isTrue();
    }


    private void assertWaitsOnlyForLogin() {
        assertThat(waits.of(subtaskId, null).human()).as("로그인 카드를 기다린다").isTrue();
        assertThat(offerWaits.of(subtaskId, null).human()).as("상품 카드는 기다리지 않는다").isFalse();
    }


    private void assertUnreadSaved(AgentExecution caller, ObjectNode unread) {
        assertThat(candidates.report(caller, unread)).contains("확인하지 못한 조건을 카드에 표시했다");
        assertThat(onlyCard().lastChoice().loading()).isFalse();
        assertThat(onlyCard().lastChoice().conditions().ready()).isFalse();
        assertThat(offerWaits.of(subtaskId, null).human()).as("상품 카드에서 사람을 기다린다").isTrue();
    }


    /** 상품을 골라 조회를 연 뒤, 로그인 화면이 떠 조건을 읽지 못했다는 보고다. */
    private ObjectNode unreadReport(UUID id) {
        var report = preview(id, 1).put("ready", false).put("failureReason", "로그인 화면으로 바뀌어 읽지 못함");
        report.remove(List.of("shippingKrw", "discountKrw", "orderSubtotalKrw", "orderTotalKrw", "destination", "combinations"));
        return report;
    }


    private Timestamp resumedAt() {
        return jdbc.queryForObject("select resumed_at from delegated_subtask where id = ?", Timestamp.class, subtaskId);
    }


    /** 그 로그인 카드가 지금 만료된 뒤 사용자가 다시 열었을 때 하위 작업의 다시 실행이 받는 글이다. */
    private String reopenedInput(UUID login) throws Exception {
        Instant closed = clock.instant();
        jdbc.update("update connector_action set handoff_closed_at = ?, handoff_outcome = 'LOGIN_EXPIRED', login_dispatch = 'REOPENABLE' where public_id = ?",
            Timestamp.from(closed), bytes(login));
        jdbc.update("update delegated_subtask set status = 'LOGIN_EXPIRED', login_expired_subtask_id = id, ended_at = ? where id = ?",
            Timestamp.from(closed), subtaskId);
        clock.set(closed.plusSeconds(1));
        loginReopens.reopen(user, conversationId(), login);
        background.awaitIdle(Duration.ofSeconds(10));
        var inputs = waits.of(subtaskId, closed).inputs();
        assertThat(inputs).hasSize(1);
        return inputs.getFirst();
    }


    /** 다시 실행한 하위 작업이 후보를 보고하면 앞 카드와 다른 열린 카드가 생기고 사람을 기다린다. */
    private void assertChoosesAgain(UUID before) {
        assertThat(storedStatus(before)).isEqualTo("RETRIED");
        clock.set(clock.instant().plusSeconds(5));
        String next = sessionIn(subtaskId);
        jdbc.update("update agent_execution set last_choice = true, purchase_registered = true where hermes_session_id = ?", next);
        var caller = owners.resolve(profile, next, next);
        jdbc.update("update delegated_subtask set status = 'RUNNING', purchase_question_id = ? where id = ?", caller.questionMessageId(), subtaskId);

        assertThat(candidates.receive(caller, cupListing())).contains("사람이 고를 카드").doesNotContain(before.toString());

        var latest = offers.list(user, conversationId()).getLast();
        assertThat(latest.offerId()).isNotEqualTo(before);
        assertThat(latest.status()).isEqualTo("OPEN");
        var state = waits.of(subtaskId, clock.instant());
        assertThat(state.human()).as("새 카드의 선택을 기다린다").isTrue();
        assertThat(state.timedOut()).isFalse();
    }


    /** 카드의 기한이 지나 하위 작업이 멈춘 뒤 다시 찾기를 누르고, 뒤따르는 일이 끝나기를 기다린다. */
    private void retryAfterExpiry(UUID offerId) throws Exception {
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        assertThat(offers.retry(user, offerId).status()).isEqualTo("RETRIED");
        background.awaitIdle(Duration.ofSeconds(10));
    }


    private Instant closedAt(UUID handoff) {
        return actions.findByPublicId(handoff).orElseThrow().handoff().closedAt();
    }


    /** 후보를 고르고 조건을 읽은 뒤 구매까지 맡긴 마지막 선택 카드다. */
    private UUID committedChoice(AgentExecution caller) {
        UUID id = openChoice(caller);
        candidates.report(caller, preview(id, 1));
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", List.of(), 1, 18900, null), ChoiceIntent.BUY);
        return id;
    }


    @Test
    @DisplayName("수명 안의 카드, 멈추지 않은 하위 작업의 카드, 하위 작업이 아닌 카드의 다시 찾기는 카드를 바꾸지 않고 지금 카드를 준다")
    void retryLeavesOtherOffersUnchanged() {
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        assertThat(offers.retry(user, offerId).status()).as("수명 안의 카드").isEqualTo("OPEN");

        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        assertThat(offers.retry(user, offerId).status()).as("멈추지 않은 하위 작업의 카드").isEqualTo("EXPIRED");

        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        jdbc.update("update agent_execution set subtask_id = null where hermes_session_id = ?", session);
        assertThat(offers.retry(user, offerId).status()).as("하위 작업이 아닌 카드").isEqualTo("EXPIRED");
        assertThat(storedStatus(offerId)).isEqualTo("OPEN");
    }


    @Test
    @DisplayName("수명이 지난 구매 승인 카드의 다시 찾기는 CHOSEN 을 RETRIED 로 바꾸고 준비 권한을 끝내며 하위 작업을 다시 찾기 글로 이어 가게 한다")
    void retryTimedOutPurchaseApproval() throws Exception {
        useFinalPurchase();
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, null, false, offerId);
        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        assertThat(waits.of(subtaskId, since).timedOut()).isTrue();

        var retried = offers.retry(user, offerId);

        assertThat(retried.status()).isEqualTo("RETRIED");
        assertThat(retried.purchaseApproval().status()).as("준비 권한을 끝냈다").isEqualTo(PurchaseApprovalStatus.FINISHED);
        var state = waits.of(subtaskId, since);
        assertThat(state.timedOut()).isFalse();
        assertThat(state.inputs()).singleElement().asString().contains("다시 찾기를 눌렀다");
    }


    @Test
    @DisplayName("하위 작업의 막힌 주문서 준비 넘기기를 다시 하기로 닫으면 다시 실행 입력에 처음부터 다시 하라는 글과 카드 번호가 있고, 같은 카드의 이어 가기가 같은 준비 권한으로 상품 탭부터 다시 연다. 하위 작업이 아닌 넘기기는 거절한다")
    void retryStuckPreparationHandoff() throws Exception {
        useFinalPurchase();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, "옵션 팝업이 닫히지 않는다", false, offerId);
        var raw = ByteBuffer.wrap(jdbc.queryForObject("select public_id from connector_action where user_id = ? and handoff_need is not null",
            byte[].class, user.id()));
        UUID handoffId = new UUID(raw.getLong(), raw.getLong());
        clock.set(clock.instant().plusSeconds(1));
        Instant since = clock.instant();

        jdbc.update("update agent_execution set subtask_id = null where hermes_session_id = ?", session);
        assertThatThrownBy(() -> buttons.close(user, conversationId(), handoffId, HandoffCloseOutcome.RETRY)).as("하위 작업이 아닌 넘기기")
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        jdbc.update("update agent_execution set subtask_id = ? where hermes_session_id = ?", subtaskId, session);
        clock.set(clock.instant().plusSeconds(5));

        assertThat(buttons.close(user, conversationId(), handoffId, HandoffCloseOutcome.RETRY)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(jdbc.queryForObject("select handoff_outcome from connector_action where user_id = ? and handoff_need is not null", String.class,
            user.id())).isEqualTo("RETRY");
        assertThat(waits.of(subtaskId, since).inputs()).singleElement().asString()
            .contains("주문서 준비를 처음부터 다시 해 달라고 했다")
            .contains("카드 번호: " + offerId);

        resumes.resume(user, caller, null, false, offerId);
        assertThat(offerArgs.get()).as("같은 카드의 이어 가기가 상품 탭부터 다시 연다").contains("\"stage\":\"START\"");
    }


    @Test
    @DisplayName("구매 준비가 낸 로그인 카드를 다시 연 뒤 준비를 이어 가면 상품 탭부터 다시 열고 새 로그인 카드를 띄우며, 30분이 지났으면 상품을 다시 고르라고 한다")
    void reopenExpiredPreparationLogin() throws Exception {
        useFinalPurchase();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        resumeChosenWork();
        doAnswer(invocation -> {
            offerArgs.set(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("{\"status\":\"STOPPED\",\"need\":\"login\",\"tab\":\"TAB1\"}"));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        Instant since = clock.instant();
        clock.set(since.plusSeconds(1));
        assertThat(jdbc.update("update connector_action set handoff_closed_at = ?, handoff_outcome = 'LOGIN_EXPIRED', login_dispatch = 'REOPENED'"
            + " where user_id = ? and handoff_need = 'LOGIN'", Timestamp.from(clock.instant()), user.id())).isOne();
        clock.set(since.plusSeconds(2));
        jdbc.update("update delegated_subtask set resumed_at = ? where id = ?", Timestamp.from(clock.instant()), subtaskId);

        clock.set(since.plus(Duration.ofMinutes(31)));
        assertThat(resumes.resume(user, caller, null, false, offerId)).contains("30분이 지나");
        clock.set(since.plusSeconds(3));

        offerArgs.set(null);
        resumes.resume(user, caller, null, false, offerId);
        assertThat(offerArgs.get()).as("상품 탭부터 다시 연다").contains("\"stage\":\"START\"");
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and handoff_need = 'LOGIN'", Long.class, user.id()))
            .as("새 로그인 카드가 뜬다").isEqualTo(2);
    }


    @Test
    @DisplayName("준비 권한(30분)이 끝난 막힌 준비 넘기기의 다시 하기는 거절하고 넘기기를 열어 두며, 그 카드는 시간 지남이라 다시 찾기가 열린다")
    void retryAfterPreparationExpiredOpensRetrySearch() throws Exception {
        useFinalPurchase();
        Instant since = clock.instant();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, "옵션 팝업이 닫히지 않는다", false, offerId);
        var raw = ByteBuffer.wrap(jdbc.queryForObject("select public_id from connector_action where user_id = ? and handoff_need is not null",
            byte[].class, user.id()));
        UUID handoffId = new UUID(raw.getLong(), raw.getLong());
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThatThrownBy(() -> buttons.close(user, conversationId(), handoffId, HandoffCloseOutcome.RETRY))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        assertThat(jdbc.queryForObject("select handoff_closed_at from connector_action where user_id = ? and handoff_need is not null",
            Timestamp.class, user.id())).as("거절한 넘기기는 열린 채다").isNull();

        jdbc.update("update delegated_subtask set status = 'PAUSED' where id = ?", subtaskId);
        assertThat(waits.of(subtaskId, since).timedOut()).as("만료된 준비의 카드는 시간 지남이다").isTrue();
        assertThat(offers.retry(user, offerId).status()).isEqualTo("RETRIED");
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(jdbc.queryForObject("select handoff_outcome from connector_action where user_id = ? and handoff_need is not null",
            String.class, user.id())).as("다시 찾기가 열린 준비 넘기기를 대신해 닫는다").isEqualTo("SUPERSEDED");
        var after = waits.of(subtaskId, since);
        assertThat(after.human()).as("남은 넘기기가 다시 실행을 막지 않는다").isFalse();
        assertThat(after.inputs()).singleElement().asString().contains("다시 찾기를 눌렀다");
        eventually(() -> !"PAUSED".equals(subtaskStatus()), "다시 찾기 사건이 멈춘 하위 작업의 다시 실행을 청한다");
    }


    @Test
    @DisplayName("손자 실행이 띄운 카드의 막힌 준비를 다시 하기로 닫으면 다시 실행 입력이 카드를 띄운 담당에게 카드 번호와 다시 하기를 맡기라고 한다")
    void grandchildRetryHandoffRoutesToCardAgent() throws Exception {
        useFinalPurchase();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        offers.choose(user, offerId, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        answerPreparation();
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, offerId);
        resumes.resume(user, caller, "옵션 팝업이 닫히지 않는다", false, offerId);
        var raw = ByteBuffer.wrap(jdbc.queryForObject("select public_id from connector_action where user_id = ? and handoff_need is not null",
            byte[].class, user.id()));
        UUID handoffId = new UUID(raw.getLong(), raw.getLong());
        // 하위 작업의 에이전트를 카드를 띄운 실행의 에이전트와 다르게 둔다
        jdbc.update("update delegated_subtask set agent_id = ? where id = ?", -1L, subtaskId);
        clock.set(clock.instant().plusSeconds(1));
        Instant since = clock.instant();

        assertThat(buttons.close(user, conversationId(), handoffId, HandoffCloseOutcome.RETRY)).isEqualTo(HandoffCloseResult.RESUMED);

        String cardAgent = jdbc.queryForObject(
            "select a.code from agent a join agent_execution e on e.agent_id = a.id where e.hermes_session_id = ?", String.class, session);
        assertThat(waits.of(subtaskId, since).inputs()).anySatisfy(input -> assertThat(input)
            .contains(cardAgent + " 에게 agent_delegate 로 맡긴다")
            .contains("처음부터 다시 해 달라고 했다")
            .contains("카드 번호: " + offerId));
    }


    @Test
    @DisplayName("손자 실행이 띄운 카드에 다시 찾기를 누르면 다시 실행 입력이 카드를 띄운 담당에게 다시 찾기를 맡기라고 한다")
    void grandchildRetryRoutesToCardAgent() {
        Instant since = clock.instant();
        makeGrandchild();
        showCard(UUID.randomUUID().toString());
        UUID offerId = onlyCard().offerId();
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));

        assertThat(offers.retry(user, offerId).status()).isEqualTo("RETRIED");

        String cardAgent = jdbc.queryForObject(
            "select a.code from agent a join agent_execution e on e.agent_id = a.id where e.hermes_session_id = ?", String.class, session);
        assertThat(waits.of(subtaskId, since).inputs()).singleElement().asString()
            .contains("다시 찾기를 눌렀다")
            .contains(cardAgent + " 에게 agent_delegate 로 맡긴다")
            .contains("prepare_offer 를 다시 부른다");
    }


    private void useFinalPurchase() {
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::withFinalPurchase).toList()).when(hermes).readCatalog();
        resetCache();
    }


    /** 주문서 준비 대역이다. 처음은 상품 탭을, 다음은 준비한 주문서를 돌려준다. */
    private void makeGrandchild() {
        String name = "owner-" + UUID.randomUUID();
        var parent = agents.saveAndFlush(Agent.of(name, "맡긴 비서", name, "http://localhost",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, user.id()));
        var run = runs.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(parent.id()).profileName(name)
            .conversationId(conversationId()).hermesSessionId(name).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant()).build());
        linkParentQuestion(run.id());
        jdbc.update("update delegated_subtask set current_execution_id = ?, agent_id = ? where id = ?", run.id(), parent.id(), subtaskId);
        jdbc.update("update agent_execution set parent_execution_id = ?, root_execution_id = ? where hermes_session_id = ?",
            run.id(), run.id(), session);
    }


    private void linkParentQuestion(Long execution) {
        Long question = jdbc.queryForObject("select question_message_id from agent_execution where hermes_session_id = ?", Long.class, session);
        jdbc.update("update agent_execution set subtask_id = ?, question_message_id = ?, last_choice = false where id = ?", subtaskId, question, execution);
    }


    private void resumeChosenWork() {
        // 고른 뒤 대기열에 들어간 작업을 시험 실행이 다시 맡는다.
        jdbc.update("update delegated_subtask set status = 'RUNNING' where id = ?", subtaskId);
        attachExecution(subtaskId, session);
    }


    private void answerPreparation() {
        resumeChosenWork();
        doAnswer(invocation -> {
            offerArgs.set(invocation.getArgument(3));
            var asked = JSON.readTree((String)invocation.getArgument(3));
            if (!asked.has("stage")) {
                return CallResult.success(offer);
            }
            return CallResult.success("START".equals(asked.path("stage").stringValue())
                ? JSON.readTree("{\"status\":\"NAVIGATE\",\"tab\":\"TAB1\",\"document\":\"PRODUCTDOC\"}")
                : JSON.readTree("""
                    {"status":"READY","tab":"TAB2","document":"DOC1","checkoutRef":"DRAFT1","button":"BUTTON1","product":"1234567",
                     "title":"두유","options":["빨강"],"quantity":2,"currency":"KRW","orderTotalKrw":23000,
                     "usablePointsKrw":3000,"allAvailable":true,"noneAvailable":true,"requiresConsent":false,
                     "cards":[{"ref":"ONLYINSERVER","label":"카드 ••12"}],"lastCardRef":"ONLYINSERVER","shipping":"집 (기본 배송지)"}
                    """));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
    }


    private long approvalRows() {
        return jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class, user.id());
    }


    /** 이 사용자의 결제 승인 줄 하나의 상태다. */
    private String paymentStatus() {
        return jdbc.queryForObject("select status from connector_action where user_id = ? and status is not null", String.class, user.id());
    }


    private long runCount() {
        return jdbc.queryForObject("select count(*) from agent_execution where conversation_id = ?", Long.class, conversationId());
    }


    private String subtaskStatus() {
        return jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtaskId);
    }


    private static void eventually(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError(what);
    }


    private long messageCount() {
        return jdbc.queryForObject("select count(*) from chat_message where conversation_id = ?", Long.class, conversationId());
    }


    private String storedStatus(UUID id) {
        return jdbc.queryForObject("select status from product_offer where public_id = ?", String.class,
            ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array());
    }


    private void showCard(String toolCallId) {
        showCard(session, toolCallId);
    }


    private void showCard(String fromSession, String toolCallId) {
        showCard(fromSession, toolCallId, null);
    }


    /** @param pick 담당이 고른 값 JSON. 없으면 null */
    private String showCard(String fromSession, String toolCallId, String pick) {
        return publicPolicy.decide(profile, fromSession, fromSession, toolCallId, ProductOffersTest.OFFER_HERMES_TOOL,
            ProductOffersTest.OFFER_TOOL, "{\"v\":1,\"title\":\"두유\",\"sellers\":[\"" + ProductOffersTest.SELLER_URL + "\"]"
                + (pick == null ? "" : ",\"pick\":" + pick) + "}")
            .message();
    }


    private OfferView onlyCard() {
        var found = offers.list(user, conversationId());
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private TaskCardView workCard() {
        var works = cards.cards(user, conversationId()).cards().stream().filter(card -> card.workId() != null).toList();
        assertThat(works).hasSize(1);
        return works.getFirst();
    }


    private Long conversationId() {
        return jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
    }


    /** 같은 대화의 다른 일의 하위 작업 줄이다. 실행은 {@link #sessionIn} 이 만든다. */
    private Long newSubtask() {
        Timestamp at = Timestamp.from(clock.instant());
        String key = "offer-other-" + UUID.randomUUID();
        Long agent = jdbc.queryForObject("select agent_id from agent_execution where hermes_session_id = ?", Long.class, session);
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '다른 일', '다른 일', '[]', 'PAUSED', ?, ?, ?, ?, ?, ?)",
            key, user.id(), conversationId(), agent, at, at, key, key, at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ? where id = ?", id, id);
        return id;
    }


    /** 그 하위 작업의 실행 하나를 같은 대화에 새 session 으로 만든다. */
    private String sessionIn(Long otherSubtaskId) {
        String other = "fos-other-" + UUID.randomUUID();
        var base = runs.findAll().stream().filter(run -> session.equals(run.hermesSessionId())).findFirst().orElseThrow();
        runs.saveAndFlush(AgentExecution.builder().userId(base.userId()).agentId(base.agentId()).profileName(profile)
            .conversationId(base.conversationId()).hermesSessionId(other).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant()).build());
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ? where hermes_session_id = ?", otherSubtaskId,
            "delegation-" + other, other);
        linkPurchaseQuestion(other, false);
        attachExecution(otherSubtaskId, other);
        return other;
    }


    /** 카드를 띄울 실행을 그 상태의 하위 작업 하나짜리 일의 실행으로 만든다. 카드 응답은 맡긴 실행({@code delegation_key})만 읽는다. */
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


    private void resetCache() {
        try {
            var field = cache.getClass().getDeclaredField("readAt");
            field.setAccessible(true);
            field.set(cache, null);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
