package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.connector.action.application.AssistantLogins;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 승인한 주문서 채우기가 로그인 화면에서 멈추면 비서에게 넘기거나 로그인 카드를 띄운다(docs/features/browser/assistant-login/design.md 의 "다른 입구"). 비서가 저장한
 * 로그인으로 해 볼 수 있으면 넘기기를 닫고 이어 가는 실행을 연다. 비서가 로그인한 뒤 같은 승인을 이어 가고, 금액은 이어 갈 때 다시 확인한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutLogins {

    /** 비서에게만 주는 글이다. 하위 작업을 다시 실행할 때도 같은 글을 준다. */
    static final String LOGIN_NEEDED = "[로그인 필요] 승인한 주문서를 여는 중에 로그인 화면에서 멈췄다. " + BrowserLoginRequests.USE_SAVED
        + " 로그인한 뒤 approval_resume 을 한 번 불러 같은 승인을 이어 간다. 새로 승인받지 않는다.";

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final AssistantLogins logins;
    private final HandoffLoginContinuation continuation;
    private final AppUserRepository users;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final BackgroundTasks tasks;
    private final CardBrowserKeys keys;


    /** 커밋 뒤 단계에서는 끝난 트랜잭션이 아직 묶여 있어 저장이 남지 않는다. 새 스레드에서 한다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStopped(CheckoutLoginStopped event) {
        try {
            tasks.start("checkout-login-" + event.actionId(), () -> run(event.actionId(), event.redeliver()));
        } catch (RuntimeException ex) {
            log.warn("checkout login start failed kind={}", ex.getClass().getSimpleName());
        }
    }


    void run(UUID actionId, boolean redeliver) {
        try {
            waiting(actionId).ifPresent(action -> {
                if (!logins.stopped(keys.of(action), action.originExecutionId(), action.handoff().tab()) || !toAssistant(action, redeliver)) {
                    waiting(actionId).ifPresent(open -> handoffs.announceCheckout(open, redeliver));
                }
            });
        } catch (RuntimeException ex) {
            log.warn("checkout login handling failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 비서에게 넘겼으면 참이다. 넘기지 못했으면 넘기기가 열린 채라 부르는 쪽이 카드를 띄운다. */
    private boolean toAssistant(ConnectorAction action, boolean redeliver) {
        if (subtaskExecutions.findSubtaskId(action.originExecutionId()) != null) {
            // 닫기 사건을 받은 쪽이 같은 하위 작업을 다시 실행하며 LOGIN_NEEDED 를 준다
            return handoffs.close(action, false, HandoffOutcome.SUPERSEDED);
        }
        Optional<CurrentUser> owner = users.findById(action.userId())
            .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()));
        if (owner.isEmpty()) {
            return false;
        }
        try {
            return continuation.resumeWhenIdle(new LoginContinuationRequest(owner.get(), action.conversationId(), action.originExecutionId(), LOGIN_NEEDED,
                () -> handoffs.close(action, false, HandoffOutcome.SUPERSEDED)),
                () -> waiting(action.publicId()).ifPresent(open -> handoffs.announceCheckout(open, redeliver)));
        } catch (RuntimeException ex) {
            log.warn("checkout login continuation failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 아직 기다리고 로그인 넘기기가 열린 줄이다. */
    private Optional<ConnectorAction> waiting(UUID actionId) {
        return actions.findByPublicId(actionId)
            .filter(found -> found.status() == ActionStatus.WAITING && found.handoff() != null
                && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().closedAt() == null);
    }
}
