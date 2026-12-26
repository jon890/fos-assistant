package com.bifos.assistant.connector.approval.application;

import static org.mockito.Mockito.doReturn;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.application.BrowserTabControl;
import org.springframework.beans.factory.annotation.Autowired;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import static org.mockito.Mockito.times;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.shared.contract.common.PurchaseApprovalStatus;
import com.bifos.assistant.browser.domain.UserBrowser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionClaimInput;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalDecision;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.common.OfferView;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.MysqlCase;
import java.net.http.HttpResponse;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/**
 * 상품 고르기 카드(docs/features/connectors/purchase-flow/spec.md 의 REQ3, REQ6)를 공개 진입점(정책 판정과 카드 서비스)으로 본다.
 *
 * <p>대역 토스 플러그인의 연결 상태는 그대로 쓰고, 카탈로그는 실행 도구를 주문서 준비로, 읽기 도구 하나를 카드 도구로 바꾼 선언으로 읽는다.
 * 카드 원문은 공유 사례 표의 첫 줄이고, 주문서 준비 응답은 주문서 사례 표의 첫 줄이다.
 */
class ProductOffersTest extends ProductOfferTestBase {

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    BrowserTabControl tabControl;

    @Autowired
    BrowserQueuedApprovals queued;

    @Autowired
    BrowserOwnership browserOwners;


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
        linkPurchaseQuestion(session, false);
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
        var replies = new ArrayList<HttpResponse<String>>();
        doAnswer(invocation -> {
            ConnectorApprovedExecution sent = invocation.getArgument(3);
            var evidence = JSON.readValue(sent.argsJson(), PurchasePaymentEvidence.class);
            assertThat(evidence.chargeKrw()).isEqualTo(15_900L);
            var oldClaim = new ConnectorExecutionClaimInput(sent.ticket(), "pay_order", sent.argsSha256(), Map.of());
            replies.add(claimOverHttp(oldClaim));
            var mismatch = new PurchasePaymentEvidence(evidence.tab(), evidence.document(), evidence.checkoutRef(), evidence.button(), evidence.product(),
                evidence.options(), evidence.quantity(), evidence.currency(), 18_901, 3_001, 15_900, evidence.cardRef());
            replies.add(claimOverHttp(claimInput(sent, mismatch)));
            var correct = claimInput(sent, evidence);
            replies.add(claimOverHttp(correct));
            replies.add(claimOverHttp(correct));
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
                assertThat(task.status()).isEqualTo(PurchaseTaskStatus.PURCHASE_CONFIRMED);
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
    @DisplayName("다른 구매가 제출 중일 때 승인하면 카드가 기다리는 상태로 바뀌고, 그 제출이 끝나면 사람이 다시 누르지 않아도 한 번 결제한다")
    void paysAfterOtherSubmissionEnds() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        Long other = otherPurchaseSubmitting();
        scheduler.capture();

        var waiting = offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        assertThat(waiting.actionId()).as("기다리는 동안에는 승인도 적지 않는다").isNull();
        assertThat(waiting.purchaseApproval().status()).isEqualTo(PurchaseApprovalStatus.WAITING);
        lookForSubmissionTurn();
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        otherPurchaseEnded(other);
        lookForSubmissionTurn();
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(onlyCard().actionId()).isNotNull();
        assertThat(onlyCard().purchaseApproval().status()).isNotEqualTo(PurchaseApprovalStatus.WAITING);
    }


    @Test
    @DisplayName("기다리는 카드에서 같은 승인을 다시 보내면 기다리는 카드를 그대로 주고, 다른 조건의 승인과 직접 결제는 거절하며, 처음 승인한 조건으로만 결제한다")
    void refusesOtherApprovalWhileWaiting() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        Long other = otherPurchaseSubmitting();
        scheduler.capture();
        var first = approve(ready.purchaseApproval());
        offers.decidePurchase(user, ready.offerId(), first);

        assertThat(offers.decidePurchase(user, ready.offerId(), first).purchaseApproval().status()).isEqualTo(PurchaseApprovalStatus.WAITING);
        var changed = new PurchaseApprovalDecision(first.revision(), first.decision(), first.pointsMode(), UUID.randomUUID());
        var manual = new PurchaseApprovalDecision(first.revision(), PurchaseApprovalDecision.Decision.MANUAL, null, null);
        for (var refused : List.of(changed, manual)) {
            assertThatThrownBy(() -> offers.decidePurchase(user, ready.offerId(), refused)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        }

        otherPurchaseEnded(other);
        lookForSubmissionTurn();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("다른 구매를 기다리는 카드에서 그만두기를 누르면, 앞선 제출이 끝나도 결제하지 않는다")
    void stopWhileWaitingNeverPays() throws Exception {
        var ready = prepareFinalPurchase();
        Long other = otherPurchaseSubmitting();
        scheduler.capture();
        offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));

        offers.decidePurchase(user, ready.offerId(),
            new PurchaseApprovalDecision(ready.purchaseApproval().revision(), PurchaseApprovalDecision.Decision.STOP, null, null));
        otherPurchaseEnded(other);
        lookForSubmissionTurn();

        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(onlyCard().purchaseApproval().status()).isEqualTo(PurchaseApprovalStatus.FINISHED);
    }


