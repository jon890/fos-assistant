package com.bifos.assistant.connector.browserlock.application.service;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * 비서가 대화에 띄웠고 아무도 손대지 않은 로그인 카드를 새 부탁이 거둔다(docs/features/browser/browser-lock/design.md 의 「새 부탁이 거두는 로그인 카드」). 손댔는지는
 * 카드 요청 시각, 원격 화면의 입력 시각, 카드 로그인의 진행 기록으로 본다. 결제, 플러그인, 서비스 연결, 간편인증 카드와 하위 작업이 기다리는 카드는 거두지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UntouchedLoginCards implements EarlierLoginCards {

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final AgentExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks work;
    private final BrowserHumanCharge charge;
    private final ReloginGate gate;
    private final CardLoginFinish loginFinish;
    private final CardBrowserKeys keys;
    private final ConnectorHandoffs closer;
    private final BrowserTurns turns;


    @Override
    public boolean withdraw(AgentExecution asker) {
        // 카드 요청이나 원격 화면의 입력이 도는 동안은 들어오지 못한다
        if (asker.conversationId() == null || !gate.enterExpiry(asker.userId())) {
            return false;
        }
        try {
            List<ConnectorAction> cards = work.locked(asker.userId(), now -> close(asker, now));
            // 진행 기록을 지금 끝낸다. 예약된 끝내기를 기다리면 새 답이 다시 쓰는 화면을 뒤늦게 정리한다
            cards.forEach(card -> loginFinish.release(card.publicId(), false));
            if (!cards.isEmpty()) {
                turns.refresh(asker.userId());
            }
            return !cards.isEmpty();
        } catch (OptimisticLockingFailureException ex) {
            // 그 사이 카드가 바뀌었다. 지금처럼 기다린다
            log.info("login card kept for new request executionId={}", asker.id());
            return false;
        } finally {
            gate.leaveExpiry(asker.userId());
        }
    }


    /** 브라우저를 막은 카드를 모두 닫는다. 하나라도 거둘 수 없으면 그대로 둔다. */
    private List<ConnectorAction> close(AgentExecution asker, Instant now) {
        HumanCharge current = charge.read(asker.userId());
        if (!current.human() || current.startedAt() == null) {
            return List.of();
        }
        List<ConnectorAction> holding = handoffs.findOpenHandoffsSince(asker.userId(), current.startedAt()).stream()
            .filter(card -> humanCards.charges(card, current.startedAt(), current.activeAt())).toList();
        if (!holding.stream().allMatch(card -> own(card, asker) && untouched(card, current.activeAt()))) {
            return List.of();
        }
        for (ConnectorAction card : holding) {
            if (handoffs.closeLogin(card.id(), card.userId(), card.loginActivityAt(), now, HandoffOutcome.SUPERSEDED, null) != 1) {
                throw new OptimisticLockingFailureException("로그인 카드가 바뀌었다");
            }
            // 새 답이 그 화면에서 다른 방법을 고를 수 있어 탭은 닫지 않는다
            closer.finishClosed(card, false, HandoffOutcome.SUPERSEDED);
        }
        return holding;
    }


    /** 이 대화의 앞 답이 직접 띄운 로그인 카드이고, 그 카드를 기다리는 하위 작업이 없는가. */
    private boolean own(ConnectorAction card, AgentExecution asker) {
        return card.handoff().need() == HandoffNeed.LOGIN && card.status() == null && card.loginDispatch() == null && ControlPlaneActions.owns(card)
            && ControlPlaneActions.BROWSER_LOGIN.equals(card.toolName()) && asker.conversationId().equals(card.conversationId())
            && executions.findById(card.originExecutionId())
                .filter(origin -> origin.subtaskId() == null && !origin.treeRootId().equals(asker.treeRootId())).isPresent()
            && subtasks.loginFollowers(card.userId(), card.publicId(), card.originExecutionId()).isEmpty();
    }


    /** 사용자가 카드에 값을 내거나 단추를 누르거나 화면을 연 적이 없는가. 사이트가 막은 카드는 다시 시도하지 않게 남긴다. */
    private boolean untouched(ConnectorAction card, Instant screenActiveAt) {
        var browser = keys.of(card);
        return card.loginActivityAt().equals(card.handoff().at())
            && (screenActiveAt == null || screenActiveAt.isBefore(card.handoff().at()))
            && !loginFinish.inProgress(browser, card.publicId()) && !loginFinish.loggedIn(browser, card.publicId())
            && !loginFinish.siteBlocked(browser, card.publicId());
    }
}
