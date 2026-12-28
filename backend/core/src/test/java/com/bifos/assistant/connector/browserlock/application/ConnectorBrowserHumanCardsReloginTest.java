package com.bifos.assistant.connector.browserlock.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.port.PaymentCardTurns;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/** Control Plane 이 승인 실행의 차례를 쥔 채 저장 로그인으로 다시 로그인하는 동안만 그 로그인 카드가 사람 차지를 만들지 않는지 본다. */
class ConnectorBrowserHumanCardsReloginTest {
    private static final Long OWNER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final HandoffRelogins relogins = mock(HandoffRelogins.class);
    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();


    @Test
    @DisplayName("열린 로그인 카드는 사람 차지이고, 다시 로그인이 돌아도 승인 줄에 없으면 사람 차지이며, 승인 열쇠가 차례를 쥐거나 줄에 선 채 돌 때만 사람 차지가 아니다")
    @SuppressWarnings("unchecked")
    void reloggingCardDoesNotCharge() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(card.userId()).thenReturn(OWNER);
        when(card.conversationId()).thenReturn(30L);
        var handoff = ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", NOW.minusSeconds(30));
        when(card.handoff()).thenReturn(handoff);
        when(card.loginActivityAt()).thenReturn(handoff.at());
        when(handoffs.findOpenHandoffsSince(OWNER, STARTED)).thenReturn(List.of(card));
        ObjectProvider<HandoffRelogins> reloginProvider = mock(ObjectProvider.class);
        when(reloginProvider.getIfAvailable()).thenReturn(relogins);
        BrowserQueuedApprovals queue = mock(BrowserQueuedApprovals.class);
        ObjectProvider<BrowserQueuedApprovals> queueProvider = mock(ObjectProvider.class);
        when(queueProvider.getIfAvailable()).thenReturn(queue);
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(mock(ConnectorActionRepository.class), handoffs,
            mock(ObjectProvider.class), mock(ObjectProvider.class), reloginProvider, queueProvider, mock(ApplicationEventPublisher.class),
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys(), tasks, mock(ObjectProvider.class), mock(ObjectProvider.class));

        assertThat(cards.holding(OWNER, STARTED, null)).isNotEmpty();

        when(relogins.running(id)).thenReturn(true);
        assertThat(cards.holding(OWNER, STARTED, null)).as("fos-ctx 알림 길처럼 차례 없이 도는 다시 로그인").isNotEmpty();

