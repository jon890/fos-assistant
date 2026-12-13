package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.UserBrowser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionClaims;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionClaimInput;
import com.bifos.assistant.connector.financial.application.dto.PurchasePaymentEvidence;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.CapturingTaskScheduler;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 상품 고르기 카드(docs/features/connectors/purchase-flow/spec.md 의 REQ3, REQ6)를 공개 진입점(정책 판정과 카드 서비스)으로 본다.
 *
 * <p>대역 토스 플러그인의 연결 상태는 그대로 쓰고, 카탈로그는 실행 도구를 주문서 준비로, 읽기 도구 하나를 카드 도구로 바꾼 선언으로 읽는다.
 * 카드 원문은 공유 사례 표의 첫 줄이고, 주문서 준비 응답은 주문서 사례 표의 첫 줄이다.
 */
class ProductOffersTest extends FinancialConnectorTestBase {
    static final String OFFER_TOOL = "get_quotes";
    static final String OFFER_HERMES_TOOL = "mcp__tossinvest__get_quotes";
    static final String SELLER_URL = "https://smartstore.naver.com/sample-shop/products/1234567";
    @Autowired
    ConnectorPolicyService publicPolicy;
    @Autowired
    ProductOffers offers;
    @Autowired
    ConnectorCatalogCache cache;
    @Autowired
    ConnectorApprovalResume resumes;
    @Autowired
    ConnectorActionService approvalCards;
    @Autowired
    ConnectorExecutionClaims claims;
    @Autowired
    SessionOwnerResolver owners;
    @Autowired
    ExecutionQuestions questions;
    @Autowired
    TurnCancellation turns;
    @Autowired
    TrackingBackgroundTasks background;
    @Autowired
    ChatMessageRepository messages;
    @Autowired
    HandoffButtons handoffButtons;
    @Autowired
    CapturingTaskScheduler scheduler;
    @Autowired
    PurchaseTaskFacts purchaseTasks;
    @Autowired
    ConnectorPaymentContexts paymentContexts;
    @Autowired
    PurchaseOrderScreens screens;
    @Autowired
    UserBrowserRepository browsers;
    JsonNode checkout;
    ObjectNode offer;
    /** 카드 도구 대역이 돌려줄 값이다. */
    Supplier<CallResult> offerAnswer;
    final AtomicInteger offerCalls = new AtomicInteger();
    final AtomicInteger prepareCalls = new AtomicInteger();
    volatile String preparedArgs;


