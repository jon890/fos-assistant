package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.application.dto.ScreenCard;
import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 열린 넘기기 카드로 원격 화면을 열게 한다. 서비스 연결 카드는 브라우저를 넘기지 않아 화면이 없다. */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserScreenCards implements BrowserScreenCards {

    private final ConnectorHandoffRepository handoffs;
    private final CardBrowserKeys keys;


    @Override
    @Transactional(readOnly = true)
    public Optional<ScreenCard> find(Long userId, UUID handoffId) {
        return handoffs.findByPublicId(handoffId)
            .filter(card -> Objects.equals(card.userId(), userId) && card.handoff() != null && card.handoff().at() != null)
            .filter(card -> card.handoff().closedAt() == null && card.handoff().need() != null && card.handoff().need() != HandoffNeed.CONNECTION)
            .map(card -> new ScreenCard(keys.of(card), card.handoff().at()));
    }
}
