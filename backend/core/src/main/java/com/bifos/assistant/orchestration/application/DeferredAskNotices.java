package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.notification.application.dto.QuietHoursChanged;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRow;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** 조용한 시간에 브리핑이 올린 열린 질문을 사용자마다 한 알림으로 묶는다. */
@Component
@RequiredArgsConstructor
class DeferredAskNotices {

    private final QuietHoursService quietHours;
    private final UserExecutionLimiter limiter;
    private final TransactionTemplate transactions;
    private final DelegatedAskRepository asks;
    private final ConversationRepository conversations;
    private final NotificationService notifications;
    private final BackgroundTasks background;
    private final Clock clock;


    /** 조용한 시간을 바꾸거나 껐으면 훑기를 기다리지 않고 다시 본다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQuietHoursChanged(QuietHoursChanged event) {
        background.start("quiet-hours-asks-" + event.userId(), () -> send(event.userId(), clock.instant()));
    }


    /** 그 사용자의 조용한 시간이 아니면 미룬 질문을 한 알림으로 낸다. 질문마다 알린 시각을 조건부로 적어 동시에 불러도 한 번만 낸다. */
    void send(Long userId, Instant now) {
        if (quietHours.quiet(userId, now)) {
            return;
        }
        String when = quietHours.of(userId).overnight() ? "밤사이" : "조용한 시간에";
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
                    notifications.notifyAfterQuiet(userId, NotificationKind.DELEGATED_QUESTION, "맡긴 일에 답이 필요해요",
                        NoticeBody.sentence(when + " 맡긴 일이 물어볼 게 " + claimed + "건 있어요", when + " 맡긴 일이 물어볼 게 " + claimed + "건 있어"),
                        new NotificationTarget(NotificationTargetType.CONVERSATION, conversation.publicId()),
                        sourceOf(userId, notifiedAt));
                }
            });
            return null;
        }));
    }


    /** 바로 알렸으면 질문과 알림 시각이 같다. 미룬 질문은 같은 시각에 알린 묶음을 읽음으로 바꾼다. */
    void resolve(Long userId, DelegatedAskRow row) {
        notifications.resolve(userId, NotificationKind.DELEGATED_QUESTION, sourceOf(userId, row));
    }


    /** 새 질문이 대신해 읽음으로 바꾼 알림을 다시 읽지 않음으로 바꾼다. 알린 적이 없는 질문은 미룬 알림이 다시 찾는다. */
    void revive(Long userId, DelegatedAskRow row) {
        notifications.revive(userId, NotificationKind.DELEGATED_QUESTION, sourceOf(userId, row));
    }


    private static UUID sourceOf(Long userId, DelegatedAskRow row) {
        Instant notifiedAt = row.getNotifiedAt();
        return notifiedAt != null && notifiedAt.isAfter(row.getAskedAt())
            ? sourceOf(userId, notifiedAt)
            : individualSource(row.getExecutionId());
    }


    /** 실행의 번호로 바로 보내는 질문 알림의 원인 번호를 만든다. */
    static UUID individualSource(Long executionId) {
        return UUID.nameUUIDFromBytes(("delegated-ask:" + executionId).getBytes(StandardCharsets.UTF_8));
    }


    private static UUID sourceOf(Long userId, Instant notifiedAt) {
        return UUID.nameUUIDFromBytes(("deferred-delegated-ask:" + userId + ":" + notifiedAt).getBytes(StandardCharsets.UTF_8));
    }
}