    @Test
    @DisplayName("기다린 승인의 차례가 났는데 같은 카드의 앞일이 아직 브라우저를 쥐고 있으면, 기다림을 잃지 않고 앞일이 끝난 뒤 한 번 결제한다")
    void retriesWhenSameCardIsStillRunning() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        Long other = otherPurchaseSubmitting();
        scheduler.capture();
        offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        String key = BrowserTurnKeys.offer(ready.offerId());
        var release = new CountDownLatch(1);
        queued.enter(user.id(), key, () -> {
            queued.handOff(user.id(), key, "still-running", () -> {
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            return true;
        }, () -> {
        });

        otherPurchaseEnded(other);
        scheduler.drain().forEach(Runnable::run);
        // 예약 시각은 쌓이므로 처음 확인과 그 뒤의 다음 확인까지 둘이 된다
        for (int i = 0; i < 200 && scheduler.startTimes().size() < 2; i++) {
            Thread.sleep(50);
        }
        assertThat(scheduler.startTimes()).as("다음 확인이 남아 있다").hasSize(2);
        assertThat(onlyCard().purchaseApproval().status()).isEqualTo(PurchaseApprovalStatus.WAITING);
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        release.countDown();
        background.awaitIdle(Duration.ofSeconds(20));
        lookForSubmissionTurn();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(scheduler.drain()).as("결제한 뒤에는 남은 확인이 없다").isEmpty();
    }


    @Test
    @DisplayName("승인한 결제가 다른 구매를 5분 기다려도 차례가 나지 않으면 결제하지 않고 승인 전 카드로 두며, 사람이 다시 누르면 그때 한 번 결제한다")
    void approvalGivesUpAfterFiveMinutes() throws Exception {
        clock.set(now);
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        Long other = otherPurchaseSubmitting();
        scheduler.capture();

        offers.decidePurchase(user, ready.offerId(), approve(ready.purchaseApproval()));
        clock.advance(Duration.ofMinutes(5));
        lookForSubmissionTurn();
        assertThat(onlyCard().actionId()).as("승인을 적지 않는다").isNull();
        assertThat(onlyCard().purchaseApproval().status()).isEqualTo(PurchaseApprovalStatus.READY);
        verify(hermes, never()).executeApproved(anyString(), anyString(), anyString(), any());

        otherPurchaseEnded(other);
        offers.decidePurchase(user, ready.offerId(), approve(onlyCard().purchaseApproval()));
        background.awaitIdle(Duration.ofSeconds(20));
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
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
        long origin = owners.resolve(profile, session, session).treeRootId();
        tx().executeWithoutResult(status -> jdbc.update("insert into connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool,"
            + " risk, decision, passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
            + " select random_uuid(), user_id, agent_id, 'test-shop', 'open', 'open', 'READ', 'ALLOWED', true, 'SUCCEEDED', id, conversation_id, ?, ?, ?,"
            + " 'HUMAN_STEP', ? from agent_execution where id = ?",
            UUID.randomUUID().toString(), "0".repeat(64), Timestamp.from(now), Timestamp.from(now), origin));
        browserOwners.refreshed(user.id());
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


    @Test
    @DisplayName("한 번도 열지 않은 결제 인증 대기가 만료되면 같은 결제를 다시 보내지 않고 탭 확인 대신 결제 할 일로 내린다")
    void endsExpiredAuthenticationAsUnknown() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(waiting.status()).isEqualTo(ActionStatus.WAITING);

        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(31)))).isPositive();

        // 열어 본 인증의 결과 모름과 탭 확인은 PaymentFlowsTest 가, 할 일로 내린 뒤의 길은 PaymentRemindersTest 가 본다
        var ended = actions.findByPublicId(waiting.publicId()).orElseThrow();
        assertThat(ended.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(ended.handoff().outcome()).isEqualTo(HandoffOutcome.DEFERRED);
        verify(hermes).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("구매 준비가 로그인 화면에서 멈춰 낸 로그인 카드에는 고른 판매처의 사이트가 적힌다")
    void loginCardOfPreparationKeepsSellerSite() throws Exception {
        UUID id = chooseFinalPurchase("{\"status\":\"STOPPED\",\"need\":\"login\",\"tab\":\"TAB1\"}");

        resumes.resume(user, owners.resolve(profile, session, session), null, false, id);

        var site = jdbc.queryForList("select login_site from connector_action where user_id = ? and handoff_need = 'LOGIN'", String.class, user.id());
        assertThat(site).containsExactly("naver.com");
    }


    @Test
    @DisplayName("저장한 로그인이 있는 판매처에서 구매 준비가 멈추면 카드 대신 비서에게 로그인하라고 답하고, 값을 넣지 않은 채 다시 멈추면 카드를 띄운다")
    void leavesPreparationLoginToAssistant() throws Exception {
        UUID id = chooseFinalPurchase("{\"status\":\"STOPPED\",\"need\":\"login\",\"tab\":\"TAB1\"}");
        savedLogins.save(user.id(), "naver.com", "nid.naver.com",
            new LoginCredentials("synthetic-user".getBytes(StandardCharsets.UTF_8), "synthetic-value".getBytes(StandardCharsets.UTF_8)));
        doReturn(Optional.of(new CdpTarget("TAB1", "로그인", "https://nid.naver.com/nidlogin.login"))).when(tabControl).current(any());
        String cards = "select count(*) from connector_action where user_id = ? and handoff_need = 'LOGIN'";

        assertThat(resumes.resume(user, owners.resolve(profile, session, session), null, false, id)).contains("[로그인 필요]", "browser_secret_fill");
        assertThat(jdbc.queryForObject(cards, Long.class, user.id())).as("비서가 로그인하는 동안 카드가 없다").isZero();

        resumes.resume(user, owners.resolve(profile, session, session), null, false, id);
        assertThat(jdbc.queryForObject(cards, Long.class, user.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("비서의 구매 준비가 낸 로그인 카드가 만료된 뒤 다시 열면 새 실행이 상품 탭부터 다시 준비하고, 그 실행이 상품 탭을 조작해 주문서까지 간다")
    void reopenedPreparationStartsOver() throws Exception {
        UUID id = stopAtLogin();
        var before = owners.resolve(profile, session, session);
        closePreparationLogin("LOGIN_EXPIRED", "REOPENED");
        var next = continuedRun(before, true);
        answerStart("{\"status\":\"NAVIGATE\",\"tab\":\"TAB9\",\"document\":\"PRODUCTDOC\"}");

        assertThat(resumes.resume(user, next, null, false, id)).contains("상품 탭을 열었어요");
        assertThat(grants.find(user.id(), next.conversationId(), next.treeRootId(), "TAB9", SELLER_URL)).as("새 실행이 상품 탭을 조작한다")
            .hasValueSatisfying(grant -> assertThat(grant.writable()).isTrue());
        assertThat(grants.find(user.id(), before.conversationId(), before.treeRootId(), "TAB9", SELLER_URL)).as("앞 실행은 조작하지 못한다")
            .hasValueSatisfying(grant -> assertThat(grant.writable()).isFalse());

        resumes.resume(user, next, null, false, id);
        assertThat(offers.list(user, next.conversationId()).getLast().purchaseApproval()).isNotNull();
    }


    @Test
    @DisplayName("다시 연 구매 준비가 또 로그인 화면에서 멈추면 새 로그인 카드가 뜬다")
    void reopenedPreparationAsksLoginAgain() throws Exception {
        UUID id = stopAtLogin();
        var before = owners.resolve(profile, session, session);
        closePreparationLogin("LOGIN_EXPIRED", "REOPENED");

        resumes.resume(user, continuedRun(before, true), null, false, id);

        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and handoff_need = 'LOGIN' and handoff_closed_at is null",
            Long.class, user.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ? and handoff_need = 'LOGIN'", Long.class, user.id()))
            .isEqualTo(2);
    }


    @Test
    @DisplayName("비서의 구매 준비가 낸 로그인 카드에서 로그인을 마치면 새 실행이 준비를 이어 간다")
    void finishedPreparationLoginContinues() throws Exception {
        UUID id = stopAtLogin();
        var before = owners.resolve(profile, session, session);
        closePreparationLogin("DONE", null);
        answerStart("{\"status\":\"NAVIGATE\",\"tab\":\"TAB9\",\"document\":\"PRODUCTDOC\"}");

        assertThat(resumes.resume(user, continuedRun(before, true), null, false, id)).contains("상품 탭을 열었어요");
    }


    @Test
    @DisplayName("상품을 고른 지 30분이 지난 뒤 다시 열면 준비하지 않고 상품을 다시 고르라고 알린다")
    void reopenedPreparationAfterHalfHourAsksToChooseAgain() throws Exception {
        UUID id = stopAtLogin();
        var before = owners.resolve(profile, session, session);
        closePreparationLogin("LOGIN_EXPIRED", "REOPENED");
        var next = continuedRun(before, true);
        clock.set(clock.instant().plus(Duration.ofMinutes(31)));
        refusePreparation();

        assertThat(resumes.resume(user, next, null, false, id)).contains("30분이 지나").contains("prepare_offer");
    }


    @Test
    @DisplayName("다시 열지 않은 카드, 사용자가 새로 보낸 글의 실행은 만료된 구매 준비를 이어받지 못하고, 사이트가 막은 카드는 마쳤다고 눌러도 다시 로그인하지 않는다")
    void refusesPreparationWithoutReopen() throws Exception {
        UUID id = stopAtLogin();
        var before = owners.resolve(profile, session, session);
        refusePreparation();

        closePreparationLogin("LOGIN_EXPIRED", "REOPENABLE");
        assertThat(resumes.resume(user, before, null, false, id)).contains("다시 열기");
        jdbc.update("update connector_action set login_site = null where user_id = ? and handoff_need = 'LOGIN'", user.id());
        assertThat(resumes.resume(user, before, null, false, id)).as("단추가 없는 카드").contains("다시 열 수 없어").doesNotContain("누르면");
        var other = continuedRun(before, false);
        closePreparationLogin("LOGIN_EXPIRED", "REOPENED");
        assertThatThrownBy(() -> resumes.resume(user, other, null, false, id)).as("질문이 다른 실행")
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PRODUCT_OFFER_NOT_OPEN));
        closePreparationLogin("DONE", "BLOCKED");
        assertThat(resumes.resume(user, before, null, false, id)).contains("사이트가 로그인을 막아").contains("다시 로그인하지 말고").contains("상품을 다시 골라");
    }


    /** 구매 준비가 로그인 화면에서 멈춰 로그인 카드가 떠 있게 한다. */
    private UUID stopAtLogin() throws Exception {
        UUID id = chooseFinalPurchase("{\"status\":\"STOPPED\",\"need\":\"login\",\"tab\":\"TAB1\"}");
        resumes.resume(user, owners.resolve(profile, session, session), null, false, id);
        return id;
    }


    private void closePreparationLogin(String outcome, String dispatch) {
        assertThat(jdbc.update("update connector_action set handoff_closed_at = ?, handoff_outcome = ?, login_dispatch = ? where user_id = ? and handoff_need = 'LOGIN'",
            Timestamp.from(clock.instant()), outcome, dispatch, user.id())).isOne();
    }


    /**
     * 앞 실행이 끝난 뒤 같은 대화에서 새로 도는 실행이다. 로그인 카드를 이어 가는 실행은 앞 실행의 질문을 물려받는다.
     *
     * @param sameQuestion 거짓이면 사용자가 새 글을 보내 시작한 실행이다
     */
    private AgentExecution continuedRun(AgentExecution before, boolean sameQuestion) {
        seats.release(user.id(), BrowserTurnKeys.of(before));
        jdbc.update("update agent_execution set status = 'SUCCEEDED', finished_at = ? where id = ?", Timestamp.from(clock.instant()), before.id());
        var next = runs.saveAndFlush(AgentExecution.builder().userId(user.id()).agentId(before.agentId()).profileName(profile)
            .conversationId(before.conversationId()).hermesSessionId("next-" + UUID.randomUUID()).costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
        Long question = sameQuestion ? questions.messageIdOf(before.id()).orElseThrow()
            : messages.saveAndFlush(ChatMessage.fromUser(before.conversationId(), user.id(), "그 상품 계속 사 줘", clock.instant())).id();
        assertThat(questions.link(next.id(), question)).isTrue();
        return runs.findById(next.id()).orElseThrow();
    }


    /** 상품 탭을 처음 여는 단계는 {@code started} 를, 그 뒤 단계는 앞에서 정한 답을 준다. */
    private void answerStart(String started) {
        doAnswer(invocation -> JSON.readTree((String)invocation.getArgument(3)).path("stage").asString("").equals("START")
            ? CallResult.success(JSON.readTree(started))
            : CallResult.success(JSON.readTree("""
                {"status":"READY","tab":"TAB2","document":"DOC1","checkoutRef":"DRAFT1","button":"BUTTON1","product":"1234567",
                 "title":"두유","options":["빨강"],"quantity":2,"currency":"KRW","orderTotalKrw":18900,
                 "usablePointsKrw":3000,"allAvailable":true,"noneAvailable":true,"requiresConsent":false,
                 "cards":[{"ref":"ONLYINSERVER","label":"카드 ••12"}],"lastCardRef":"ONLYINSERVER"}
                """))).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
    }


    private void refusePreparation() {
        doAnswer(invocation -> {
            throw new AssertionError("준비 도구를 부르지 않는다");
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
    }


    @Autowired
    PurchasePreparationGrants grants;
    @Autowired
    BrowserTurnSeats seats;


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
}
