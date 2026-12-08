package com.bifos.assistant.connector.browserlock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/** Control Plane 이 저장 로그인으로 다시 로그인하는 동안 그 로그인 카드가 사람 차지를 만들지 않는지 본다. 사람이 로그인하는 것이 아니기 때문이다. */
class ConnectorBrowserHumanCardsReloginTest {
    private static final Long OWNER = 7L;
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(1));

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final HandoffRelogins relogins = mock(HandoffRelogins.class);


    @Test
    @DisplayName("열린 로그인 카드는 사람 차지이지만, 그 카드의 저장 로그인 다시 로그인이 도는 동안은 사람 차지가 아니다")
    @SuppressWarnings("unchecked")
    void reloggingCardDoesNotCharge() {
        UUID id = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.publicId()).thenReturn(id);
        when(card.userId()).thenReturn(OWNER);
        when(card.conversationId()).thenReturn(30L);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", NOW.minusSeconds(30)));
        when(handoffs.findOpenHandoffsSince(OWNER, STARTED)).thenReturn(List.of(card));
        ObjectProvider<HandoffRelogins> reloginProvider = mock(ObjectProvider.class);
        when(reloginProvider.getIfAvailable()).thenReturn(relogins);
        ConnectorBrowserHumanCards cards = new ConnectorBrowserHumanCards(mock(ConnectorActionRepository.class), handoffs,
            mock(ObjectProvider.class), reloginProvider, mock(ApplicationEventPublisher.class), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(cards.holding(OWNER, STARTED, null)).isTrue();

        when(relogins.running(id)).thenReturn(true);
        assertThat(cards.holding(OWNER, STARTED, null)).isFalse();
    }
}
