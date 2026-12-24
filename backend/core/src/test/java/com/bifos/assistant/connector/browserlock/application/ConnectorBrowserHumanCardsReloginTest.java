package com.bifos.assistant.connector.browserlock.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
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
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys());

        assertThat(cards.holding(browser(OWNER), STARTED, null)).isTrue();

        when(relogins.running(id)).thenReturn(true);
        assertThat(cards.holding(browser(OWNER), STARTED, null)).as("fos-ctx 알림 길처럼 차례 없이 도는 다시 로그인").isTrue();

        when(queue.active(browser(OWNER), BrowserTurnKeys.action(id))).thenReturn(true);
        assertThat(cards.holding(browser(OWNER), STARTED, null)).isFalse();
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
            Clock.fixed(NOW, ZoneOffset.UTC), cardKeys());

        assertThat(cards.holding(browser(OWNER), STARTED, null)).as("띄운 지 11분이고 요청이 없는 카드").isFalse();

        when(auths.humanActivityAt(browser(OWNER), id)).thenReturn(Optional.of(NOW.minus(Duration.ofMinutes(2))));
        assertThat(cards.holding(browser(OWNER), STARTED, null)).as("2분 전에 카드에서 요청을 보냄").isTrue();
    }
}
