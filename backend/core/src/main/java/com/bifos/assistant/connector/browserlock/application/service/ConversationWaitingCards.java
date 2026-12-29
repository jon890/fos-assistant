package com.bifos.assistant.connector.browserlock.application.service;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.browserlock.application.BrowserApprovalCards;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserOwnerLabels;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard.Kind;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingCards;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 대화에서 사용자를 기다리는 카드를 넘기기, 승인, 상품 카드에서 읽는다(docs/features/browser/browser-lock/design.md 의 「이 대화에 남은 카드(REQ19)」).
 *
 * <p>사람이 할 일이 남았는지는 맡긴 일 카드와 같은 판정({@link TaskActionRow#needsAction})으로 고른다. 모두 그 사용자의 그 대화의 줄만 읽는다. 사이트 이름이 탭 주소를 읽을 수 있어 트랜잭션을 열지 않는다.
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
    private final ConnectorCatalogCache catalog;
    private final Clock clock;


    @Override
    public List<WaitingCard> open(Long userId, Long conversationId) {
        HumanCharge human = charge.cached(userId);
        Instant now = clock.instant();
        List<WaitingCard> found = new ArrayList<>();
        handoffs.findTaskRows(userId, conversationId).stream().filter(TaskActionRow::needsAction)
            .flatMap(row -> actions.findByPublicId(row.publicId()).stream().flatMap(card -> waiting(row, card, human, now).stream()))
            .forEach(found::add);
        offers.waitingOf(userId, conversationId)
            .forEach(offer -> found.add(card(Kind.PURCHASE_CHOICE, PICK, offer.createdAt(),
                human.startedAt() != null && offers.holdsSheet(offer, human.startedAt()) && holds(userId, offer.originExecutionId(), human))));
        return List.copyOf(found);
    }


    /** 사람이 할 일이 남은 줄의 카드다. 비서가 이어 하는 넘기기와 만료 처리를 기다리는 승인은 사람이 할 것이 없어 비운다. */
    private Optional<WaitingCard> waiting(TaskActionRow row, ConnectorAction card, HumanCharge human, Instant now) {
        if (row.openHandoff()) {
            if (humanCards.assistantContinues(card)) {
                return Optional.empty();
            }
            boolean holds = human.human() && human.startedAt() != null && humanCards.charges(card, human.startedAt(), human.activeAt());
            return Optional.of(card(Kind.HANDOFF, siteNames.shown(card) + " " + row.need().label(), row.handoffAt(), holds));
        }
        if (row.status() == ActionStatus.PENDING && card.expiresAt() != null && !card.expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        Kind kind = row.status() == ActionStatus.UNKNOWN ? Kind.RESULT_CHECK : Kind.APPROVAL;
        boolean holds = kind == Kind.APPROVAL && holdsApproval(card, human);
        return Optional.of(card(kind, labels.approvalTitle(card), card.createdAt(), holds));
    }


    /** 차례 판정과 같이 지금 화면을 켠 뒤에 만든 승인만 센다. */
    private boolean holdsApproval(ConnectorAction card, HumanCharge human) {
        return BrowserApprovalCards.usesBrowser(card, catalog)
            && keys.ofExecution(card.userId(), card.originExecutionId()).filter(key -> {
                // 사람 차지와 화면을 켠 시각은 그 일이 쓰는 자리의 것만 본다. 다른 자리의 판정은 섞지 않는다.
                HumanCharge seat = human.seats().isEmpty() ? human : human.seat(turns.seat(key).no());
                return !seat.human() && seat.startedAt() != null && !card.createdAt().isBefore(seat.startedAt()) && holdsOwnSeat(key);
            }).isPresent();
    }


    /** 그 카드를 띄운 일이 지금 제 자리의 브라우저를 쥐었거나 자리를 맡아 두었는가. */
    private boolean holds(Long userId, Long originExecutionId, HumanCharge human) {
        return !human.human() && keys.ofExecution(userId, originExecutionId).filter(this::holdsOwnSeat).isPresent();
    }


    private boolean holdsOwnSeat(BrowserKey key) {
        return turns.blocking(key.userId(), key.work()).filter(key.work()::equals).isPresent();
    }


    private static WaitingCard card(Kind kind, String name, Instant since, boolean holdsBrowser) {
        return new WaitingCard(kind, ExternalData.wrap(name), since, holdsBrowser);
    }
}
