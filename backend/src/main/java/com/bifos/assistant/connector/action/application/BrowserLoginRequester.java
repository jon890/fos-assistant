package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 에이전트 브라우저 도구가 만난 로그인 화면을 Control Plane 동작 줄의 {@code LOGIN} 넘기기로 적는다(docs/features/browser/in-chat-login/design.md 의
 * 「PR1 에이전트 도구의 로그인 신호」). 승인 카드가 아니라 통과한 줄에 넘기기만 적어, 웹은 플러그인의 {@code need: login} 과 같은 로그인 카드를 그린다.
 * 넘기기 칸은 화면 조작의 사람 몫 멈춤처럼 같은 트랜잭션이 직접 적는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BrowserLoginRequester implements BrowserLoginRequests {

    /** 줄의 판정이다. 승인 없이 지난 줄이고 상시 허락과 대화 허락이 없다. */
    static final ToolPolicyDecision DECISION = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE);
    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;
    private final TransactionTemplate transactions;


    /**
     * {@inheritDoc}
     *
     * <p>줄을 적기 전에 저장한 로그인으로 다시 로그인한다(in-chat-login 설계 「PR3 같은 실행 안에서 이어 가기」 의 에이전트 도구, 설계 DECISION11). 마치면 줄을
     * 적지 않고 대화에 알림 줄을 남긴 뒤 탭을 새로 고친다. 끝나지 않았으면 줄을 적고 카드가 남은 로그인 탭을 이어받는다. CDP 를 부르므로 트랜잭션 밖에서 돈다.
     */
    @Override
    public String requestLogin(CurrentUser user, Long originExecutionId, String tabId) {
        var origin = executions.findById(originExecutionId)
            .orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN, "no origin execution"));
        if (origin.conversationId() == null) {
            return NO_CONVERSATION;
        }
        String target = ControlPlaneActions.BROWSER_LOGIN + ":" + user.id() + ":" + originExecutionId + ":" + tabId;
        String dedupeKey = Sha256.hex("fos-control-plane:" + target);
        Optional<ConnectorAction> existing = actions.findByDedupeKey(dedupeKey);
        if (existing.isPresent()) {
            ActionHandoff handoff = existing.get().handoff();
            return handoff != null && handoff.closedAt() == null ? REQUESTED : CLOSED;
        }
        Relogin result = relogin.attempt(user.id(), tabId, originExecutionId);
        if (result.done()) {
            try {
                conversations.post(origin.conversationId(), "저장한 로그인으로 " + LoginSites.name(result.site()) + "에 다시 로그인했어요.");
            } catch (RuntimeException ex) {
                // 알림 줄을 남기지 못해도 다시 로그인은 끝났다. 같은 탭을 다시 읽게 한다
                log.warn("relogin notice failed kind={}", ex.getClass().getSimpleName());
            }
            relogin.reload(user.id(), tabId);
            return RELOGGED;
        }
        alerts.blocked(user.id(), result);
        ConnectorAction written;
        try {
            written = transactions.execute(status -> write(user, origin, dedupeKey, tabId));
        } catch (RuntimeException ex) {
            relogin.discard(user.id(), result);
            throw ex;
        }
        logins.adopt(written.publicId(), user.id(), result);
        return REQUESTED;
    }


    private ConnectorAction write(CurrentUser user, AgentExecution origin, String dedupeKey, String tabId) {
        Instant now = clock.instant();
        ConnectorAction action = ConnectorAction.decided(user.id(), ControlPlaneActions.CONNECTOR_ID, origin.agentId(), origin,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN), ControlPlaneActions.BROWSER_LOGIN, DECISION, true, dedupeKey,
            Sha256.hex(tabId), now);
        action.handOff(ActionHandoff.open(HandoffNeed.LOGIN, tabId, now));
        actions.saveAndFlush(action);
        conversations.publicIdOf(action.conversationId()).ifPresent(conversation -> notifications.notify(user.id(),
            NotificationKind.HANDOFF_REQUESTED, HandoffNeed.LOGIN.title(), "「" + ControlPlaneActions.TITLE + "」",
            new NotificationTarget(NotificationTargetType.CONVERSATION, conversation), action.publicId()));
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
        return action;
    }
}
