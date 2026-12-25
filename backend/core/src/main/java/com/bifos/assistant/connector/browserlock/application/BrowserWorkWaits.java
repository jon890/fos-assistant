package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.port.UnfinishedPayments;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 일이 그 브라우저 화면을 두고 사람의 답을 기다리는지 답한다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」). 자리를 지킬지와 자동
 * 중지를 미룰지가 함께 쓴다.
 *
 * <p>기다림은 닫지 않은 넘기기 카드, 화면을 쓰는 승인, 비서가 올린 질문, 결제 승인을 기다리는 주문서와 아직 비서에게 전하지 않은 승인 결과다. 원래 실행 트리와 그
 * 일의 브라우저를 이어 쓰는 트리를 모두 본다. 카탈로그를 읽지 못한 플러그인의 승인은 기다림으로 센다. 잘못 세어도 {@code wait-hold-timeout} 뒤에는 자리를 비운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserWorkWaits implements BrowserWaitDemand {

    private final AgentExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;
    private final DelegatedAskRepository asks;
    private final ObjectProvider<SubtaskOfferWaits> offers;
    private final ObjectProvider<UnfinishedPayments> payments;
    private final ConnectorCatalogCache catalog;
    private final CardBrowserKeys keys;
    private final Clock clock;


    /** 그 일의 실행 트리들의 루트다. 하위 작업이면 그 브라우저를 이어 쓰는 비서 트리만 든다. */
    List<Long> roots(BrowserKey browserKey) {
        List<Long> roots = new ArrayList<>();
        BrowserTurnKeys.rootId(browserKey.work()).ifPresent(roots::add);
        roots.addAll(executions.findRootsContinuing(browserKey.userId(), browserKey.work()));
        return roots;
    }


    @Override
    @Transactional(readOnly = true)
    public boolean waiting(BrowserKey browserKey, Instant since) {
        Optional<Long> subtaskId = BrowserTurnKeys.subtaskId(browserKey.work());
        if (subtaskId.isPresent() && (!handoffs.findOpenOfSubtask(subtaskId.get()).isEmpty() || pending(browserKey.userId(), subtaskId.get(), null, since))) {
            return true;
        }
        return roots(browserKey).stream()
            .anyMatch(root -> !handoffs.findOpenInTree(root).isEmpty() || pending(browserKey.userId(), null, root, since))
            || since != null && purchasing(browserKey, since);
    }


    @Override
    @Transactional(readOnly = true)
    public boolean handoffOpen(BrowserKey browserKey, Instant since) {
        return handoffs.findOpenHandoffsSince(browserKey.userId(), since).stream().anyMatch(card -> keys.of(card).equals(browserKey));
    }


    /** 지금 켜진 화면에서 나온 질문과 승인만 센다. 앞서 켠 화면의 것은 이어 갈 화면이 없다. */
    private boolean pending(Long userId, Long subtaskId, Long rootId, Instant since) {
        return since != null && (asks.hasOpenForBrowser(userId, subtaskId, rootId, since)
            || handoffs.findBrowserApprovalCandidates(userId, subtaskId, rootId, since).stream().anyMatch(this::waitsOnScreen));
    }


    /** 이 일이 띄운 구매 카드를 사람이 아직 정하지 않았거나, 이 일의 결제가 끝나지 않았거나 결과를 모르는가. */
    private boolean purchasing(BrowserKey browserKey, Instant since) {
        return offers.getObject().waitingForPerson(browserKey.userId(), since,
            origin -> keys.ofExecution(browserKey.userId(), origin).filter(browserKey::equals).isPresent())
            || payments.getObject().unfinishedSince(browserKey.userId(), since, card -> browserKey.equals(keys.of(card)));
    }


    private boolean waitsOnScreen(ConnectorAction action) {
        if (action.status() == ActionStatus.PENDING && action.expiresAt() != null && !action.expiresAt().isAfter(clock.instant())) {
            return false;
        }
        try {
            return BrowserApprovalCards.usesBrowser(action, catalog);
        } catch (RuntimeException ex) {
            // 예외 메시지에는 원격 응답이 섞일 수 있어 종류만 남긴다
            log.warn("connector {} catalog read failed: {}", action.connectorId(), ex.getClass().getSimpleName());
            return true;
        }
    }
}
