package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브라우저 차례 줄의 열쇠가 아직 브라우저를 쓰는지 하위 작업 상태, 실행, 열린 넘기기로 답한다(docs/features/browser/browser-lock/design.md 의 「차례
 * 줄의 바뀜」 의 열쇠의 상태).
 *
 * <p>하위 작업은 실행 중, 차례 대기, 브라우저 대기면 쓰는 중이다. 멈췄으면 그 하위 작업의 열린 카드를 보고, 사람 차지를 만드는 카드면 {@code HANDED},
 * 사람 차지를 만들지 않는 카드만 있으면 {@code PARKED}, 카드가 없으면(질문이나 승인을 기다린다) {@code IDLE} 이다. 하위 작업이 아닌 실행은 트리에서
 * 하위 작업 밖의 실행이 돌면 쓰는 중이고, 끝났으면 같은 규칙으로 그 트리의 열린 카드를 보며 카드가 없으면 끝났다. 서비스를 부르지 않고 저장소만 읽어 넘기기와
 * 다시 실행 쪽 빈과 서로 기대지 않는다. 승인한 실행의 열쇠는 그 승인이 줄에서 기다리거나 실행 중이면 쓰는 중이고 아니면 끝났다. 승인 줄은 차례 줄에 기대므로 늦게
 * 받는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserTurnHolders implements BrowserTurnHolders {

    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final ObjectProvider<BrowserQueuedApprovals> approvals;

    private final ConnectorActionRepository actions;
    private final ObjectProvider<SubtaskOfferWaits> offers;
    private final DelegatedAskRepository asks;
    private final ConnectorCatalogCache catalog;


    @Override
    @Transactional(readOnly = true)
    public Optional<String> approvalOrigin(Long userId, String key) {
        return BrowserTurnKeys.actionId(key).flatMap(actions::findByPublicId).filter(action -> userId.equals(action.userId()))
            .map(ConnectorAction::originExecutionId)
            .or(() -> BrowserTurnKeys.offerId(key).flatMap(id -> offers.getObject().checkoutOrigin(userId, id)))
            .flatMap(executions::findById).filter(execution -> userId.equals(execution.userId())).map(BrowserTurnKeys::of);
    }


    @Override
    @Transactional(readOnly = true)
    public Optional<HandoffSeat> handoffSeat(Long userId, HumanCharge charge) {
        if (!charge.human() || charge.taken() || charge.startedAt() == null) {
            return Optional.empty();
        }
        return handoffs.findOpenHandoffsSince(userId, charge.startedAt()).stream()
            .filter(card -> humanCards.charges(card, charge.startedAt(), charge.activeAt()))
            .findFirst().map(card -> {
                String key = Optional.ofNullable(card.originExecutionId()).flatMap(executions::findById)
                    .map(BrowserTurnKeys::of).orElseGet(() -> BrowserTurnKeys.action(card.publicId()));
                return new HandoffSeat(key, card.conversationId(), card.handoff().at());
            });
    }


    @Override
    @Transactional(readOnly = true)
    public HolderState state(Long userId, String key, HumanCharge charge) {
        if (BrowserTurnKeys.approval(key)) {
            return approvals.getObject().active(userId, key) ? HolderState.ACTIVE : HolderState.GONE;
        }
        Optional<Long> subtaskId = BrowserTurnKeys.subtaskId(key);
        if (subtaskId.isPresent()) {
            return subtaskState(userId, subtaskId.get(), charge);
        }
        return BrowserTurnKeys.rootId(key).map(rootId -> turnState(userId, rootId, charge)).orElse(HolderState.GONE);
    }


    private HolderState subtaskState(Long userId, Long subtaskId, HumanCharge charge) {
        DelegatedSubtask row = subtasks.findById(subtaskId).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
        if (row == null) {
            return HolderState.GONE;
        }
        return switch (row.status()) {
            case WAITING, RUNNING, BROWSER_WAIT -> HolderState.ACTIVE;
            case PAUSED -> cardState(handoffs.findOpenOfSubtask(subtaskId), charge, pending(userId, subtaskId, null, charge) ? HolderState.HOLDING : HolderState.IDLE);
            // 시작하지 않은 계획 줄은 브라우저 차례를 쥐지 않는다(docs/features/agent/plan-preview/design.md 의 「계획 저장」)
            case SUCCEEDED, FAILED, SKIPPED, LOGIN_EXPIRED, STOPPED, PLANNED, UNSTARTED -> HolderState.GONE;
        };
    }


    private HolderState turnState(Long userId, Long rootId, HumanCharge charge) {
        if (executions.existsRunningInTree(userId, rootId)) {
            return HolderState.ACTIVE;
        }
        return cardState(handoffs.findOpenInTree(rootId), charge, pending(userId, null, rootId, charge) ? HolderState.HOLDING : HolderState.GONE);
    }


    private boolean pending(Long userId, Long subtaskId, Long rootId, HumanCharge charge) {
        if (charge.startedAt() == null) {
            return false;
        }
        return asks.hasOpenForBrowser(userId, subtaskId, rootId, charge.startedAt())
            || handoffs.findBrowserApprovalCandidates(userId, subtaskId, rootId, charge.startedAt()).stream()
                .anyMatch(action -> BrowserApprovalCards.usesBrowser(action, catalog))
            || offers.getObject().waitingForPayment(userId, subtaskId, rootId, charge.startedAt());
    }


    /** 그 일의 열린 카드로 정한다. 사람 차지를 만드는 카드가 있으면 {@code HANDED}, 카드만 있으면 {@code PARKED}, 없으면 {@code none} 이다. */
    private HolderState cardState(List<ConnectorAction> cards, HumanCharge charge, HolderState none) {
        if (cards.isEmpty()) {
            return none;
        }
        return cards.stream().anyMatch(card -> handed(card, charge)) ? HolderState.HANDED : HolderState.PARKED;
    }


    /** 그 카드가 지금 사람 차지를 만드는가. 지금 가져오기 뒤에 생긴 사람이 쓰는 중 카드도 그 가져오기가 만든 것이라 든다. */
    private boolean handed(ConnectorAction card, HumanCharge charge) {
        if (card.handoff().need() == HandoffNeed.HUMAN_BROWSER) {
            return charge.takenAt() != null && card.handoff().at() != null && !card.handoff().at().isBefore(charge.takenAt());
        }
        return charge.startedAt() != null && humanCards.charges(card, charge.startedAt(), charge.activeAt());
    }
}
