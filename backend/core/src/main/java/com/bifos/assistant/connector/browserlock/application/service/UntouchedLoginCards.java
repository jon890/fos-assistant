package com.bifos.assistant.connector.browserlock.application.service;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.browserlock.application.ConnectorBrowserHumanCards;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 비서가 대화에 띄웠고 아무도 손대지 않은 로그인 카드가 새 부탁에 브라우저 자리를 내준다(docs/features/browser/browser-lock/design.md 의 「새 부탁이 거두는 로그인
 * 카드」). 손댔는지는 카드 요청 시각, 원격 화면의 입력 시각, 카드 로그인의 진행 기록으로 본다. 결제, 플러그인, 간편인증 카드와 하위 작업이 기다리는 카드는 내주지 않는다.
 *
 * <p>앞 카드는 새 카드가 뜨거나 그 사이트의 로그인이 확인된 뒤에 닫는다. 먼저 닫으면 새 화면을 열지 못했을 때 사용자가 로그인할 카드가 없어진다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UntouchedLoginCards implements EarlierLoginCards {

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final AgentExecutionRepository executions;
    private final ChatMessageRepository messages;
    private final UnattendedOrigins unattended;
    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks work;
    private final BrowserHumanCharge charge;
    private final ReloginGate gate;
    private final CardLoginFinish loginFinish;
    private final CardBrowserKeys keys;
    private final ConnectorActionBodies bodies;
    private final ConnectorHandoffs closer;
    private final BrowserTurns turns;
    private final YieldedLoginCards yields;
    private final BackgroundTasks tasks;


    @Override
    public boolean yieldTo(AgentExecution asker) {
        // 카드 요청이나 원격 화면의 입력이 도는 동안은 들어오지 못한다. 두 답이 함께 청해도 하나만 지나간다
        if (asker.conversationId() == null || !gate.enterExpiry(asker.userId())) {
            return false;
        }
        try {
            List<ConnectorAction> cards = yieldable(asker);
            // 화면이 다른 일에 넘어갔다고 적지 않고 자리만 물려받는다. 적으면 앞 카드가 자리를 되찾지 못한다
            if (cards.isEmpty() || !turns.takeOver(asker.userId(), keys.of(cards.getFirst()).work(), BrowserTurnKeys.of(asker), asker.conversationId())) {
                return false;
            }
            cards.forEach(card -> {
                yields.yieldTo(card, asker);
                loginFinish.setAside(card.publicId());
            });
            turns.refresh(asker.userId());
            log.info("login cards yielded executionId={} cards={}", asker.id(), cards.size());
            return true;
        } finally {
            gate.leaveExpiry(asker.userId());
        }
    }


    /** 브라우저를 막은 카드다. 하나라도 내줄 수 없으면 비어 있다. */
    private List<ConnectorAction> yieldable(AgentExecution asker) {
        HumanCharge current = charge.read(asker.userId());
        if (!current.human() || current.startedAt() == null) {
            return List.of();
        }
        List<ConnectorAction> holding = handoffs.findOpenHandoffsSince(asker.userId(), current.startedAt()).stream()
            .filter(card -> humanCards.charges(card, current.startedAt(), current.activeAt())).toList();
        return holding.stream().allMatch(card -> own(card, asker) && askedAfter(card, asker) && untouched(card, current.activeAt())) ? holding : List.of();
    }


    /** 이 대화의 앞 답이 직접 띄운 로그인이나 사이트 연결 카드이고, 그 카드를 기다리는 하위 작업이 없는가. */
    private boolean own(ConnectorAction card, AgentExecution asker) {
        return card.handoff().need() == HandoffNeed.LOGIN && card.status() == null && card.loginDispatch() == null && ControlPlaneActions.owns(card)
            && (ControlPlaneActions.BROWSER_LOGIN.equals(card.toolName()) || ControlPlaneActions.SERVICE_CONNECT.equals(card.toolName()) && !plugin(card))
            && asker.conversationId().equals(card.conversationId())
            && executions.findById(card.originExecutionId())
                .filter(origin -> origin.subtaskId() == null && !origin.treeRootId().equals(asker.treeRootId())).isPresent()
            && subtasks.loginFollowers(card.userId(), card.publicId(), card.originExecutionId()).isEmpty();
    }


    private boolean plugin(ConnectorAction card) {
        card.attachOpener(bodies);
        return ServiceConnectArgs.of(card).filter(args -> !args.forPlugin()).isEmpty();
    }


    /** 사용자가 카드가 뜬 뒤에 새로 보낸 글로 시작한 답인가. 카드를 마쳐 이어 가는 답과 예약 작업, 카드보다 먼저 보낸 글의 답은 아니다. */
    private boolean askedAfter(ConnectorAction card, AgentExecution asker) {
        return asker.questionMessageId() != null && !asker.unattended() && !unattended.fromUnattendedWork(asker.id())
            && messages.findById(asker.questionMessageId())
                .filter(message -> message.continuedExecutionIds().isEmpty() && message.createdAt().isAfter(card.handoff().at())).isPresent();
    }


    /** 사용자가 카드에 값을 내거나 단추를 누르거나 화면을 연 적이 없는가. 사이트가 막은 카드는 다시 시도하지 않게 남긴다. */
    private boolean untouched(ConnectorAction card, Instant screenActiveAt) {
        var browser = keys.of(card);
        return card.loginActivityAt().equals(card.handoff().at())
            && (screenActiveAt == null || screenActiveAt.isBefore(card.handoff().at()))
            && !loginFinish.inProgress(browser, card.publicId()) && !loginFinish.loggedIn(browser, card.publicId())
            && !loginFinish.siteBlocked(browser, card.publicId());
    }


    /** 자리를 받은 답이 새 로그인 카드나 간편인증 카드를 띄웠으면 앞 카드를 닫는다. 같은 사이트의 카드는 새 카드를 적을 때 이미 닫혔다. */
    @EventListener
    public void onActionChanged(ConnectorActionChanged event) {
        // 커밋 뒤의 사건이라 이 자리에서는 새 트랜잭션을 열지 못한다
        tasks.start("yielded-login-card-close", () -> {
            try {
                replaced(event.actionId());
            } catch (RuntimeException ex) {
                log.warn("yielded login card close failed kind={}", ex.getClass().getSimpleName());
            }
        });
    }


    private void replaced(UUID opened) {
        handoffs.findByPublicId(opened)
            .filter(card -> card.handoff() != null && card.handoff().need() != null && card.handoff().need().signIn() && card.handoff().closedAt() == null
                && card.originExecutionId() != null)
            .ifPresent(card -> executions.findById(card.originExecutionId())
                .ifPresent(origin -> yields.takenBy(card.userId(), origin.treeRootId()).stream()
                    .filter(earlier -> !earlier.publicId().equals(opened)).forEach(earlier -> close(earlier, opened))));
    }


    @Override
    public void signedIn(AgentExecution taker, String site) {
        for (ConnectorAction card : yields.takenBy(taker.userId(), taker.treeRootId())) {
            card.attachOpener(bodies);
            if (ServiceConnectArgs.loginSiteOf(card).filter(each -> LoginSites.key(each).equals(LoginSites.key(site))).isPresent()) {
                close(card, null);
            }
        }
    }


    /** 앞 카드를 닫는다. 그사이 사용자가 그 카드를 썼으면 요청 시각이 달라져 닫지 않는다. */
    private void close(ConnectorAction card, UUID replacement) {
        boolean closed = work.locked(card.userId(), now -> handoffs.closeLogin(card.id(), card.userId(), card.loginActivityAt(), now,
            HandoffOutcome.SUPERSEDED, replacement) == 1 && closer.finishClosed(card, false, HandoffOutcome.SUPERSEDED));
        if (closed) {
            yields.takeBack(card.publicId());
            loginFinish.release(card.publicId(), false);
            turns.refresh(card.userId());
        }
    }
}
