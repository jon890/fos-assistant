package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 새로 고르는 동안 사람이 앞 결제 화면을 열었을 때 결제를 보내기 전의 내역 확인을 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class EarlierPaymentScreenTest extends ChoiceSubmissionTest {
    @Autowired
    private AppUserRepository users;


    @Test
    @DisplayName("새 카드를 승인하기 전에 앞 결제 화면을 열었다 닫았으면, 주문 내역에 주문이 없는 것을 다시 확인한 뒤에만 한 번 결제한다")
    void openedBeforeApproval() {
        choosingAgain();
        openedAndClosed();
        approvesAgain();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("새 카드를 승인한 뒤 결제를 보내기 전에 앞 결제 화면을 열었다 닫았으면, 주문 내역에 주문이 없는 것을 다시 확인한 뒤에만 한 번 결제한다")
    void openedAfterApproval() {
        choosingAgain();
        approvesAgain();
        openedAndClosed();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("승인한 결제를 보내려는 순간에 사람이 앞 결제 화면을 여는 중이면, 어느 쪽이 먼저 처리돼도 결제하지 않는다")
    void openedWhileSubmitting() throws Exception {
        choosingAgain();
        approvesAgain();
        UUID card = handoff().publicId();
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<?>[] opening = new Future<?>[1];
            @SuppressWarnings("unchecked")
            Future<Boolean>[] paying = new Future[1];
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                users.findByIdForUpdate(user.id()).orElseThrow();
                opening[0] = pool.submit(() -> openScreen(card));
                waitUntilViewing(card);
                paying[0] = pool.submit(this::pay);
            });
            opening[0].get(20, TimeUnit.SECONDS);
            assertThat(paying[0].get(20, TimeUnit.SECONDS)).isFalse();
        }
        assertThat(clicks).hasValue(1);
        clock.advance(Duration.ofMinutes(1));
        closeScreen();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("사람이 앞 결제 화면을 보고 있으면 결제하지 않고 내역 확인도 시작하지 않으며, 화면을 닫은 뒤에 확인하고 결제한다")
    void waitsWhileViewing() {
        choosingAgain();
        approvesAgain();
        openScreen(handoff().publicId());
        clock.advance(Duration.ofMinutes(1));

        assertThat(pay()).isFalse();
        assertThat(refusal).contains("기다린다").doesNotContain("lookupId=");
        assertThatThrownBy(() -> submissions.checkOrders(caller, order("컵", 0, 18900, false))).isInstanceOf(PurchaseSubmissions.HandoffOpen.class);
        closeScreen();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("내역 확인을 시작하려는 순간에 사람이 앞 결제 화면을 열었으면, 비서에게 내역을 열라고 하지 않고 기다리라고만 답한다")
    void opensWhileStartingCheck() {
        var racing = mock(PurchaseSubmissions.class);
        doThrow(new PurchaseSubmissions.OrdersUnchecked(null)).when(racing).requireReady(any());
        doThrow(new PurchaseSubmissions.HandoffOpen()).when(racing).checkOrders(any(), any());
        var gate = new BrowserPurchaseGrant(null, grants, mock(BrowserTabControl.class), mock(BrowserPageActs.class), new McpBrowserTabDefinitions(), null,
            racing, new BrowserToolSites());

        var outcome = gate.unsettled(new McpCaller(user, caller, new McpCallContext("session", "session", "call")), null).orElseThrow();

        assertThat(outcome.refused()).isTrue();
        assertThat(outcome.body()).containsEntry("status", "purchase_waiting_return");
        assertThat(outcome.body().get("message").toString()).contains("기다린다").doesNotContain("내역");
    }


    @Test
    @DisplayName("주문 내역을 확인하는 사이에 앞 결제 화면을 다시 열었으면, 주문이 없다는 그 확인으로는 결제하지 않고 새로 확인한다")
    void openedWhileChecking() {
        choosingAgain();
        openedAndClosed();
        approvesAgain();
        assertThat(pay()).isFalse();
        openedAndClosed();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("주문이 없는 것을 확인한 뒤에 앞 결제 화면을 다시 열었으면, 결제하지 않고 새로 확인한다")
    void openedAfterCheck() {
        choosingAgain();
        openedAndClosed();
        approvesAgain();
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        openedAndClosed();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("앞 결제 화면을 연 뒤 주문 내역을 읽지 못하면, 결제하지 않고 주문 내역을 확인해 달라고 알리며, 새로 승인해도 내역부터 확인한다")
    void unreadableHistoryDoesNotPay() {
        choosingAgain();
        openedAndClosed();
        approvesAgain();
        assertThat(pay()).isFalse();

        assertThat(checked(false, List.of())).contains("결제하지 않는다", "주문 내역을 직접 확인해 달라고 알리고");
        assertThat(pay()).as("거둔 승인").isFalse();
        approvesAgain();

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("앞 결제 화면을 연 뒤 이번 주문인지 가릴 수 없는 주문이 내역에 보이면, 결제하지 않고 사용자에게 이번 주문이 맞는지 묻게 하며, 새로 승인해도 내역부터 확인한다")
    void doubtfulHistoryDoesNotPay() {
        choosingAgain();
        openedAndClosed();
        approvesAgain();
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, Stream.of("one", "two").map(key -> new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "ORDERS", "CONFIRMED", key, List.of(),
            "ORDER_TOTAL")).toList())).contains("결제하지 않는다", "이번 주문이 맞는지 ask_user 로 한 번 묻는다");
        assertThat(pay()).as("거둔 승인").isFalse();
        approvesAgain();

        assertThat(pay()).as("새 승인").isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("앞 결제 화면에서 이미 주문한 것이 내역에 보이면, 새로 승인했어도 결제하지 않고 이미 주문됐다고 알리며 완료로 마무리한다")
    void orderedOnEarlierScreen() {
        choosingAgain();
        approvesAgain();
        openedAndClosed();
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 주문됐다고 알린다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("새로 고르는 동안 앞 결제 화면을 열면, 앞 시도가 결제되지 않았다고 본 기록을 지우고 연 때를 함께 남긴다")
    void openingForgetsUnpaidAndKeepsTime() {
        choosingAgain();
        assertThat(flow().choice().current().unpaid()).as("내역에서 확인한 뒤").isTrue();
        assertThat(flow().choice().current().viewedAt()).isNull();

        openScreen(handoff().publicId());

        assertThat(flow().choice().current().unpaid()).as("화면을 연 뒤").isFalse();
        assertThat(flow().choice().current().viewedAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("앞 결제 화면을 열지 않았으면 내역을 다시 확인하지 않고 결제하며, 결제를 보낸 뒤에는 앞 결제 카드가 닫혀 있다")
    void paysWithoutCheckWhenNotOpened() {
        choosingAgain();
        var earlier = handoff().publicId();
        approvesAgain();

        assertThat(pay()).as(refusal).isTrue();

        assertThat(clicks).hasValue(2);
        assertThat(actions.findByPublicId(earlier).orElseThrow().handoff().closedAt()).isNotNull();
    }


    @Test
    @DisplayName("주문서를 돌려받아 새 카드를 다시 연 구매도, 앞 결제 화면을 열었다 닫았으면 주문 내역에 주문이 없는 것을 다시 확인한 뒤에만 한 번 결제한다")
    void openedBeforeCardReopenedAfterSheet() {
        choosingAgain();
        var earlier = handoff().publicId();
        approvesAgain();
        conversationSheetReturned();
        clock.advance(Duration.ofMinutes(1));
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(true, List.of())).contains("이 주문이 없다", "ask_user");
        answered(clock.instant());
        openedAndClosed(earlier);

        assertThat(candidates.receive(caller, cupListing())).as("내역에 없고 답도 받음").contains("를 표시했다");
        id = offers.list(user, conversationId()).getLast().offerId();
        choose(0);
        nextScreenTurn();
        nextRun();
        screenTab = "new-tab";

        paysOnlyAfterCheck();
    }


    @Test
    @DisplayName("사용자가 앞 결제 화면을 보는 동안 새 카드를 청하면, 앞 승인을 거두거나 내역 확인을 시작하지 않고 기다리라고 답하며, 화면을 닫은 뒤에는 이어 간다")
    void newCardWaitsWhileViewing() {
        choosingAgain();
        var earlier = handoff().publicId();
        approvesAgain();
        conversationSheetReturned();
        openScreen(earlier);
        clock.advance(Duration.ofMinutes(1));

        assertThat(candidates.receive(caller, cupListing())).contains("돌려받을 때까지 기다린다").doesNotContain("lookupId=", "를 표시했다", "반복하지 않는다");
        assertThat(jdbc.queryForObject("select status from product_offer where public_id = ?", String.class, id)).as("앞 승인은 그대로다").isEqualTo("CHOSEN");

        closeScreen();
        clock.advance(Duration.ofMinutes(1));
        assertThat(candidates.receive(caller, cupListing())).as("화면을 닫은 뒤").contains("먼저 주문 내역을 확인한다", "lookupId=");
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    /** 첫 결제가 만료되고 다시 보낼 시간도 지나 새로 고르기를 기다린다. */
    private void choosingAgain() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        clock.advance(Duration.ofMinutes(31));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
    }


    private void waitUntilViewing(UUID card) {
        long limit = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!browserScreens.viewing(user.id(), card) && System.nanoTime() < limit) {
            Thread.onSpinWait();
        }
        assertThat(browserScreens.viewing(user.id(), card)).isTrue();
    }


    private void openedAndClosed() {
        openedAndClosed(handoff().publicId());
    }


    private void openedAndClosed(UUID card) {
        openScreen(card);
        clock.advance(Duration.ofMinutes(1));
        closeScreen();
        clock.advance(Duration.ofMinutes(1));
    }


    private void paysOnlyAfterCheck() {
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        assertThat(clicks).hasValue(1);
        clock.advance(Duration.ofMinutes(1));
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(2);
    }
}