    @BeforeEach
    void offerCatalog() throws Exception {
        linkPurchaseQuestion(session);
        checkout = JSON.readTree(Files.readString(Path.of("../test/resources/checkout-snapshot-v1.json"))).get("cases").get(0);
        offer = (ObjectNode)JSON.readTree(Files.readString(Path.of("../test/resources/offer-snapshot-v1.json"))).get("cases").get(0)
            .get("payload").deepCopy();
        // 첫 판매처를 주문서 사례의 상품으로 맞춘다. 준비 대역의 응답이 그 상품이다.
        ObjectNode first = (ObjectNode)offer.get("sellers").get(0);
        first.put("url", SELLER_URL).put("price_krw", 10000);
        ObjectNode color = JSON.createObjectNode().put("name", "색상");
        color.putArray("values").add(JSON.createObjectNode().put("label", "빨강").put("extra_krw", 0).put("sold_out", false))
            .add(JSON.createObjectNode().put("label", "파랑").put("extra_krw", 0).put("sold_out", true));
        first.putArray("options").add(color);
        offerAnswer = () -> CallResult.success(offer);
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::offered).toList()).when(hermes).readCatalog();
        doAnswer(invocation -> {
            offerCalls.incrementAndGet();
            return offerAnswer.get();
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        doAnswer(invocation -> {
            prepareCalls.incrementAndGet();
            preparedArgs = invocation.getArgument(3);
            ObjectNode prepared = JSON.createObjectNode().put("v", 1);
            prepared.set("executionArgs", checkout.get("executionArgs"));
            prepared.set("summary", checkout.get("summary"));
            return CallResult.success(prepared);
        }).when(hermes).prepare(anyString(), anyString(), anyString(), anyString());
        resetCache();
    }


    @AfterEach
    void forgetOffers() {
        if (user != null) {
            jdbc.update("delete from product_offer where user_id = ?", user.id());
            jdbc.update("delete from user_browser where user_id = ?", user.id());
        }
        resetCache();
    }


    @Test
    @DisplayName("카드 도구 호출은 플러그인 원문으로 30분짜리 열린 카드를 만들고 같은 호출이 다시 와도 카드는 하나다")
    void createsOneCardPerCall() {
        String call = UUID.randomUUID().toString();
        var answer = showCard(call);
        assertThat(answer.allowed()).isFalse();
        assertThat(answer.actionId()).isNull();
        assertThat(answer.message()).startsWith("[승인 대기]").contains("상품 고르기 카드");
        assertThat(showCard(call).message()).isEqualTo(answer.message());
        assertThat(offerCalls.get()).isEqualTo(1);

        var card = onlyCard();
        assertThat(card.status()).isEqualTo("OPEN");
        assertThat(card.snapshot()).isEqualTo(offer);
        assertThat(card.rootExecutionId()).isNotNull();
        assertThat(card.expiresAt()).isEqualTo(now.plus(Duration.ofMinutes(30)));
        assertThat(card.choice()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).as("승인 줄을 만들지 않는다").isZero();
    }


    @Test
    @DisplayName("살펴보기 트리의 카드 도구 호출과 모양이 틀린 원문은 카드를 만들지 않는다")
    void refusesCheckTreeAndBadSnapshot() {
        Long check = checkTree(false);
        try {
            assertThat(showCard(UUID.randomUUID().toString()).message()).contains("먼저 살펴보기");
        } finally {
            checks.deleteById(check);
        }
        offer.put("v", 2);
        assertThat(showCard(UUID.randomUUID().toString()).message()).contains("만들지 못했다");
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("사람이 없는 실행이 카드 도구를 부르면 ATTENDED_ONLY 거절 줄만 남고 카드 도구 HTTP 와 카드 줄이 없다")
    void unattendedRunCannotShowCard() {
        assertThat(jdbc.update("update agent_execution set unattended = true where hermes_session_id = ?", session)).isEqualTo(1);
        String call = UUID.randomUUID().toString();

        var answer = showCard(call);

        assertThat(answer.allowed()).isFalse();
        assertThat(answer.actionId()).isNull();
        var recorded = actions.findByDedupeKey(ConnectorActionKey.of(profile, session, session, call).value()).orElseThrow();
        assertThat(recorded.decision()).isEqualTo(ActionDecision.DENIED);
        assertThat(recorded.denyReason()).isEqualTo(ActionDenyReason.ATTENDED_ONLY);
        assertThat(offerCalls.get()).isZero();
        assertThat(offers.list(user, conversationId())).isEmpty();
    }


    @Test
    @DisplayName("판매처 선택을 사용자 메시지로 한 번 기록하고 주문서 확인 뒤 결제를 사람에게 넘긴다")
    void choosesOnceAndStartsCheckoutOnResume() throws InterruptedException {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        ((ObjectNode)checkout.get("summary")).put("itemAmountKrw", 19000).put("expectedTotalKrw", 22000);
        ((ObjectNode)checkout.get("executionArgs")).put("expectedTotalKrw", 22000);
        doAnswer(invocation -> {
            ConnectorApprovedExecution execution = invocation.getArgument(3);
            assertThat(JSON.readTree(execution.argsJson()).get("expectedTotalKrw").longValue()).isEqualTo(23000);
            assertThat(actions.findByStatusWithoutContentJobDecidedBefore(ActionStatus.EXECUTING, now.plusSeconds(1)))
                .noneMatch(action -> action.userId().equals(user.id()));
            assertThat(approvalCards.listForConversation(user, conversationId())).isEmpty();
            claims.claim(new ConnectorExecutionClaimInput(execution.ticket(), "create_order", execution.argsSha256(), Map.of()));
            return CallResult.success(JSON.readTree("""
                {"status":"ORDER_SHEET_READY","finalAmountKrw":23000,"tab":"12345678"}
                """));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var chosen = offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강", "맛", "담백"), 2));
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(chosen.status()).isEqualTo("CHOSEN");
        assertThat(chosen.choice().get("total_krw").longValue()).isEqualTo(23000);
        assertThat(chosen.actionId()).isNull();
        assertThat(prepareCalls.get()).isZero();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId()))
            .filteredOn(message -> message.content().contains("빨강, 2개, 23,000원으로 주문 진행해 주세요.")).hasSize(1);
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);

        clock.set(now.plus(Duration.ofMinutes(10)));
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, id);
        var action = actions.findByPublicId(onlyCard().actionId()).orElseThrow();
        assertThat(action.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(action.decidedAt()).isEqualTo(now);
        assertThat(action.handoff().need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(JSON.readTree(preparedArgs)).isEqualTo(JSON.readTree("{\"url\":\"" + SELLER_URL
            + "\",\"quantity\":2,\"options\":[\"빨강\"]}"));
        resumes.resume(user, caller, null, false, id);
        assertThat(prepareCalls.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("대화에 진행 중인 답변이 있으면 선택과 주문 메시지를 남기지 않는다")
    void keepsOfferOpenWhileConversationIsBusy() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        var handle = turns.open(user.id(), conversationId());
        try {
            assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.CONVERSATION_BUSY);
            assertThat(onlyCard().status()).isEqualTo("OPEN");
            assertThat(onlyCard().choice()).isNull();
            assertThat(messages.findByConversationIdOrderByIdAsc(conversationId())).extracting(message -> message.content()).containsExactly("상품 주문을 준비해 주세요.");
        } finally {
            turns.close(handle);
        }
    }


    @Test
    @DisplayName("그 판매처에 없거나 품절인 옵션, 옵션을 모르는 판매처, 범위 밖 판매처와 수량은 서버가 거절하고 카드는 열려 있다")
    void refusesChoicesTheSellerCannotTake() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        for (var choice : List.of(
            new OfferChoice(0, Map.of("색상", "초록"), 1),
            new OfferChoice(0, Map.of("색상", "파랑"), 1),
            new OfferChoice(0, Map.of(), 1),
            new OfferChoice(1, Map.of(), 1),
            new OfferChoice(2, Map.of(), 1),
            new OfferChoice(-1, Map.of(), 1),
            new OfferChoice(0, Map.of("색상", "빨강"), 0),
            new OfferChoice(0, Map.of("색상", "빨강"), 100))) {
            assertThatThrownBy(() -> offers.choose(user, id, choice)).as(choice.toString())
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_INVALID_CHOICE);
        }
        assertThat(onlyCard().status()).isEqualTo("OPEN");
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("준비 금액이 판매처 단추보다 1원 크면 두 금액을 전하고 실행과 결제 넘기기를 하지 않는다")
    void rejectsPreparedIncrease() throws InterruptedException {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        ((ObjectNode)checkout.get("summary")).put("itemAmountKrw", 20001).put("expectedTotalKrw", 23001);
        ((ObjectNode)checkout.get("executionArgs")).put("expectedTotalKrw", 23001);
        offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));
        var caller = owners.resolve(profile, session, session);

        String reply = resumes.resume(user, caller, null, false, id);

        var actionId = onlyCard().actionId();
        assertThat(actionId).as("금액 차이로 거절된 승인 줄을 카드에 연결한다. 응답: %s", reply).isNotNull();
        var action = actions.findByPublicId(actionId).orElseThrow();
        assertThat(action.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action.errorCode()).isEqualTo("purchase_amount_changed");
        assertThat(action.handoff()).isNull();
        assertThat(reply).contains("23000", "23001");
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("모델이 직접 주문서 준비를 부르면 카드 안내로 거절하고 준비를 보내지 않는다")
    void blocksDirectPrepare() {
        var answer = publicPolicy.decide(profile, session, session, UUID.randomUUID().toString(),
            "mcp__tossinvest__prepare_trade", "prepare_trade", "{}");
        assertThat(answer.allowed()).isFalse();
        assertThat(answer.message()).contains("상품 고르기 카드");
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("30분이 지나면 카드는 EXPIRED 로 보이고 고르기를 거절한다")
    void expiresAfterThirtyMinutes() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        clock.set(now.plus(Duration.ofMinutes(30)));
        assertThat(onlyCard().status()).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(jdbc.queryForObject("select status from product_offer where public_id = ?", String.class,
            uuidBytes(id))).isEqualTo("EXPIRED");
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("취소는 단추를 끄고 승인 줄을 만들지 않으며 취소한 카드는 고를 수 없다")
    void cancelStartsNothing() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        assertThat(offers.cancel(user, id).status()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).isZero();
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("카드가 뜬 대화를 지우면 그 카드는 고르거나 취소할 수 없고 승인 줄을 만들지 않는다")
    void deletedConversationHidesCard() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        jdbc.update("update conversation set deleted_at = ? where id = ?", Timestamp.from(now), conversationId());
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND);
        assertThatThrownBy(() -> offers.cancel(user, id))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND);
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("같은 대화에 새 카드가 생기면 수명 안의 앞 카드만 접고 그 카드는 고르거나 취소할 수 없다")
    void foldsEarlierOpenCardInTheSameConversation() {
        String firstCall = UUID.randomUUID().toString();
        showCard(firstCall);
        UUID first = onlyCard().offerId();
        showCard(UUID.randomUUID().toString());
        UUID second = offers.list(user, conversationId()).get(1).offerId();
        showCard(UUID.randomUUID().toString());
        showCard(firstCall);

        var cards = offers.list(user, conversationId());
        assertThat(cards).extracting(OfferView::offerId).containsExactly(first, second, cards.get(2).offerId());
        assertThat(cards).extracting(OfferView::status).containsExactly("FOLDED", "FOLDED", "OPEN");
        assertThat(storedStatus(first)).isEqualTo("FOLDED");
        assertThat(storedStatus(second)).isEqualTo("FOLDED");
        assertThatThrownBy(() -> offers.choose(user, first, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThatThrownBy(() -> offers.cancel(user, first))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(storedStatus(first)).isEqualTo("FOLDED");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId())).extracting(message -> message.content()).containsExactly("상품 주문을 준비해 주세요.");
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).isZero();
    }


    @Test
    @DisplayName("이미 고른 카드와 승인 줄, 취소한 카드, 수명이 지난 카드, 다른 대화의 카드는 접지 않는다")
    void leavesChosenCancelledExpiredAndOtherConversations() throws InterruptedException {
        UUID other = UUID.randomUUID();
        jdbc.update("""
            insert into product_offer (public_id, user_id, conversation_id, origin_execution_id, connector_id, binding_id,
                dedupe_key, snapshot, snapshot_key_id, status, expires_at, created_at)
            values (?, ?, ?, 1, 'other', 1, ?, '', 1, 'OPEN', ?, ?)
            """, uuidBytes(other), user.id(), conversationId() + 1, "other-" + other, Timestamp.from(now.plus(Duration.ofMinutes(30))),
            Timestamp.from(now));
        showCard(UUID.randomUUID().toString());
        UUID chosen = onlyCard().offerId();
        offers.choose(user, chosen, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));
        var chosenRow = jdbc.queryForMap("select status, choice, action_id from product_offer where public_id = ?", uuidBytes(chosen));
        Long actions = jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id());

        showCard(UUID.randomUUID().toString());

        assertThat(jdbc.queryForMap("select status, choice, action_id from product_offer where public_id = ?", uuidBytes(chosen)))
            .isEqualTo(chosenRow);
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isEqualTo(actions);
        UUID cancelled = offers.list(user, conversationId()).get(1).offerId();
        assertThat(offers.cancel(user, cancelled).status()).isEqualTo("CANCELLED");
        showCard(UUID.randomUUID().toString());
        assertThat(storedStatus(cancelled)).isEqualTo("CANCELLED");
        UUID expired = offers.list(user, conversationId()).get(2).offerId();
        clock.set(now.plus(Duration.ofMinutes(30)));
        showCard(UUID.randomUUID().toString());

        assertThat(storedStatus(other)).isEqualTo("OPEN");
        assertThat(storedStatus(expired)).isEqualTo("OPEN");
        assertThat(offers.list(user, conversationId()).stream().filter(card -> card.offerId().equals(expired)).findFirst().orElseThrow().status())
            .isEqualTo("EXPIRED");
        assertThat(offers.list(user, conversationId()).getLast().status()).isEqualTo("OPEN");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("같은 대화에 카드 둘을 함께 만들면 둘 다 대화 줄에서 기다린 뒤 앞 카드만 접힌다")
    void concurrentCreatesFoldOnlyTheEarlierCard() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Long> holdingSession = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<?> holding = holdConversation(pool, holdingSession, release);
            List<Future<ConnectorPolicyAnswer>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String call = UUID.randomUUID().toString();
                tasks.add(pool.submit(() -> showCard(call)));
            }
            assertConversationLockWait(mysql(), holdingSession.get(), 2, tasks);
            release.countDown();
            List<ConnectorPolicyAnswer> answers = new ArrayList<>();
            for (Future<ConnectorPolicyAnswer> task : tasks) {
                answers.add(task.get(20, TimeUnit.SECONDS));
            }
            holding.get(20, TimeUnit.SECONDS);
            assertThat(answers).extracting(ConnectorPolicyAnswer::message)
                .allMatch(message -> message.contains("상품 고르기 카드를 대화에 띄웠다"));
            assertThat(offers.list(user, conversationId())).extracting(OfferView::status).containsExactly("FOLDED", "OPEN");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("고르기가 대화 줄에서 기다리는 동안 접히면 잠금 전 상태로 고르지 않는다")
    void rejectsChooseThatReadOpenBeforeFold() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID first = onlyCard().offerId();
        ApiException error = foldWhileWaiting(first, () -> {
            try {
                offers.choose(user, first, new OfferChoice(0, Map.of("색상", "빨강"), 2));
                return null;
            } catch (ApiException ex) {
                return ex;
            }
        });
        assertThat(error).isNotNull();
        assertThat(error.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(storedStatus(first)).isEqualTo("FOLDED");
        assertThat(jdbc.queryForObject("select choice from product_offer where public_id = ?", String.class, uuidBytes(first))).isNull();
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isZero();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("취소가 대화 줄에서 기다리는 동안 접히면 잠금 전 상태로 취소하지 않는다")
    void rejectsCancelThatReadOpenBeforeFold() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID first = onlyCard().offerId();
        ApiException error = foldWhileWaiting(first, () -> {
            try {
                offers.cancel(user, first);
                return null;
            } catch (ApiException ex) {
                return ex;
            }
        });
        assertThat(error).isNotNull();
        assertThat(error.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(storedStatus(first)).isEqualTo("FOLDED");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("고르기와 새 카드 생성이 겹쳐도 고른 카드는 접히지 않고 접힌 카드의 고르기는 거절된다")
    void chooseOverlappingNewCardKeepsChosenRow() throws Exception {
        showCard(UUID.randomUUID().toString());
        UUID first = onlyCard().offerId();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ApiException> choosing = pool.submit(() -> {
                start.await();
                try {
                    offers.choose(user, first, new OfferChoice(0, Map.of("색상", "빨강"), 2));
                    return null;
                } catch (ApiException ex) {
                    return ex;
                }
            });
            Future<ConnectorPolicyAnswer> creating = pool.submit(() -> {
                start.await();
                return showCard(UUID.randomUUID().toString());
            });
            start.countDown();
            ApiException chooseError = choosing.get(20, TimeUnit.SECONDS);
            ConnectorPolicyAnswer created = creating.get(20, TimeUnit.SECONDS);
            assertThat(created.message()).contains("상품 고르기 카드를 대화에 띄웠다");
            assertThat(offers.list(user, conversationId())).hasSize(2);
            if (chooseError == null) {
                background.awaitIdle(Duration.ofSeconds(10));
                assertThat(offers.list(user, conversationId())).extracting(OfferView::status).containsExactly("CHOSEN", "OPEN");
                var chosen = jdbc.queryForMap("select status, choice, action_id from product_offer where public_id = ?", uuidBytes(first));
                assertThat(chosen.get("status")).isEqualTo("CHOSEN");
                assertThat(chosen.get("choice")).isNotNull();
                Long actions = jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id());
                showCard(UUID.randomUUID().toString());
                assertThat(jdbc.queryForMap("select status, choice, action_id from product_offer where public_id = ?", uuidBytes(first)))
                    .isEqualTo(chosen);
                assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isEqualTo(actions);
            } else {
                assertThat(chooseError.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
                assertThat(storedStatus(first)).isEqualTo("FOLDED");
                assertThat(offers.list(user, conversationId()).get(1).status()).isEqualTo("OPEN");
                assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }


    @Test
    @DisplayName("다른 사용자의 카드는 같은 대화여도 접히지 않는다")
    void leavesAnotherUsersOpenCard() {
        UUID other = UUID.randomUUID();
        long otherUser = user.id() + 1_000_000L;
        jdbc.update("""
            insert into product_offer (public_id, user_id, conversation_id, origin_execution_id, connector_id, binding_id,
                dedupe_key, snapshot, snapshot_key_id, status, expires_at, created_at)
            values (?, ?, ?, 1, 'other', 1, ?, '', 1, 'OPEN', ?, ?)
            """, uuidBytes(other), otherUser, conversationId(), "other-user-" + other, Timestamp.from(now.plus(Duration.ofMinutes(30))),
            Timestamp.from(now));
        try {
            showCard(UUID.randomUUID().toString());
            assertThat(storedStatus(other)).isEqualTo("OPEN");
            assertThat(onlyCard().status()).isEqualTo("OPEN");
        } finally {
            jdbc.update("delete from product_offer where user_id = ?", otherUser);
        }
    }


    @Test
    @DisplayName("다른 사람의 카드는 없는 카드와 같다")
    void hidesOthersCards() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        var other = new CurrentUser(otherUser(), "other@example.test", "다른 사람", 1L, UserRole.MEMBER);
        assertThatThrownBy(() -> offers.cancel(other, id))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND);
        assertThatThrownBy(() -> offers.choose(other, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND);
        assertThat(offers.list(other, conversationId())).isEmpty();
    }


    /** 대화 줄을 잡은 채 기다리게 하고, 대기가 보이면 카드를 접고 커밋한다. 잠금 전 상태를 쓰면 고르기나 취소가 성공한다. */
    private ApiException foldWhileWaiting(UUID offerId, Supplier<ApiException> attempt) throws Exception {
        boolean mysql = mysql();
        CountDownLatch seen = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Long> holdingSession = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holding = pool.submit(() -> new TransactionTemplate(manager).execute(status -> {
                holdingSession.set(sessionId(mysql));
                conversations.findByIdForMessageWrite(conversationId()).orElseThrow();
                seen.countDown();
                await(release);
                jdbc.update("update product_offer set status = 'FOLDED' where public_id = ?", uuidBytes(offerId));
                return null;
            }));
            assertThat(seen.await(5, TimeUnit.SECONDS)).isTrue();
            Future<ApiException> waiting = pool.submit(attempt::get);
            assertConversationLockWait(mysql, holdingSession.get(), 1, List.of(waiting));
            release.countDown();
            holding.get(20, TimeUnit.SECONDS);
            return waiting.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    /** 대화 줄을 배타 잠근 채 둔다. 생성이 그 줄에서 기다리는지 확인한 뒤에 푼다. */
    private Future<?> holdConversation(ExecutorService pool, AtomicReference<Long> holdingSession, CountDownLatch release) throws Exception {
        boolean mysql = mysql();
        CountDownLatch seen = new CountDownLatch(1);
        Future<?> holding = pool.submit(() -> new TransactionTemplate(manager).execute(status -> {
            holdingSession.set(sessionId(mysql));
            conversations.findByIdForMessageWrite(conversationId()).orElseThrow();
            seen.countDown();
            await(release);
            return null;
        }));
        assertThat(seen.await(5, TimeUnit.SECONDS)).isTrue();
        return holding;
    }


    private void assertConversationLockWait(boolean mysql, Long holdingSession, int waiters, List<? extends Future<?>> pending)
        throws InterruptedException {
        // 한 요청이 잠금 대기를 여러 줄로 남겨도 요청 수로 센다. 공유 잠금 대기는 세지 않는다. 그 잠금은 이후 쓰기 잠금과 교착한다.
        String sql = mysql
            ? "select count(distinct w.requesting_thread_id) from performance_schema.data_lock_waits w"
                + " join performance_schema.data_locks l on l.engine_lock_id = w.requesting_engine_lock_id"
                + " join performance_schema.threads t on t.thread_id = w.blocking_thread_id"
                + " where l.object_schema = database() and l.object_name = 'conversation' and t.processlist_id = ?"
                + " and l.lock_mode like 'X%'"
            : "select count(distinct session_id) from information_schema.sessions where blocker_id = ?"
                + " and lower(executing_statement) like '%conversation%'"
                + " and lower(executing_statement) like '%for update%'";
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        Long observed = 0L;
        while (System.nanoTime() < deadline) {
            observed = jdbc.queryForObject(sql, Long.class, holdingSession);
            if (observed != null && observed >= waiters) {
                break;
            }
            if (pending.stream().anyMatch(Future::isDone)) {
                break;
            }
            Thread.sleep(20);
        }
        assertThat(observed).as("DB가 보유 세션의 conversation 행 쓰기 잠금을 기다리는 요청을 확인해야 한다").isGreaterThanOrEqualTo((long)waiters);
        assertThat(pending).allMatch(future -> !future.isDone());
    }


    private boolean mysql() {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>)connection -> "MySQL".equals(connection.getMetaData().getDatabaseProductName())));
    }


    private Long sessionId(boolean mysql) {
        return jdbc.queryForObject(mysql ? "select connection_id()" : "select session_id()", Long.class);
    }


    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("lock wait timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    @Test
    @MysqlCase(MysqlCase.Reason.QUERY_OUTSIDE_REPOSITORY)
    @DisplayName("카드를 띄운 뒤 질문 연결이 사라지면 판매처를 골라도 주문서 준비와 실행 줄이 없다")
    void rejectsLostOriginAtSelection() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        jdbc.update("update agent_execution set question_message_id = null where hermes_session_id = ?", session);
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(onlyCard().status()).isEqualTo("OPEN");
        assertThat(prepareCalls.get()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class, user.id())).isZero();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.QUERY_OUTSIDE_REPOSITORY)
    @DisplayName("주문서를 연 뒤 무인 실행으로 바뀌면 최종 승인과 실행을 거절한다")
    void rejectsUnattendedAtApproval() throws Exception {
        var ready = prepareFinalPurchase();
        jdbc.update("update agent_execution set unattended = true where hermes_session_id = ?", session);
        assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    private ConnectorPolicyAnswer showCard(String toolCallId) {
        return publicPolicy.decide(profile, session, session, toolCallId, OFFER_HERMES_TOOL, OFFER_TOOL,
            "{\"v\":1,\"title\":\"두유\",\"sellers\":[\"" + SELLER_URL + "\"]}");
    }


    private OfferView onlyCard() {
        var cards = offers.list(user, conversationId());
        assertThat(cards).hasSize(1);
        return cards.getFirst();
    }


    private Long conversationId() {
        return jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
    }


    private String storedStatus(UUID id) {
        return jdbc.queryForObject("select status from product_offer where public_id = ?", String.class, uuidBytes(id));
    }


    private static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    @Test
    @DisplayName("결제 카드에서 승인 전 화면이 넘어가면 결제 0건, screen_passed 기록, 다시 시작은 정상")
    void screenPassedBeforePayment() throws Exception {
        clock.set(now);
        var old = prepareFinalPurchase();
        var passed = Timestamp.from(now.plusSeconds(1));
        jdbc.update("""
            insert into user_browser (user_id, status, profile_key, version, started_at, screen_passed_at, created_at, updated_at)
            values (?, 'RUNNING', ?, 0, ?, ?, ?, ?)
            """, user.id(), "a".repeat(64), Timestamp.from(now.minusSeconds(1)), passed, passed, passed);
        clock.set(now.plusSeconds(2));
        var failed = approveAndWait(old);
        assertThat(failed.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(failed.errorCode()).isEqualTo("screen_passed");
        assertThat(approveAndWait(old).publicId()).isEqualTo(failed.publicId());
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        var previous = owners.resolve(profile, session, session);
        previous.markFailed("screen_passed", clock.instant());
        runs.saveAndFlush(previous);
        session = "fos-" + UUID.randomUUID();
        runs.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(previous.agentId()).profileName(profile)
            .conversationId(previous.conversationId()).hermesSessionId(session).costMode(previous.costMode())
            .status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
        linkPurchaseQuestion(session);
        var fresh = prepareFinalPurchase();
        waitForPaymentAuthentication();
        assertThat(approveAndWait(fresh).status()).isEqualTo(ActionStatus.WAITING);
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("최종 승인 전에는 실행 줄이 없고 claim HTTP는 승인과 증거가 일치할 때만 한 번 허용한다")
    void finalPurchaseApprovesOneAttempt() throws Exception {
        var ready = prepareFinalPurchase();
        var card = ready.purchaseApproval();
        assertThat(card.defaultCardId()).isEqualTo(card.cards().getFirst().id());
        assertThat(card.pointChoices().getFirst().chargeKrw()).isEqualTo(15_900L);
        assertThat(JSON.writeValueAsString(card)).doesNotContain("ONLYINSERVER", "TAB2", "DOC1");
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        // 처음 한 번 계약을 읽는 시간은 일회 권한의 수명과 분리한다. 모든 응답은 실행이 끝난 뒤 대조한다.
        var replies = new java.util.ArrayList<HttpResponse<String>>();
        doAnswer(invocation -> {
            ConnectorApprovedExecution sent = invocation.getArgument(3);
            var evidence = JSON.readValue(sent.argsJson(), PurchasePaymentEvidence.class);
            assertThat(evidence.chargeKrw()).isEqualTo(15_900L);
            try (var http = HttpClient.newHttpClient()) {
                var oldClaim = new ConnectorExecutionClaimInput(sent.ticket(), "pay_order", sent.argsSha256(), Map.of());
                replies.add(claimOverHttp(http, oldClaim));
                var mismatch = new PurchasePaymentEvidence(evidence.tab(), evidence.document(), evidence.checkoutRef(), evidence.button(), evidence.product(),
                    evidence.options(), evidence.quantity(), evidence.currency(), 18_901, 3_001, 15_900, evidence.cardRef());
                replies.add(claimOverHttp(http, claimInput(sent, mismatch)));
                var correct = claimInput(sent, evidence);
                replies.add(claimOverHttp(http, correct));
                replies.add(claimOverHttp(http, correct));
            }
            return CallResult.success(JSON.readTree("{\"status\":\"AUTH_REQUIRED\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var action = approveAndWait(ready);
        for (var reply : replies) {
            InternalResponseContract.check(reply);
        }
        assertThat(replies).extracting(HttpResponse::statusCode).containsExactly(409, 409, 200, 409);
        assertThat(JSON.readTree(replies.get(2).body()).path("allowed").asBoolean()).isTrue();
        assertThat(offers.decidePurchase(user, ready.offerId(), approve(card)).actionId()).isEqualTo(action.publicId());
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(action.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(action.handoff().need()).isEqualTo(HandoffNeed.PAYMENT_AUTH);
    }


    @Test
    @DisplayName("최종 결제 승인을 쓰는 판매처라도 화면이 최종 승인 카드를 그린다고 알리지 않으면 최종 승인 카드와 결제 실행이 열리지 않는다")
    void keepsFinalPurchaseClosedWithoutApprovalScreen() throws Exception {
        useFinalPurchaseCatalog();
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();

        var chosen = offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2), false);
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(chosen.purchaseApproval()).isNull();
        assertThatThrownBy(() -> offers.decidePurchase(user, id, new PurchaseApprovalDecision(
            1, PurchaseApprovalDecision.Decision.APPROVE, PurchasePointsMode.ALL, UUID.randomUUID())))
                .isInstanceOf(ApiException.class);
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("금액이 달라지면 결제하지 않고 새 개정으로 다시 물으며 이전 카드의 승인을 거부한다")
    void refreshesApprovalWhenAmountChanges() throws Exception {
        var ready = prepareFinalPurchase();
        doAnswer(invocation -> CallResult.success(JSON.readTree("""
            {"status":"CHANGED","orderTotalKrw":18901,"chargeKrw":15901,"paymentOptionsTouched":true}
            """))).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var action = approveAndWait(ready);
        assertThat(action.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(action.errorCode()).isEqualTo("purchase_amount_changed");
        assertThat(action.resultText()).contains("PURCHASE_AMOUNT_CHANGED_AFTER_OPTIONS", "\"current_charge_krw\":15901");
        var revised = onlyCard();
        assertThat(revised.actionId()).isNull();
        assertThat(revised.purchaseApproval().revision()).isEqualTo(ready.purchaseApproval().revision() + 1);
        assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())))
            .isInstanceOf(ApiException.class);
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("금액 변경으로 다시 승인한 주문은 이전 시도의 실패 기록을 보존하고 완료된 구매 한 건으로 집계한다")
    void countsReapprovedPurchaseOnce() throws Exception {
        var ready = prepareFinalPurchase();
        doAnswer(invocation -> CallResult.success(JSON.readTree("""
            {"status":"CHANGED","orderTotalKrw":18901,"chargeKrw":15901}
            """))).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var first = approveAndWait(ready);
        var revised = onlyCard();
        assertThat(purchaseTasks.startedSince(now.minusSeconds(1), false))
            .filteredOn(task -> task.conversationId().equals(conversationId()))
            .singleElement().satisfies(task -> assertThat(task.actionId()).isNull());

        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("""
                {"status":"CONFIRMED","document":"DOC1","checkoutRef":"DRAFT1","orderRef":"ORDER1"}
                """));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        var confirmed = approveAndWait(revised);

        assertThat(first.productOfferId()).isNotNull().isEqualTo(confirmed.productOfferId());
        assertThat(actions.findByPublicId(first.publicId()).orElseThrow().errorCode()).isEqualTo("purchase_amount_changed");
        assertThat(purchaseTasks.startedSince(now.minusSeconds(1), false))
            .filteredOn(task -> task.conversationId().equals(conversationId()))
            .singleElement().satisfies(task -> {
                assertThat(task.actionId()).isEqualTo(confirmed.id());
                assertThat(task.status()).isEqualTo("PURCHASE_CONFIRMED");
            });
    }


    @Test
    @DisplayName("결제 권한을 소비한 뒤 실행 응답이 끊기면 결과 불명으로 남기고 재요청으로 다시 제출하지 않는다")
    void doesNotResubmitWhenResponseIsLost() throws Exception {
        var ready = prepareFinalPurchase();
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            throw new IllegalStateException("결제 실행 응답 유실");
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var action = approveAndWait(ready);
        assertUnknownPayment(action);
        assertThat(offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())).actionId()).isEqualTo(action.publicId());
        background.awaitIdle(Duration.ofSeconds(10));
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("최근 최종 결제의 결과가 불명일 때 같은 금액의 예전 수동 결제 맥락을 돌려주지 않는다")
    void doesNotReadEarlierHandoffAsCurrentPurchase() throws Exception {
        showCard(UUID.randomUUID().toString());
        var earlier = onlyCard();
        ((ObjectNode)checkout.get("summary")).put("itemAmountKrw", 19_000).put("expectedTotalKrw", 22_000);
        ((ObjectNode)checkout.get("executionArgs")).put("expectedTotalKrw", 22_000);
        doAnswer(invocation -> {
            ConnectorApprovedExecution sent = invocation.getArgument(3);
            claims.claim(new ConnectorExecutionClaimInput(sent.ticket(), "create_order", sent.argsSha256(), Map.of()));
            return CallResult.success(JSON.readTree("""
                {"status":"ORDER_SHEET_READY","finalAmountKrw":15900,"tab":"OLDTAB"}
                """));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        offers.choose(user, earlier.offerId(), new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, earlier.offerId());
        var manifest = withFinalPurchase(client.readCatalog().stream().filter(tool -> "tossinvest".equals(tool.id())).findFirst().orElseThrow());
        assertThat(paymentContexts.of(caller, manifest)).hasValueSatisfying(value -> assertThat(value.finalAmountKrw()).isEqualTo(15_900));

        var ready = prepareFinalPurchase();
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("{\"status\":\"UNKNOWN\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertUnknownPayment(approveAndWait(ready));
        assertThat(paymentContexts.of(caller, manifest)).isEmpty();
    }


    @Test
    @DisplayName("사용자가 같은 개정을 동시에 여러 번 승인해도 모두 같은 시도를 보고 실행은 한 번만 보낸다")
    void approvesOnlyOneConcurrentAttempt() throws Exception {
        var ready = prepareFinalPurchase();
        var start = new CountDownLatch(1);
        List<Future<OfferView>> results = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    await(start);
                    return offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
                }));
            }
            start.countDown();
            UUID actionId = results.getFirst().get(10, TimeUnit.SECONDS).actionId();
            assertThat(actionId).isNotNull();
            for (var result : results) {
                assertThat(result.get(10, TimeUnit.SECONDS).actionId()).isEqualTo(actionId);
            }
        }
        background.awaitIdle(Duration.ofSeconds(10));
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("카드가 없거나 서버가 발급하지 않은 카드인지, 개정과 요청 조합이 맞는지 승인 전에 확인한다")
    void rejectsInvalidApprovalChoices() throws Exception {
        var ready = prepareFinalPurchase();
        var card = ready.purchaseApproval();
        var mode = PurchasePointsMode.ALL;
        var approve = PurchaseApprovalDecision.Decision.APPROVE;
        var invalid = List.of(
            new PurchaseApprovalDecision(card.revision(), approve, mode, UUID.randomUUID()),
            new PurchaseApprovalDecision(card.revision(), approve, mode, null),
            new PurchaseApprovalDecision(card.revision() + 1, approve, mode, card.defaultCardId()),
            new PurchaseApprovalDecision(card.revision(), PurchaseApprovalDecision.Decision.STOP, mode, null));
        for (var decision : invalid) {
            assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), decision)).isInstanceOf(ApiException.class);
        }
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("준비 권한(30분)이 지난 구매 승인 카드는 승인과 그만두기를 모두 거절하고 결제 줄을 만들지 않는다")
    void rejectsDecisionOnExpiredApproval() throws Exception {
        var ready = prepareFinalPurchase();
        var card = ready.purchaseApproval();
        clock.set(now.plus(Duration.ofMinutes(31)));

        for (var decision : List.of(approve(card),
            new PurchaseApprovalDecision(card.revision(), PurchaseApprovalDecision.Decision.STOP, null, null))) {
            assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), decision))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        }
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("다른 사용자는 남의 구매 승인 카드를 승인하지 못하고 없는 카드와 같은 응답을 받는다")
    void rejectsDecisionFromOtherUser() throws Exception {
        var ready = prepareFinalPurchase();
        var other = new CurrentUser(otherUser(), "other@example.test", "다른 사람", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> offers.decidePurchase(other, ready.offerId(), approve(ready.purchaseApproval())))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_FOUND));
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("평가 전용 사용자가 판매처를 고르면 EVALUATION_SPEND_FORBIDDEN 이고 카드는 열린 채 사용자 메시지와 주문서 준비가 없다")
    void evaluationUserCannotChooseSeller() throws InterruptedException {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        int before = messages.findByConversationIdOrderByIdAsc(conversationId()).size();
        markEvaluation();

        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.EVALUATION_SPEND_FORBIDDEN);
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(onlyCard().status()).isEqualTo("OPEN");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId())).hasSize(before);
        assertThat(prepareCalls.get()).isZero();
    }


    @Test
    @DisplayName("평가 전용 사용자의 최종 결제 승인은 EVALUATION_SPEND_FORBIDDEN 이고 결제가 돌지 않으며, 「직접 결제할게요」 는 그대로 받는다")
    void evaluationUserCannotApproveFinalPurchaseButCanHandOver() throws Exception {
        var ready = prepareFinalPurchase();
        markEvaluation();

        assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.EVALUATION_SPEND_FORBIDDEN);
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(onlyCard().actionId()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        var decided = offers.decidePurchase(user, ready.offerId(),
            new PurchaseApprovalDecision(ready.purchaseApproval().revision(), PurchaseApprovalDecision.Decision.MANUAL, null, null));
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(actions.findByPublicId(decided.actionId()).orElseThrow().errorCode()).isEqualTo("purchase_manual");
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("사람이 브라우저를 쥔 채 평가 전용 사용자가 보낸 최종 결제 승인도 EVALUATION_SPEND_FORBIDDEN 이고, 그만두기는 그대로 받는다")
    void evaluationUserApprovalIsRefusedWhileHumanHoldsBrowser() throws Exception {
        var ready = prepareFinalPurchase();
        tx().executeWithoutResult(status -> {
            var browser = UserBrowser.create(user.id(), "eval-spend-" + user.id(), now);
            browser.beginStart(now);
            browser.markRunning("eval-spend-container", now);
            browsers.saveAndFlush(browser);
        });
        tx().executeWithoutResult(status -> assertThat(browsers.holdByHuman(user.id(), UserBrowserStatus.RUNNING, now)).isEqualTo(1));
        markEvaluation();

        assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.EVALUATION_SPEND_FORBIDDEN);
        background.awaitIdle(Duration.ofSeconds(10));
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        var stopped = offers.decidePurchase(user, ready.offerId(),
            new PurchaseApprovalDecision(ready.purchaseApproval().revision(), PurchaseApprovalDecision.Decision.STOP, null, null));
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(actions.findByPublicId(stopped.actionId()).orElseThrow().status()).isNotEqualTo(ActionStatus.EXECUTING);
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("「직접 결제할게요」 는 결제를 보내지 않고 준비한 주문서 탭으로 결제 넘기기를 연다")
    void manualDecisionOpensPaymentHandoff() throws Exception {
        var ready = prepareFinalPurchase();

        var decided = offers.decidePurchase(user, ready.offerId(),
            new PurchaseApprovalDecision(ready.purchaseApproval().revision(), PurchaseApprovalDecision.Decision.MANUAL, null, null));
        background.awaitIdle(Duration.ofSeconds(10));

        var action = actions.findByPublicId(decided.actionId()).orElseThrow();
        assertThat(action.errorCode()).isEqualTo("purchase_manual");
        assertThat(action.handoff().need()).isEqualTo(HandoffNeed.PAYMENT);
        assertThat(action.handoff().tab()).as("준비한 주문서 탭을 넘긴다").isEqualTo("TAB2");
        assertThat(action.handoff().closedAt()).isNull();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("인증 화면을 닫으면 같은 주문인지 읽기만 하고 그 주문을 확인했을 때만 완료로 저장한다")
    void readsReceiptWithoutSubmittingAfterAuthentication(boolean sameOrder) throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(waiting.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(waiting.handoff().need()).isEqualTo(HandoffNeed.PAYMENT_AUTH);
        doAnswer(invocation -> {
            var request = JSON.readTree((String)invocation.getArgument(3));
            assertThat(request.path("stage").stringValue()).isEqualTo("CONFIRM");
            assertThat(request.path("tab").stringValue()).isEqualTo("TAB2");
            assertThat(request.path("document").stringValue()).isEqualTo("DOC1");
            assertThat(request.path("checkoutRef").stringValue()).isEqualTo("DRAFT1");
            assertThat(request.path("product").stringValue()).as("결제 내역에서 찾을 상품 번호").isNotBlank();
            assertThat(request.path("chargeKrw").isIntegralNumber()).as("결제 내역에서 맞출 청구액").isTrue();
            assertThat(request.path("sinceMs").longValue()).as("결제 권한을 쓴 시각 뒤의 주문만 본다").isPositive();
            return CallResult.success(JSON.createObjectNode().put("status", "CONFIRMED").put("document", "DOC1")
                .put("checkoutRef", sameOrder ? "DRAFT1" : "OTHERDRAFT").put("orderRef", "ORDER1"));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        scheduler.capture();
        try {
            assertThat(handoffButtons.close(user, conversationId(), waiting.publicId(), sameOrder ? HandoffCloseOutcome.DONE : HandoffCloseOutcome.STOP))
                .isEqualTo(HandoffCloseResult.RESUMED);
            scheduler.drain().forEach(Runnable::run);
            var settled = actions.findByPublicId(waiting.publicId()).orElseThrow();
            if (sameOrder) {
                assertThat(settled.status()).isEqualTo(ActionStatus.SUCCEEDED);
                assertThat(purchaseTasks.startedSince(now.minusSeconds(1), false)).anySatisfy(task -> {
                    assertThat(task.actionId()).isEqualTo(settled.id());
                    assertThat(task.status()).isEqualTo("PURCHASE_CONFIRMED");
                });
            } else {
                assertUnknownPayment(settled);
            }
        } finally {
            scheduler.reset();
        }
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("돌려받은 탭이 승인한 주문의 완료 화면이면 결제 내역을 읽지 않고 완료로 저장하며 다시 결제하지 않는다")
    void confirmsFromReturnedScreenWithoutHistory() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        doReturn(true).when(screens).completed(any(), any(), any(), any());
        doAnswer(invocation -> {
            throw new AssertionError("화면에서 완료를 확인했으면 결제 내역을 읽지 않는다");
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        scheduler.capture();
        try {
            assertThat(handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE))
                .isEqualTo(HandoffCloseResult.RESUMED);
            scheduler.drain().forEach(Runnable::run);
            var settled = actions.findByPublicId(waiting.publicId()).orElseThrow();
            assertThat(settled.status()).isEqualTo(ActionStatus.SUCCEEDED);
            assertThat(settled.handoff().need()).as("탭 확인을 새로 열지 않는다").isEqualTo(HandoffNeed.PAYMENT_AUTH);
            assertThat(purchaseTasks.startedSince(now.minusSeconds(1), false)).anySatisfy(task -> {
                assertThat(task.actionId()).isEqualTo(settled.id());
                assertThat(task.status()).isEqualTo("PURCHASE_CONFIRMED");
            });
        } finally {
            scheduler.reset();
        }
        verify(screens).completed(any(), any(), any(), any());
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("돌려받은 탭이 완료 화면이 아니고 결제 내역에서도 주문을 못 찾으면 실패가 아니라 결과 모름이고 다시 결제하지 않는다")
    void keepsUnknownWhenScreenAndHistoryMiss() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        doReturn(false).when(screens).completed(any(), any(), any(), any());
        var historyReads = new AtomicInteger();
        doAnswer(invocation -> {
            historyReads.incrementAndGet();
            return CallResult.success(JSON.createObjectNode().put("status", "UNKNOWN"));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        scheduler.capture();
        try {
            handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
            scheduler.drain().forEach(Runnable::run);
            var settled = actions.findByPublicId(waiting.publicId()).orElseThrow();
            assertUnknownPayment(settled);
            assertThat(settled.errorCode()).as("결과 모름은 실패 코드를 남기지 않는다").isNull();
        } finally {
            scheduler.reset();
        }
        assertThat(historyReads).as("결제 내역은 한 번만 읽는다").hasValue(1);
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("결제 인증 대기가 만료되면 같은 결제를 다시 보내지 않고 결과 확인을 안내한다")
    void endsExpiredAuthenticationAsUnknown() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(waiting.status()).isEqualTo(ActionStatus.WAITING);

        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(31)))).isPositive();

        assertUnknownPayment(actions.findByPublicId(waiting.publicId()).orElseThrow());
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("권한을 소비한 실행이 끝나기 전에 서버가 재시작하면 결과 불명으로 정리하고 늦은 응답에 덮어쓰지 않는다")
    void settlesInterruptedPaymentWithoutResubmitting() throws Exception {
        var ready = prepareFinalPurchase();
        var claimed = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            claimed.countDown();
            await(finish);
            return CallResult.success(JSON.readTree("""
                {"status":"CONFIRMED","document":"DOC1","checkoutRef":"DRAFT1","orderRef":"ORDER1"}
                """));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var sent = offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        try {
            await(claimed);
            assertThat(approvalCards.markInterrupted(now)).isPositive();
            assertUnknownPayment(actions.findByPublicId(sent.actionId()).orElseThrow());
        } finally {
            finish.countDown();
        }
        background.awaitIdle(Duration.ofSeconds(10));
        assertUnknownPayment(actions.findByPublicId(sent.actionId()).orElseThrow());
        assertThat(offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval())).actionId()).isEqualTo(sent.actionId());
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    private OfferView prepareFinalPurchase() throws Exception {
        useFinalPurchaseCatalog();
        showCard(UUID.randomUUID().toString());
        UUID id = offers.list(user, conversationId()).getLast().offerId();
        var chosen = offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2), true);
        background.awaitIdle(Duration.ofSeconds(10));
        assertThat(chosen.actionId()).isNull();
        var caller = owners.resolve(profile, session, session);
        long message = messages.findByConversationIdOrderByIdAsc(conversationId()).reversed().stream()
            .filter(row -> row.role() == MessageRole.USER).findFirst().orElseThrow().id();
        // 대역이 같은 실행 줄을 재사용하므로 새 판매처 선택 질문으로 바꾼다.
        jdbc.update("update agent_execution set question_message_id = null where id = ?", caller.treeRootId());
        questions.link(caller.treeRootId(), message);
        doAnswer(invocation -> {
            JsonNode asked = JSON.readTree((String)invocation.getArgument(3));
            if (!asked.has("stage")) {
                return offerAnswer.get();
            }
            return CallResult.success("START".equals(asked.path("stage").stringValue())
                ? JSON.readTree("{\"status\":\"NAVIGATE\",\"tab\":\"TAB1\",\"document\":\"PRODUCTDOC\"}")
                : JSON.readTree("""
                    {"status":"READY","tab":"TAB2","document":"DOC1","checkoutRef":"DRAFT1","button":"BUTTON1","product":"1234567",
                     "title":"두유","options":["빨강"],"quantity":2,"currency":"KRW","orderTotalKrw":18900,
                     "usablePointsKrw":3000,"allAvailable":true,"noneAvailable":true,"requiresConsent":false,
                     "cards":[{"ref":"ONLYINSERVER","label":"카드 ••12"}],"lastCardRef":"ONLYINSERVER"}
                    """));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());

        resumes.resume(user, caller, null, false, id);
        resumes.resume(user, caller, null, false, id);
        var ready = offers.list(user, conversationId()).getLast();
        assertThat(ready.purchaseApproval()).isNotNull();
        return ready;
    }


    private void useFinalPurchaseCatalog() {
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::withFinalPurchase).toList()).when(hermes).readCatalog();
    }


    private static PurchaseApprovalDecision approve(PurchaseApprovalView card) {
        return new PurchaseApprovalDecision(card.revision(), PurchaseApprovalDecision.Decision.APPROVE,
            PurchasePointsMode.ALL, card.defaultCardId());
    }


    private ConnectorAction approveAndWait(OfferView ready) throws InterruptedException {
        var approved = offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        background.awaitIdle(Duration.ofSeconds(10));
        return actions.findByPublicId(approved.actionId()).orElseThrow();
    }


    private void consumePayment(ConnectorApprovedExecution sent) {
        var evidence = JSON.readValue(sent.argsJson(), PurchasePaymentEvidence.class);
        assertThat(claims.claim(claimInput(sent, evidence)).allowed()).isTrue();
    }


    private void waitForPaymentAuthentication() {
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("{\"status\":\"AUTH_REQUIRED\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    private static ConnectorExecutionClaimInput claimInput(ConnectorApprovedExecution sent, PurchasePaymentEvidence evidence) {
        return new ConnectorExecutionClaimInput(sent.ticket(), "pay_order", sent.argsSha256(), Map.of(), evidence);
    }


    private HttpResponse<String> claimOverHttp(HttpClient http, ConnectorExecutionClaimInput input) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + springPort + "/internal/connector-executions/claim"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input)))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }


    private static void assertUnknownPayment(ConnectorAction action) {
        assertThat(action.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(action.handoff().need()).isEqualTo(HandoffNeed.TAB_CHECK);
    }


    /** 대역 토스의 보호 해시는 연결 상태와 맞도록 그대로 쓰고 최종 승인 도구를 추가한다. */
    static ConnectorManifest withFinalPurchase(ConnectorManifest original) {
        var manifest = offered(original);
        var tools = new ArrayList<>(manifest.tools());
        tools.add(new ConnectorTool("read_purchase", "READ", "none", "주문서 읽기", false, List.of(),
            "", Map.of(), "", false, false, true, false, false, true));
        tools.add(new ConnectorTool("pay_order", "PURCHASE", "always", "결제", false, List.of(),
            "", Map.of(), "", false, false, true, false, false, true));
        var guard = (ObjectNode)manifest.executionGuard();
        guard.put("purchase_prepare_tool", "read_purchase");
        ((ObjectNode)guard.get("operations")).put("pay_order", "CREATE");
        ((ObjectNode)guard.get("kinds")).put("pay_order", "PAYMENT");
        var navigation = guard.putObject("navigation");
        navigation.putArray("checkout_pages").add("https://shop.example.test/checkout/");
        navigation.putArray("avoid_labels");
        return new ConnectorManifest(manifest.id(), manifest.title(), manifest.description(), manifest.fields(), manifest.verifyTool(),
            manifest.mcpServer(), manifest.schema(), tools, manifest.skills(), manifest.appearance(), manifest.singleBinding(),
            manifest.ownerBrowser(), manifest.ownerBrowserLoginUrl(), guard, manifest.executionGuardManifestSha256(),
            manifest.snapshot(), manifest.unknownErrors(), manifest.defaultToolPolicy(), manifest.eventWatch());
    }


    static ConnectorManifest offered(ConnectorManifest manifest) {
        var tools = manifest.tools().stream().map(tool -> switch (tool.name()) {
            case "create_order" -> new ConnectorTool(tool.name(), "PURCHASE", "always", tool.title(), tool.grant(), List.of(),
                tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(), tool.attendedOnly());
            case "prepare_trade" -> new ConnectorTool(tool.name(), "READ", "none", tool.title(), tool.grant(), List.of(),
                tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(), true, false, false, true);
            case OFFER_TOOL -> new ConnectorTool(tool.name(), "READ", "none", tool.title(), tool.grant(), tool.identifiers(),
                tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(), true);
            default -> tool;
        })
            .toList();
        ObjectNode guard = JSON.createObjectNode().put("protocol", "approval-claim-v2").put("prepare_tool", "prepare_trade")
            .put("offer_tool", OFFER_TOOL);
        guard.putArray("scope_fields");
        guard.putObject("operations").put("create_order", "CREATE");
        guard.putObject("kinds").put("create_order", "CHECKOUT");
        return new ConnectorManifest(manifest.id(), manifest.title(), manifest.description(), manifest.fields(), manifest.verifyTool(),
            manifest.mcpServer(), manifest.schema(), tools, manifest.skills(), manifest.appearance(), manifest.singleBinding(),
            manifest.ownerBrowser(), manifest.ownerBrowserLoginUrl(), guard, manifest.executionGuardManifestSha256(),
            manifest.snapshot(), manifest.unknownErrors(), manifest.defaultToolPolicy(), manifest.eventWatch());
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
