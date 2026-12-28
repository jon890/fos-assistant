package com.bifos.assistant.connector.browserlock.application.service;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserOwnerLabels;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard.Kind;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingCards;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 대화에서 사용자를 기다리는 카드를 넘기기, 승인, 상품 카드에서 읽는다(docs/features/browser/browser-lock/design.md 의 「이 대화에 남은 카드(REQ19)」).
 *
 * <p>모두 그 사용자의 그 대화의 줄만 읽는다. 사이트 이름이 탭 주소를 읽을 수 있어 트랜잭션을 열지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ConversationWaitingCards implements WaitingCards {

    static final String PICK = "상품 고르기와 결제";

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorActionRepository actions;
    private final SubtaskOfferWaits offers;
    private final ConnectorBrowserHumanCards humanCards;
    private final ConnectorBrowserOwnerLabels labels;
    private final HandoffSiteNames siteNames;
    private final CardBrowserKeys keys;
    private final BrowserHumanCharge charge;
    private final BrowserTurns turns;
    private final Clock clock;


    @Override
    public List<WaitingCard> open(Long userId, Long conversationId) {
        HumanCharge human = charge.cached(userId);
        String blocker = human.human() ? null : turns.blocking(userId).orElse(null);
        List<WaitingCard> found = new ArrayList<>();
        Set<Long> handed = new HashSet<>();
        for (ConnectorAction card : handoffs.findOpen(conversationId, userId)) {
            handed.add(card.id());
            boolean holds = human.human() && human.startedAt() != null && humanCards.charges(card, human.startedAt(), human.activeAt());
            found.add(card(Kind.HANDOFF, siteNames.shown(card) + " " + card.handoff().need().label(), card.handoff().at(), holds));
        }
        Instant now = clock.instant();
        for (ConnectorAction card : actions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, userId, ActionStatus.PENDING)) {
            if (!handed.contains(card.id()) && (card.expiresAt() == null || card.expiresAt().isAfter(now))) {
                found.add(card(Kind.APPROVAL, labels.approvalTitle(card), card.createdAt(), holds(userId, card.originExecutionId(), blocker)));
            }
        }
        offers.waitingOf(userId, conversationId)
            .forEach(offer -> found.add(card(Kind.PURCHASE_CHOICE, PICK, offer.createdAt(), holds(userId, offer.originExecutionId(), blocker))));
        return List.copyOf(found);
    }


    /** 그 카드를 띄운 일이 지금 브라우저를 쥐었거나 자리를 맡아 두었는가. */
    private boolean holds(Long userId, Long originExecutionId, String blocker) {
        return blocker != null && keys.ofExecution(userId, originExecutionId).filter(key -> blocker.equals(key.work())).isPresent();
    }


    private static WaitingCard card(Kind kind, String name, Instant since, boolean holdsBrowser) {
        return new WaitingCard(kind, ExternalData.wrap(name), since, holdsBrowser);
    }
}
