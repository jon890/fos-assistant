package com.bifos.assistant.connector.browserlock.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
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
import java.util.Optional;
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
    private final HandoffSiteNames siteNames = mock(HandoffSiteNames.class);
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final ConversationWaitingCards cards = new ConversationWaitingCards(handoffs, actions, mock(SubtaskOfferWaits.class), humanCards,
        mock(ConnectorBrowserOwnerLabels.class), siteNames, mock(CardBrowserKeys.class), charge, mock(BrowserTurns.class), Clock.fixed(NOW, ZoneOffset.UTC));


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