        when(queue.active(OWNER, BrowserTurnKeys.action(id))).thenReturn(true);
        assertThat(cards.holding(OWNER, STARTED, null)).isEmpty();
        assertThat(cards.assistantContinues(card)).as("저장 로그인으로 다시 로그인하는 동안 사람은 할 것이 없다").isTrue();
    }


    @Test
    @DisplayName("비서 차례인 결제 화면과 마침을 받아 둔 카드는 비서가 이어 하는 카드이고, 그 밖의 열린 카드는 아니다")
    @SuppressWarnings("unchecked")
    void tellsAssistantContinues() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(card.paymentRootId()).thenReturn(5L);
        PaymentCardTurns payments = mock(PaymentCardTurns.class);
        ObjectProvider<PaymentCardTurns> paymentProvider = mock(ObjectProvider.class);
        when(paymentProvider.getIfAvailable()).thenReturn(payments);
        HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
        ObjectProvider<HandoffLoginContinuation> continuationProvider = mock(ObjectProvider.class);
        when(continuationProvider.getIfAvailable()).thenReturn(continuation);
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(mock(ConnectorActionRepository.class), handoffs,
            mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ApplicationEventPublisher.class),
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys(), tasks, paymentProvider, continuationProvider);

        assertThat(cards.assistantContinues(card)).isFalse();

        when(payments.assistantTurn(card)).thenReturn(true);
        assertThat(cards.assistantContinues(card)).isTrue();

        when(payments.assistantTurn(card)).thenReturn(false);
        when(continuation.finished(id)).thenReturn(true);
        assertThat(cards.assistantContinues(card)).isTrue();
    }


    @Test
    @DisplayName("간편인증 카드도 띄운 때와 카드의 마지막 요청, 사람의 원격 입력 가운데 늦은 때부터 10분 안만 사람 차지다")
    @SuppressWarnings("unchecked")
    void simpleAuthCardChargesOnlyForTenMinutes() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(card.userId()).thenReturn(OWNER);
        when(card.conversationId()).thenReturn(30L);
        var handoff = ActionHandoff.open(HandoffNeed.SIMPLE_AUTH, "TAB1", NOW.minus(Duration.ofMinutes(11)));
        when(card.handoff()).thenReturn(handoff);
        when(card.loginActivityAt()).thenReturn(handoff.at());
        when(handoffs.findOpenHandoffsSince(OWNER, STARTED)).thenReturn(List.of(card));
        SimpleAuths auths = mock(SimpleAuths.class);
        ObjectProvider<SimpleAuths> authProvider = mock(ObjectProvider.class);
        when(authProvider.getIfAvailable()).thenReturn(auths);
        when(auths.humanActivityAt(browser(OWNER), id)).thenReturn(Optional.empty());
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(mock(ConnectorActionRepository.class), handoffs,
            mock(ObjectProvider.class), authProvider, mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ApplicationEventPublisher.class),
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys(), tasks, mock(ObjectProvider.class), mock(ObjectProvider.class));

        assertThat(cards.holding(OWNER, STARTED, null)).as("띄운 지 11분이고 요청이 없는 카드").isEmpty();

        when(auths.humanActivityAt(browser(OWNER), id)).thenReturn(Optional.of(NOW.minus(Duration.ofMinutes(2))));
        assertThat(cards.holding(OWNER, STARTED, null)).as("2분 전에 카드에서 요청을 보냄").isNotEmpty();
    }


    @Test
    @DisplayName("요청이 갔는지 모른 채 끝난 간편인증 카드는 띄운 지 10분이 안 됐어도 차례를 놓고, 사람이 원격 화면을 쓰고 있을 때만 쥔다")
    @SuppressWarnings("unchecked")
    void unconfirmedEndedCardReleasesTurn() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(card.userId()).thenReturn(OWNER);
        when(card.conversationId()).thenReturn(30L);
        var handoff = ActionHandoff.open(HandoffNeed.SIMPLE_AUTH, "TAB1", NOW.minus(Duration.ofMinutes(6)));
        when(card.handoff()).thenReturn(handoff);
        when(card.loginActivityAt()).thenReturn(handoff.at());
        when(handoffs.findOpenHandoffsSince(OWNER, STARTED)).thenReturn(List.of(card));
        SimpleAuths auths = mock(SimpleAuths.class);
        ObjectProvider<SimpleAuths> authProvider = mock(ObjectProvider.class);
        when(authProvider.getIfAvailable()).thenReturn(auths);
        when(auths.humanActivityAt(browser(OWNER), id)).thenReturn(Optional.of(handoff.at()));
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(mock(ConnectorActionRepository.class), handoffs,
            mock(ObjectProvider.class), authProvider, mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ApplicationEventPublisher.class),
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys(), tasks, mock(ObjectProvider.class), mock(ObjectProvider.class));

        assertThat(cards.holding(OWNER, STARTED, null)).as("아직 승인을 기다리는 카드").isNotEmpty();

        when(auths.endedUnconfirmed(OWNER, id)).thenReturn(true);
        assertThat(cards.holding(OWNER, STARTED, null)).as("모른 채 끝난 카드").isEmpty();
        assertThat(cards.charges(card, STARTED, null)).isFalse();
        assertThat(cards.holding(OWNER, STARTED, NOW.minusSeconds(30))).as("사람이 원격 화면을 쓰는 중").isNotEmpty();
        assertThat(card.handoff().closedAt()).as("카드는 열린 채 안내를 보인다").isNull();
    }


    @Test
    @DisplayName("요청이 갔는지 모른 채 카드가 끝나면 다른 일이 기다리지 않게 그 사용자의 브라우저 주인을 다시 읽게 한다")
    @SuppressWarnings("unchecked")
    void unconfirmedEndRefreshesOwner() throws InterruptedException {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.userId()).thenReturn(OWNER);
        ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
        when(actions.findByPublicId(id)).thenReturn(Optional.of(card));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(actions, handoffs, mock(ObjectProvider.class), mock(ObjectProvider.class),
            mock(ObjectProvider.class), mock(ObjectProvider.class), events, Clock.fixed(NOW, ZoneOffset.UTC), cardKeys(), tasks, mock(ObjectProvider.class), mock(ObjectProvider.class));

        cards.onSimpleAuthUnconfirmed(new SimpleAuthUnconfirmed(id));
        tasks.awaitIdle(Duration.ofSeconds(5));

        verify(events).publishEvent(new BrowserOwnerChanged(OWNER));
    }
}
