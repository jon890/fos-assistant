package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.OfferView;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
    JsonNode checkout;
    ObjectNode offer;
    /** 카드 도구 대역이 돌려줄 값이다. */
    Supplier<CallResult> offerAnswer;
    final AtomicInteger offerCalls = new AtomicInteger();
    final AtomicInteger prepareCalls = new AtomicInteger();
    volatile String preparedArgs;
    volatile boolean prepareFails;
    /** 준비 대역이 응답하기 전에 한 번 할 일이다. HTTP 를 기다리는 동안 다른 고르기가 카드를 바꾼 상태를 만든다. */
    volatile Runnable duringPrepare;


    @BeforeEach
    void offerCatalog() throws Exception {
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
        prepareFails = false;
        doAnswer(invocation -> client.readCatalog().stream().map(ProductOffersTest::offered).toList()).when(hermes).readCatalog();
        doAnswer(invocation -> {
            offerCalls.incrementAndGet();
            return offerAnswer.get();
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        doAnswer(invocation -> {
            prepareCalls.incrementAndGet();
            preparedArgs = invocation.getArgument(3);
            Runnable hook = duringPrepare;
            duringPrepare = null;
            if (hook != null) {
                hook.run();
            }
            if (prepareFails) {
                return CallResult.failure(ConnectorCallError.UNAVAILABLE);
            }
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
    @DisplayName("판매처 단추는 서버가 다시 계산한 합계를 적고 그 판매처의 주문서 승인 카드를 열며 같은 카드는 다시 고를 수 없다")
    void choosesOnceAndOpensCheckoutCard() {
        showCard(UUID.randomUUID().toString());
        var card = onlyCard();
        var chosen = offers.choose(user, card.offerId(), new OfferChoice(0, Map.of("색상", "빨강", "맛", "담백"), 2));

        assertThat(chosen.status()).isEqualTo("CHOSEN");
        assertThat(chosen.choice().get("total_krw").longValue()).isEqualTo(23000);
        assertThat(chosen.choice().get("options").get(0).stringValue()).isEqualTo("빨강");
        assertThat(chosen.actionId()).isNotNull();
        var action = actions.findByPublicId(chosen.actionId()).orElseThrow();
        assertThat(action.status()).isEqualTo(ActionStatus.PENDING);
        assertThat(action.risk()).isEqualTo(ToolRisk.PURCHASE);
        assertThat(JSON.readTree(preparedArgs)).isEqualTo(JSON.readTree("{\"url\":\"" + SELLER_URL
            + "\",\"quantity\":2,\"options\":[\"빨강\"]}"));

        assertThatThrownBy(() -> offers.choose(user, card.offerId(), new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThatThrownBy(() -> offers.cancel(user, card.offerId()))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN);
        assertThat(prepareCalls.get()).isEqualTo(1);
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
    @DisplayName("주문서 준비가 승인 카드를 열지 못하면 카드를 다시 열어 다시 고를 수 있다")
    void reopensWhenCheckoutFails() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        prepareFails = true;
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_PREPARE_FAILED);
        assertThat(onlyCard().status()).isEqualTo("OPEN");
        assertThat(onlyCard().choice()).isNull();
        prepareFails = false;
        assertThat(offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)).status()).isEqualTo("CHOSEN");
    }


    @Test
    @DisplayName("고른 뒤 승인 카드를 적기 전에 끊긴 카드는 다시 고르면 적어 둔 값으로 같은 승인 줄을 열고, 이미 열린 줄이 있으면 그 줄을 받는다")
    void resumesCardInterruptedBeforeCheckoutWasRecorded() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        var chosen = offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        // 승인 줄은 열렸는데 카드에 적는 트랜잭션이 실패한 상태를 만든다.
        jdbc.update("update product_offer set action_id = null where public_id = ?", (Object)uuidBytes(id));
        assertThat(onlyCard().status()).isEqualTo("CHOSEN");

        var resumed = offers.choose(user, id, new OfferChoice(0, Map.of("색상", "파랑"), 1));
        assertThat(resumed.actionId()).isEqualTo(chosen.actionId());
        assertThat(resumed.choice()).isEqualTo(chosen.choice());
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and status is not null", Long.class,
            user.id())).isEqualTo(1L);

        // 승인 줄을 열기 전에 끊겼으면 다시 고르기가 적어 둔 값으로 새로 연다. 준비가 실패하면 카드를 되돌린다.
        jdbc.update("delete from connector_action where user_id = ?", user.id());
        jdbc.update("update product_offer set action_id = null where public_id = ?", (Object)uuidBytes(id));
        prepareFails = true;
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_PREPARE_FAILED);
        assertThat(onlyCard().status()).isEqualTo("OPEN");
    }


    @Test
    @DisplayName("준비를 기다리는 동안 다른 고르기 시도가 카드를 차지하면 늦게 끝난 시도는 카드를 되돌리거나 확정하지 않는다")
    void staleAttemptLeavesNewerChoiceAlone() {
        showCard(UUID.randomUUID().toString());
        UUID id = onlyCard().offerId();
        String newer = "{\"seller\":0,\"store\":\"가게A\",\"url\":\"" + SELLER_URL
            + "\",\"quantity\":2,\"total_krw\":23000,\"attempt\":\"newer\",\"options\":[\"빨강\"]}";
        duringPrepare = () -> jdbc.update("update product_offer set choice = ? where public_id = ?", newer, uuidBytes(id));
        prepareFails = true;
        assertThatThrownBy(() -> offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2)))
            .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.PRODUCT_OFFER_PREPARE_FAILED);
        assertThat(onlyCard().status()).as("새 시도의 선택을 지우지 않는다").isEqualTo("CHOSEN");
        assertThat(onlyCard().choice().get("attempt").stringValue()).isEqualTo("newer");

        // 새 시도가 이어 열면 그 시도의 값으로 승인 줄을 연다. 앞 시도의 늦은 성공은 카드를 바꾸지 않는다.
        prepareFails = false;
        String stale = "{\"seller\":0,\"store\":\"가게A\",\"url\":\"" + SELLER_URL
            + "\",\"quantity\":2,\"total_krw\":23000,\"attempt\":\"stale\",\"options\":[\"빨강\"]}";
        duringPrepare = () -> jdbc.update("update product_offer set choice = ? where public_id = ?", stale, uuidBytes(id));
        offers.choose(user, id, new OfferChoice(0, Map.of("색상", "빨강"), 2));
        assertThat(onlyCard().actionId()).as("시도가 바뀐 뒤 늦게 연 승인 줄은 카드에 적지 않는다").isNull();
        assertThat(onlyCard().choice().get("attempt").stringValue()).isEqualTo("stale");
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


    private static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    /** 대역 토스의 선언을 주문서 준비와 카드 도구가 있는 선언으로 바꾼다. 보호 해시는 연결 상태와 맞도록 그대로 둔다. */
    private static ConnectorManifest offered(ConnectorManifest manifest) {
        var tools = manifest.tools().stream().map(tool -> switch (tool.name()) {
            case "create_order" -> new ConnectorTool(tool.name(), "PURCHASE", "always", tool.title(), tool.grant(), List.of(),
                tool.description(), tool.argLabels(), tool.summary(), tool.outbound(), tool.conversationGrant(), tool.attendedOnly());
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
