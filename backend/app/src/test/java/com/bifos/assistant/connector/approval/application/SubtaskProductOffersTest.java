package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.OfferView;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.port.SubtaskWaits;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
    ConnectorPolicyService publicPolicy;
    @Autowired
    ProductOffers offers;
    @Autowired
    ConnectorCatalogCache cache;
    @Autowired
    SubtaskWaits waits;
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
    ObjectNode offer;
    final AtomicInteger offerCalls = new AtomicInteger();
    Long subtaskId;


    @BeforeEach
    void offerCatalog() throws Exception {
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
            return CallResult.success(offer);
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        resetCache();
        subtaskId = inSubtask("PAUSED");
    }


    @AfterEach
    void forget() {
        if (user != null) {
            jdbc.update("delete from product_offer where user_id = ?", user.id());
            jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
        }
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
        // 최종 결제 승인이 꺼진 동안 사람이 고른 카드다. 카드 번호 없는 이어 가기가 그 옛 고르기로 주문서 채우기 승인 줄을 열지 않는다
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


    private long messageCount() {
        return jdbc.queryForObject("select count(*) from chat_message where conversation_id = ?", Long.class, conversationId());
    }


    private String storedStatus(UUID id) {
        return jdbc.queryForObject("select status from product_offer where public_id = ?", String.class,
            ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array());
    }


    private void showCard(String toolCallId) {
        publicPolicy.decide(profile, session, session, toolCallId, ProductOffersTest.OFFER_HERMES_TOOL, ProductOffersTest.OFFER_TOOL,
            "{\"v\":1,\"title\":\"두유\",\"sellers\":[\"" + ProductOffersTest.SELLER_URL + "\"]}");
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
        return id;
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
