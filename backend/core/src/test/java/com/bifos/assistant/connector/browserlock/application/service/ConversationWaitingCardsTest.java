package com.bifos.assistant.connector.browserlock.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserOwnerLabels;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard.Kind;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대화에 남은 카드에서 비서가 이어 하는 넘기기를 빼는지 본다. DB 의 줄로 고르는 것은 {@code ConnectorBrowserOwnerLabelsTest} 가 본다. */
class ConversationWaitingCardsTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 9L;

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ConnectorBrowserHumanCards humanCards = mock(ConnectorBrowserHumanCards.class);
    private final SubtaskOfferWaits offers = mock(SubtaskOfferWaits.class);
    private final ConnectorBrowserOwnerLabels labels = mock(ConnectorBrowserOwnerLabels.class);
    private final CardBrowserKeys keys = mock(CardBrowserKeys.class);
    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final HandoffSiteNames siteNames = mock(HandoffSiteNames.class);
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final ConversationWaitingCards cards = new ConversationWaitingCards(handoffs, actions, offers, humanCards,
        labels, siteNames, keys, charge, turns, mock(ConnectorCatalogCache.class), Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("비서가 이어 하는 넘기기는 빼고 사람이 할 넘기기만 남긴다")
    void leavesOutHandoffsAssistantContinues() {
        ConnectorAction mine = open();
        ConnectorAction assistants = open();
        List<TaskActionRow> rows = List.of(row(mine), row(assistants));
        when(handoffs.findTaskRows(OWNER, CONVERSATION)).thenReturn(rows);
        when(humanCards.assistantContinues(assistants)).thenReturn(true);
        when(charge.cached(OWNER)).thenReturn(HumanCharge.NOBODY);

        assertThat(cards.open(OWNER, CONVERSATION))
            .containsExactly(new WaitingCard(Kind.HANDOFF, ExternalData.wrap("모의 가게 " + HandoffNeed.PAYMENT.label()), NOW, false));
    }


    @Test
    @DisplayName("앞 화면에서 띄운 승인은 남은 카드로 알리고 지금 브라우저를 잡는 것은 새 화면의 승인만 알린다")
    void onlyApprovalsFromCurrentBrowserHoldIt() {
        Instant started = NOW.minusSeconds(600);
        when(charge.cached(OWNER)).thenReturn(new HumanCharge(false, false, started, null, Set.of()));
        when(turns.blocking(OWNER, "turn:3")).thenReturn(Optional.of("turn:3"));
        when(keys.ofExecution(OWNER, 3L)).thenReturn(Optional.of(new BrowserKey(OWNER, "turn:3")));
        ConnectorAction old = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        when(old.createdAt()).thenReturn(started.minusSeconds(1));
        ConnectorAction current = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        List<TaskActionRow> rows = List.of(pending(old), pending(current));
        when(handoffs.findTaskRows(OWNER, CONVERSATION)).thenReturn(rows);

        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::kind, WaitingCard::holdsBrowser)
            .containsExactly(tuple(Kind.APPROVAL, false), tuple(Kind.APPROVAL, true));
    }


    @Test
    @DisplayName("둘째 브라우저를 사람이 쥐면 지금 화면에서 만든 승인도 브라우저를 잡지 않는다")
    void releasesApprovalWhenHumanTakesSecondSeat() {
        Instant earlier = NOW.minusSeconds(600);
        assertThat(approvalHoldsSecondSeat(false, earlier)).isTrue();
        assertThat(approvalHoldsSecondSeat(true, earlier)).isFalse();
    }


    @Test
    @DisplayName("둘째 브라우저를 승인 뒤에 다시 켜면 사람이 쥐지 않아도 이전 승인은 브라우저를 잡지 않는다")
    void releasesApprovalWhenSecondSeatRestarts() {
        assertThat(approvalHoldsSecondSeat(false, NOW.minusSeconds(600))).isTrue();
        assertThat(approvalHoldsSecondSeat(false, NOW.plusSeconds(60))).isFalse();
    }


    private boolean approvalHoldsSecondSeat(boolean human, Instant startedAt) {
        Instant earlier = NOW.minusSeconds(600);
        HumanCharge first = new HumanCharge(false, false, earlier, null, Set.of());
        HumanCharge second = new HumanCharge(human, false, startedAt, null, Set.of());
        when(charge.cached(OWNER)).thenReturn(new HumanCharge(human, false, earlier, null, Set.of(), Map.of(1, first, 2, second)));
        BrowserKey key = new BrowserKey(OWNER, "turn:4");
        when(keys.ofExecution(OWNER, 4L)).thenReturn(Optional.of(key));
        when(turns.seat(key)).thenReturn(new BrowserSeat(OWNER, 2));
        when(turns.blocking(OWNER, key.work())).thenReturn(Optional.of(key.work()));
        ConnectorAction card = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        when(card.originExecutionId()).thenReturn(4L);
        List<TaskActionRow> rows = List.of(pending(card));
        when(handoffs.findTaskRows(OWNER, CONVERSATION)).thenReturn(rows);

        List<WaitingCard> waiting = cards.open(OWNER, CONVERSATION);
        assertThat(waiting).extracting(WaitingCard::kind).containsExactly(Kind.APPROVAL);
        return waiting.getFirst().holdsBrowser();
    }


    @Test
    @DisplayName("자리가 둘이면 승인은 제 자리의 화면 시각과 사람 차지로만 가르고 다른 자리를 사람이 쥐어도 바뀌지 않는다")
    void judgesApprovalByItsOwnSeat() {
        Instant earlier = NOW.minusSeconds(600);
        Instant later = NOW.plusSeconds(60);
        HumanCharge first = new HumanCharge(false, false, earlier, null, Set.of());
        HumanCharge second = new HumanCharge(true, false, later, null, Set.of());
        when(charge.cached(OWNER)).thenReturn(new HumanCharge(true, false, earlier, null, Set.of(), Map.of(1, first, 2, second)));
        assignTwoSeats();
        ConnectorAction onFirst = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        ConnectorAction onSecond = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        when(onSecond.originExecutionId()).thenReturn(4L);
        List<TaskActionRow> rows = List.of(pending(onFirst), pending(onSecond));
        when(handoffs.findTaskRows(OWNER, CONVERSATION)).thenReturn(rows);

        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::kind, WaitingCard::holdsBrowser)
            .containsExactly(tuple(Kind.APPROVAL, true), tuple(Kind.APPROVAL, false));
    }


    @Test
    @DisplayName("브라우저를 쥔 일이 띄운 카드 가운데 화면 조작 승인과 결제를 기다리는 주문서만 브라우저를 잡고 있다고 답한다")
    void onlyBrowserCardsHoldBrowser() {
        Instant started = NOW.minusSeconds(600);
        when(charge.cached(OWNER)).thenReturn(new HumanCharge(false, false, started, null, Set.of()));
        when(turns.blocking(OWNER, "turn:3")).thenReturn(Optional.of("turn:3"));
        when(keys.ofExecution(OWNER, 3L)).thenReturn(Optional.of(new BrowserKey(OWNER, "turn:3")));
        ConnectorAction page = approval(ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_PAGE_ACT);
        ConnectorAction mail = approval("mail", "send");
        List<TaskActionRow> rows = List.of(pending(page), pending(mail));
        when(handoffs.findTaskRows(OWNER, CONVERSATION)).thenReturn(rows);
        ProductOffer sheet = offer();
        ProductOffer pick = offer();
        when(offers.waitingOf(OWNER, CONVERSATION)).thenReturn(List.of(sheet, pick));
        when(offers.holdsSheet(sheet, started)).thenReturn(true);

        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::kind, WaitingCard::holdsBrowser).containsExactly(
            tuple(Kind.APPROVAL, true), tuple(Kind.APPROVAL, false), tuple(Kind.PURCHASE_CHOICE, true), tuple(Kind.PURCHASE_CHOICE, false));
    }


    @Test
    @DisplayName("다른 자리를 사람이 쥐었다 놓아도 주문서는 제 화면에서만 브라우저를 잡고 상품 고르기는 잡지 않는다")
    void judgesOffersByTheirOwnSeats() {
        assignTwoSeats();
        Instant earlier = NOW.minusSeconds(600);
        Instant later = NOW.minusSeconds(60);
        HumanCharge first = new HumanCharge(false, false, later, null, Set.of());
        HumanCharge taken = new HumanCharge(true, false, earlier, null, Set.of());
        HumanCharge released = new HumanCharge(false, false, earlier, null, Set.of());
        when(charge.cached(OWNER)).thenReturn(
            new HumanCharge(true, false, earlier, null, Set.of(), Map.of(1, first, 2, taken)),
            new HumanCharge(false, false, earlier, null, Set.of(), Map.of(1, first, 2, released)));
        ProductOffer sheet = offer();
        ProductOffer old = offer();
        ProductOffer pick = offer();
        ProductOffer other = offer();
        when(other.originExecutionId()).thenReturn(4L);
        when(offers.waitingOf(OWNER, CONVERSATION)).thenReturn(List.of(sheet, old, pick, other));
        when(offers.holdsSheet(sheet, later)).thenReturn(true);
        when(offers.holdsSheet(old, earlier)).thenReturn(true);
        when(offers.holdsSheet(other, earlier)).thenReturn(true);

        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::holdsBrowser).containsExactly(true, false, false, false);
        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::holdsBrowser).containsExactly(true, false, false, true);
    }


    @Test
    @DisplayName("주문서의 원래 자리가 사라지면 다른 자리에 화면이 남아도 카드는 브라우저를 잡지 않는다")
    void leavesSheetWithoutItsSeatListed() {
        assignTwoSeats();
        Instant started = NOW.minusSeconds(600);
        HumanCharge second = new HumanCharge(false, false, started, null, Set.of());
        when(charge.cached(OWNER)).thenReturn(new HumanCharge(false, false, started, null, Set.of(), Map.of(2, second)));
        ProductOffer sheet = offer();
        when(offers.waitingOf(OWNER, CONVERSATION)).thenReturn(List.of(sheet));
        when(offers.holdsSheet(sheet, started)).thenReturn(true);

        assertThat(cards.open(OWNER, CONVERSATION)).extracting(WaitingCard::holdsBrowser).containsExactly(false);
    }


    private void assignTwoSeats() {
        for (long execution : List.of(3L, 4L)) {
            String work = "turn:" + execution;
            when(keys.ofExecution(OWNER, execution)).thenReturn(Optional.of(new BrowserKey(OWNER, work)));
            when(turns.blocking(OWNER, work)).thenReturn(Optional.of(work));
        }
        when(turns.seat(new BrowserKey(OWNER, "turn:3"))).thenReturn(new BrowserSeat(OWNER, 1));
        when(turns.seat(new BrowserKey(OWNER, "turn:4"))).thenReturn(new BrowserSeat(OWNER, 2));
    }


    private ConnectorAction approval(String connector, String tool) {
        ConnectorAction card = open();
        when(card.userId()).thenReturn(OWNER);
        when(card.originExecutionId()).thenReturn(3L);
        when(card.connectorId()).thenReturn(connector);
        when(card.toolName()).thenReturn(tool);
        when(card.createdAt()).thenReturn(NOW);
        when(labels.approvalTitle(card)).thenReturn(tool);
        return card;
    }


    private static ProductOffer offer() {
        ProductOffer offer = mock(ProductOffer.class);
        when(offer.originExecutionId()).thenReturn(3L);
        when(offer.createdAt()).thenReturn(NOW);
        return offer;
    }


    private static TaskActionRow pending(ConnectorAction card) {
        return new TaskActionRow(card.publicId(), 1L, "shop", ActionStatus.PENDING, null, null, null, null, null, null, null, null);
    }


    private ConnectorAction open() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(actions.findByPublicId(id)).thenReturn(Optional.of(card));
        when(siteNames.shown(card)).thenReturn("모의 가게");
        return card;
    }


    private static TaskActionRow row(ConnectorAction card) {
        return new TaskActionRow(card.publicId(), 1L, "shop", null, HandoffNeed.PAYMENT, NOW, null, null, null, null, null, null);
    }
}
