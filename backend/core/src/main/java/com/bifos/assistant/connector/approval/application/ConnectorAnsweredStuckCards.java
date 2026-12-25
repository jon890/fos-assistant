package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.port.AnsweredStuckCards;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비서를 기다리는 승인 줄의 열린 멈춤 카드(주문서 채우기가 {@code approval_resume(stuck=...)} 로 넘긴 화면)를 사용자가 그 뒤 대화로 답했으면 답한 것으로 닫는다.
 * 그 카드는 시간 제한 없이 사람 차지를 만들어, 닫지 않으면 같은 승인을 이어 가는 일이 차례를 받지 못한다. 대화로 답한 것을 이어 가기의 답으로 보는 규칙은
 * {@code ConnectorApprovalResume} 의 것과 같다(purchase-flow 설계 「실패와 일관성」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorAnsweredStuckCards implements AnsweredStuckCards {

    private final ConnectorActionRepository actions;
    private final ChatMessageRepository messages;
    private final PlatformTransactionManager transactionManager;
    private final ApplicationEventPublisher events;
    private final Clock clock;


    @Override
    public void close(AgentExecution caller) {
        Long conversationId = caller.conversationId();
        if (conversationId == null) {
            return;
        }
        try {
            Optional<UUID> answered = actions.findLatestInScope(caller.userId(), conversationId, ActionStatus.WAITING, caller.subtaskId()).stream()
                .findFirst().filter(waiting -> answerable(waiting) && repliedSince(caller.userId(), conversationId, waiting))
                .map(ConnectorAction::publicId);
            if (answered.isEmpty()) {
                return;
            }
            boolean closed = Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> actions
                .findByPublicIdForUpdate(answered.get())
                // 확인과 잠금 사이에 새 멈춤 카드가 열렸을 수 있다. 잠근 지금 카드 기준으로 답을 다시 본다(rule-68)
                .filter(action -> Objects.equals(action.userId(), caller.userId()) && answerable(action)
                    && repliedSince(caller.userId(), conversationId, action))
                .map(action -> {
                    action.closeHandoffByReply(clock.instant());
                    return true;
                }).orElse(false)));
            if (closed) {
                // 카드가 닫혀 사람 차지가 풀렸다. 차례 줄이 마지막 판정을 다시 읽게 한다
                events.publishEvent(new BrowserOwnerChanged(BrowserTurnKeys.browser(caller)));
            }
        } catch (RuntimeException ex) {
            log.warn("대화로 답한 멈춤 카드를 닫지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 비서를 기다리는 줄의 열린 멈춤 카드인가. */
    private static boolean answerable(ConnectorAction action) {
        return action.waiting() != null && ActionWaiting.AGENT.equals(action.waiting().step()) && action.handoff() != null
            && action.handoff().need() != null && action.handoff().closedAt() == null;
    }


    /** 카드를 띄운 뒤에 승인 줄의 주인이 그 대화에 메시지를 보냈는가. */
    private boolean repliedSince(Long userId, Long conversationId, ConnectorAction action) {
        return action.handoff().at() != null && messages.countByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(conversationId,
            MessageRole.USER, userId, action.handoff().at()) > 0;
    }
}
