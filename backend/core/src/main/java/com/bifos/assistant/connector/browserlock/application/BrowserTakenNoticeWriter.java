package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.application.port.BrowserTakenNotices;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 가져가서 멈춘 비서 일의 「사람이 브라우저를 쓰는 중」 넘기기를 적는다(docs/features/browser/browser-lock/design.md 의 「가져오기와 멈춤」,
 * 설계 DECISION7).
 *
 * <p>플러그인 판정 줄이 통과한 호출이 아니라서 {@code ConnectorHandoffs.record} 를 쓸 수 없다. 대화 안 로그인처럼 Control Plane 이 통과한 줄을 직접 만들고
 * {@code HUMAN_BROWSER} 넘기기만 적는다. 한 실행 트리(하위 작업이면 그 하위 작업)에 열린 것은 하나만 둔다. 먼저 살펴보기 트리는 사람 없는 읽기 실행이라
 * 적지 않는다(설계 DECISION20). 알림은 지금 규칙대로 다른 대화나 「내 브라우저」 에서 가져갔을 때만 보낸다(스펙 DECISION26).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTakenNoticeWriter implements BrowserTakenNotices {

    static final ToolPolicyDecision DECISION = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE);

    private final ConnectorActionRepository actions;
    private final ConnectorHandoffRepository handoffs;
    private final ProactiveCheckGuard checkGuard;
    private final BrowserHumanHold holds;
    private final ConversationNotices conversations;
    private final NotificationService notifications;
    private final ApplicationEventPublisher events;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    @Override
    public void record(AgentExecution caller, String tab) {
        try {
            if (caller.conversationId() == null || checkGuard.isCheckTree(caller) || alreadyOpen(caller)) {
                return;
            }
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> write(caller, tab));
        } catch (RuntimeException ex) {
            // 넘기기를 못 적어도 도구의 답이 비서를 멈춘다. 돌려주기가 이어 갈 카드만 없다
            log.warn("browser taken handoff failed executionId={} kind={}", caller.id(), ex.getClass().getSimpleName());
        }
    }


    private boolean alreadyOpen(AgentExecution caller) {
        return caller.subtaskId() != null
            ? handoffs.existsOpenOfSubtask(caller.subtaskId(), HandoffNeed.HUMAN_BROWSER)
            : handoffs.existsOpenInTree(caller.treeRootId(), HandoffNeed.HUMAN_BROWSER);
    }


    private void write(AgentExecution caller, String tab) {
        Instant now = clock.instant();
        String key = ControlPlaneActions.BROWSER_TAKEN + ":" + caller.id() + ":" + UUID.randomUUID();
        ConnectorAction action = ConnectorAction.decided(caller.userId(), ControlPlaneActions.CONNECTOR_ID, caller.agentId(), caller,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_TAKEN), ControlPlaneActions.BROWSER_TAKEN, DECISION, true, key,
            Sha256.hex(tab == null ? key : tab), now);
        action.handOff(ActionHandoff.open(HandoffNeed.HUMAN_BROWSER, tab, now));
        actions.saveAndFlush(action);
        conversations.publicIdOf(action.conversationId())
            .filter(conversation -> holds.heldFrom(caller.userId()).filter(conversation.toString()::equals).isEmpty())
            .ifPresent(conversation -> notifications.notify(caller.userId(), NotificationKind.HANDOFF_REQUESTED,
                HandoffNeed.HUMAN_BROWSER.title(), NoticeBody.label("「" + ControlPlaneActions.TITLE + "」"),
                new NotificationTarget(NotificationTargetType.CONVERSATION, conversation), action.publicId()));
        new ConnectorActionSignals(events, notifications, conversations).publishAfterCommit(List.of(action));
        log.info("browser taken handoff recorded executionId={}", caller.id());
    }
}
