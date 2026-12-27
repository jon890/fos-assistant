package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.time.Instant;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.testsupport.LockWaitQuery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionClaims;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionClaimInput;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.CapturingTaskScheduler;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 상품 고르기 카드와 최종 결제 승인을 공개 진입점으로 보는 테스트가 함께 쓰는 준비와 도우미다. 대역 토스 플러그인의 연결 상태는 그대로 쓰고, 카탈로그는
 * 실행 도구를 주문서 준비로, 읽기 도구 하나를 카드 도구로 바꾼 선언으로 읽는다.
 */
abstract class ProductOfferTestBase extends FinancialConnectorTestBase {
    /** claim HTTP 요청에 함께 쓰는 클라이언트다. */
    static final HttpClient CLAIM_HTTP = HttpClient.newHttpClient();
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
    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;
    JsonNode checkout;
    ObjectNode offer;
    /** 카드 도구 대역이 돌려줄 값이다. */
    Supplier<CallResult> offerAnswer;
    final AtomicInteger offerCalls = new AtomicInteger();
    final AtomicInteger prepareCalls = new AtomicInteger();
    volatile String preparedArgs;


    /** 결제 내역 판정 모델이 이 판정을 답하게 한다. 판단 실행 대역은 테스트마다 되돌아간다. */
    void judgeOrdersAs(String verdict) {
        judgeRuns.answer(orderVerdict(verdict));
    }


    /** 있음이면 첫 줄을 첫 승인 주문으로 고른 답이다. */
    static String orderVerdict(String verdict) {
        Integer matched = "FOUND".equals(verdict) ? 1 : null;
        return "{\"verdict\": \"" + verdict + "\", \"matchedLine\": " + matched + ", \"matchedOrder\": " + matched + ", \"reason\": \"테스트 판정\"}";
    }


