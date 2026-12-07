package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 조용한 시간에 브리핑이 올린 열린 질문을 사용자마다 한 알림으로 묶는다. */
@Component
@RequiredArgsConstructor
class DeferredAskNotices {

    private final CheckNotificationPolicy policy;
    private final UserExecutionLimiter limiter;
    private final TransactionTemplate transactions;
    private final DelegatedAskRepository asks;
    private final ConversationRepository conversations;
    private final NotificationService notifications;


    void send(Long userId, Instant now) {
        if (!policy.briefingPushAllowed(userId, now)) {
            return;
        }
        limiter.underUserLock(userId, () -> transactions.execute(status -> {
            List<Long> pending = asks.pendingNotices(userId);
            if (pending.isEmpty()) {
                return null;
            }
            var first = asks.findByIds(pending).getFirst();
            conversations.findByIdAndUserIdAndDeletedAtIsNull(first.getConversationId(), userId).ifPresent(conversation -> {
                List<Long> claimed = pending.stream().filter(id -> asks.markNotified(id, now) == 1).toList();
                if (!claimed.isEmpty()) {
                    notifications.notifyOnce(userId, NotificationKind.DELEGATED_QUESTION, "맡긴 일에 답이 필요해요",
                        "밤사이 맡긴 일이 물어볼 게 " + claimed.size() + "건 있어요",
                        new NotificationTarget(NotificationTargetType.CONVERSATION, conversation.publicId()),
                        DelegatedAsks.sourceOf(claimed.getFirst()));
                }
            });
            return null;
        }));
    }
}
