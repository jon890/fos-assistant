package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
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
        Instant notifiedAt = now.truncatedTo(ChronoUnit.MICROS);
        limiter.underUserLock(userId, () -> transactions.execute(status -> {
            List<Long> pending = asks.pendingNotices(userId);
            if (pending.isEmpty()) {
                return null;
            }
            var first = asks.findByIds(pending).getFirst();
            conversations.findByIdAndUserIdAndDeletedAtIsNull(first.getConversationId(), userId).ifPresent(conversation -> {
                long claimed = pending.stream().filter(id -> asks.markNotified(id, notifiedAt) == 1).count();
                if (claimed > 0) {
                    notifications.notifyOnce(userId, NotificationKind.DELEGATED_QUESTION, "맡긴 일에 답이 필요해요",
                        NoticeBody.sentence("밤사이 맡긴 일이 물어볼 게 " + claimed + "건 있어요", "밤사이 맡긴 일이 물어볼 게 " + claimed + "건 있어"),
                        new NotificationTarget(NotificationTargetType.CONVERSATION, conversation.publicId()),
                        sourceOf(userId, notifiedAt));
                }
            });
            return null;
        }));
    }


    /** 바로 알렸으면 질문과 알림 시각이 같다. 미룬 질문은 같은 시각에 알린 묶음을 읽음으로 바꾼다. */
    void resolve(Long userId, DelegatedAskRow row) {
        Instant notifiedAt = row.getNotifiedAt();
        UUID source = notifiedAt != null && notifiedAt.isAfter(row.getAskedAt())
            ? sourceOf(userId, notifiedAt)
            : individualSource(row.getExecutionId());
        notifications.resolve(userId, NotificationKind.DELEGATED_QUESTION, source);
    }


    /** 실행의 번호로 바로 보내는 질문 알림의 원인 번호를 만든다. */
    static UUID individualSource(Long executionId) {
        return UUID.nameUUIDFromBytes(("delegated-ask:" + executionId).getBytes(StandardCharsets.UTF_8));
    }


    private static UUID sourceOf(Long userId, Instant notifiedAt) {
        return UUID.nameUUIDFromBytes(("deferred-delegated-ask:" + userId + ":" + notifiedAt).getBytes(StandardCharsets.UTF_8));
    }
}
