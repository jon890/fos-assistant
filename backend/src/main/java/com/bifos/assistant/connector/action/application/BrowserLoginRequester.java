package com.bifos.assistant.connector.action.application;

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
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트 브라우저 도구가 만난 로그인 화면을 Control Plane 동작 줄의 {@code LOGIN} 넘기기로 적는다(docs/features/browser/in-chat-login/design.md 의
 * 「PR1 에이전트 도구의 로그인 신호」). 승인 카드가 아니라 통과한 줄에 넘기기만 적어, 웹은 플러그인의 {@code need: login} 과 같은 로그인 카드를 그린다.
 * 넘기기 칸은 화면 조작의 사람 몫 멈춤처럼 같은 트랜잭션이 직접 적는다.
 */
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


    @Override
    @Transactional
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
        return REQUESTED;
    }
}