    @BeforeEach
    void offerCatalog() throws Exception {
        linkPurchaseQuestion(session, false);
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
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOfferTestBase::offered).toList()).when(hermes).readCatalog();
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


    /** 그 사용자의 브라우저가 1분 전부터 켜져 있다. 그 뒤에 넘긴 카드는 지금 화면의 카드다. */
    void browserRunning() {
        Instant started = clock.instant().minusSeconds(60);
        var browser = UserBrowser.create(user.id(), UserBrowserService.profileKey(user.id()), started);
        browser.beginStart(started);
        browser.markRunning("container-" + user.id(), started);
        browsers.saveAndFlush(browser);
    }


    @AfterEach
    void forgetOffers() {
        if (user != null) {
            jdbc.update("delete from product_offer where user_id = ?", user.id());
            jdbc.update("delete from user_browser where user_id = ?", user.id());
        }
        resetCache();
    }


    /** 대화 줄을 잡은 채 기다리게 하고, 대기가 보이면 카드를 접고 커밋한다. 잠금 전 상태를 쓰면 고르기나 취소가 성공한다. */
    ApiException foldWhileWaiting(UUID offerId, Supplier<ApiException> attempt) throws Exception {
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
    Future<?> holdConversation(ExecutorService pool, AtomicReference<Long> holdingSession, CountDownLatch release) throws Exception {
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


    void assertConversationLockWait(boolean mysql, Long holdingSession, int waiters, List<? extends Future<?>> pending)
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
            observed = LockWaitQuery.count(jdbc, sql, holdingSession);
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


    boolean mysql() {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>)connection -> "MySQL".equals(connection.getMetaData().getDatabaseProductName())));
    }


    Long sessionId(boolean mysql) {
        return jdbc.queryForObject(mysql ? "select connection_id()" : "select session_id()", Long.class);
    }


    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("lock wait timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    ConnectorPolicyAnswer showCard(String toolCallId) {
        return publicPolicy.decide(profile, session, session, toolCallId, OFFER_HERMES_TOOL, OFFER_TOOL,
            "{\"v\":1,\"title\":\"두유\",\"sellers\":[\"" + SELLER_URL + "\"]}");
    }


    /** 같은 사용자의 다른 일이 결제를 사이트에 제출하는 중인 승인 줄을 만든다. */
    Long otherPurchaseSubmitting() {
        var origin = owners.resolve(profile, session, session);
        var other = actions.save(ConnectorAction.decided(user.id(), "other-shop", origin.agentId(), origin, "mcp__other-shop__pay_order", "pay_order",
            new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null, ToolRisk.PURCHASE, ToolApproval.ALWAYS), false, UUID.randomUUID().toString(),
            "a".repeat(64), Instant.now()));
        jdbc.update("update connector_action set status = 'EXECUTING', product_offer_id = (select min(id) from product_offer where user_id = ?) where id = ?",
            user.id(), other.id());
        return other.id();
    }


    /** 다른 일의 제출이 끝났다. */
    void otherPurchaseEnded(Long other) {
        jdbc.update("update connector_action set status = 'FAILED' where id = ?", other);
    }


    /** 차례를 기다리는 예약을 한 번 돌리고, 그 예약이 요청 밖에 넘긴 일까지 끝낸다. */
    void lookForSubmissionTurn() throws InterruptedException {
        var looks = scheduler.drain();
        assertThat(looks).as("다른 구매를 기다리는 예약이 있다").isNotEmpty();
        looks.forEach(Runnable::run);
        background.awaitIdle(Duration.ofSeconds(20));
    }


    OfferView onlyCard() {
        var cards = offers.list(user, conversationId());
        assertThat(cards).hasSize(1);
        return cards.getFirst();
    }


    Long conversationId() {
        return jdbc.queryForObject("select conversation_id from agent_execution where hermes_session_id = ?", Long.class, session);
    }


    String storedStatus(UUID id) {
        return jdbc.queryForObject("select status from product_offer where public_id = ?", String.class, uuidBytes(id));
    }


    static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    OfferView prepareFinalPurchase() throws Exception {
        UUID id = chooseFinalPurchase("{\"status\":\"NAVIGATE\",\"tab\":\"TAB1\",\"document\":\"PRODUCTDOC\"}");
        var caller = owners.resolve(profile, session, session);
        resumes.resume(user, caller, null, false, id);
        resumes.resume(user, caller, null, false, id);
        var ready = offers.list(user, conversationId()).getLast();
        assertThat(ready.purchaseApproval()).isNotNull();
        return ready;
    }


    /**
     * 카드에서 판매처를 고르고, 주문서 준비 대역이 답할 것을 정한다.
     *
     * @param started 상품 탭을 처음 여는 단계의 답
     */
    UUID chooseFinalPurchase(String started) throws Exception {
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
                ? JSON.readTree(started)
                : JSON.readTree("""
                    {"status":"READY","tab":"TAB2","document":"DOC1","checkoutRef":"DRAFT1","button":"BUTTON1","product":"1234567",
                     "title":"두유","options":["빨강"],"quantity":2,"currency":"KRW","orderTotalKrw":18900,
                     "usablePointsKrw":3000,"allAvailable":true,"noneAvailable":true,"requiresConsent":false,
                     "cards":[{"ref":"ONLYINSERVER","label":"카드 ••12"}],"lastCardRef":"ONLYINSERVER"}
                    """));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        return id;
    }


    void useFinalPurchaseCatalog() {
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOfferTestBase::withFinalPurchase).toList()).when(hermes).readCatalog();
    }


    static PurchaseApprovalDecision approve(PurchaseApprovalView card) {
        return new PurchaseApprovalDecision(card.revision(), PurchaseApprovalDecision.Decision.APPROVE,
            PurchasePointsMode.ALL, card.defaultCardId());
    }


    ConnectorAction approveAndWait(OfferView ready) throws InterruptedException {
        var approved = offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        // 끝나면 바로 돌아온다. 여러 검사가 함께 도는 컴퓨터에서 느려졌다고 실패하지 않게 상한만 넉넉히 둔다
        background.awaitIdle(Duration.ofSeconds(60));
        return actions.findByPublicId(approved.actionId()).orElseThrow();
    }


    void consumePayment(ConnectorApprovedExecution sent) {
        var evidence = JSON.readValue(sent.argsJson(), PurchasePaymentEvidence.class);
        assertThat(claims.claim(claimInput(sent, evidence)).allowed()).isTrue();
    }


    void waitForPaymentAuthentication() {
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("{\"status\":\"AUTH_REQUIRED\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    static ConnectorExecutionClaimInput claimInput(ConnectorApprovedExecution sent, PurchasePaymentEvidence evidence) {
        return new ConnectorExecutionClaimInput(sent.ticket(), "pay_order", sent.argsSha256(), Map.of(), evidence);
    }


    HttpResponse<String> claimOverHttp(ConnectorExecutionClaimInput input) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + springPort + "/internal/connector-executions/claim"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input)))
            .build();
        // 요청마다 HttpClient 를 만들고 닫으면 가상 스레드에서 close() 가 수 초씩 걸려 백그라운드 대기 상한을 넘긴다. 하나를 함께 쓴다
        return CLAIM_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }


    static void assertUnknownPayment(ConnectorAction action) {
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


    void resetCache() {
        try {
            var field = cache.getClass().getDeclaredField("readAt");
            field.setAccessible(true);
            field.set(cache, null);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
