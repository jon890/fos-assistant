package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.connector.connection.application.ConnectorEventWatches;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.EventCheckEnded;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사건 감지의 알림을 만든다(ADR-20261105 / event-watch). 무엇을 언제 알리는지는 {@code docs/features/proactive/proactive/flow.md} 의 「사건 감지」 가,
 * 제목과 본문은 이 클래스가 갖는다.
 *
 * <p>연결 실패 알림은 원인의 상태 갱신과 한 트랜잭션이다. 바인딩 줄을 잠근 트랜잭션 안에서 상태를 쓰고 알림을 만든다. 제목과 본문에는 수와 원천 이름만
 * 둔다. 알림 표는 평문이라 항목의 제목이나 내용을 넣지 않는다(스펙 DECISION23).
 */
@Component
@RequiredArgsConstructor
public class EventWatchNotices {

    static final String FAILED_BODY = "외부 서비스 연결에서 다시 연결해 주세요";
    static final String FAILED_BODY_CASUAL = "외부 서비스 연결에서 다시 연결해 줘";

    private final QuietHoursService quietHours;
    private final ConnectorEventWatches watches;
    private final NotificationService notifications;
    private final ConversationPublicIdLookup conversations;
    private final TransactionTemplate transactions;


    /**
     * 지금 알리기로 한 사건 실행에 알릴 항목이 있으면 알림 한 건을 만든다. 조용한 시간과 하루에 알리는 횟수는 살펴보기 쪽이 먼저 가린다. 끝 정리 스레드에서 동기로 불리고 새
     * 트랜잭션을 연다.
     */
    @EventListener
    public void ended(EventCheckEnded ended) {
        if (ended.notifyCount() <= 0) {
            return;
        }
        EventBatch batch = ended.batch();
        // 셸 사용은 알림에 쓰지 않고 실행 기록에만 남는다. 누르면 결과가 있는 점검 대화로 간다(알림 스펙 DECISION25)
        transactions.executeWithoutResult(status -> notifications.notifyAfterQuiet(
            ended.userId(),
            NotificationKind.EVENT_CHECK_REPORTED,
            reportTitle(batch.noun(), batch.newCount(), ended.notifyCount()),
            NoticeBody.label(batch.sourceTitle()),
            conversation(ended.conversationId()),
            null));
    }


    /**
     * 연결 문제의 연속 실패가 정한 횟수에 닿았고 아직 알리지 않았으면 다시 연결 알림을 한 번 낸다. 부르는 쪽 트랜잭션 안에서 실패를 적은 뒤
     * 부른다. 조용한 시간이면 알리지 않고 표시도 두지 않아, 그 시간이 끝난 뒤에도 실패가 이어지면 그때 처음 알린다(설계 DECISION10).
     *
     * @param threshold 알리는 연속 실패 수
     */
    public void failed(Long bindingId, Long userId, String sourceTitle, int threshold, Instant now) {
        if (quietHours.quiet(userId, now)) {
            return;
        }
        AtomicBoolean reached = new AtomicBoolean();
        watches.update(bindingId, current -> {
            if (current.failures() < threshold || current.failureNotified()) {
                return current;
            }
            reached.set(true);
            return current.failureNoticed();
        });
        if (!reached.get()) {
            return;
        }
        notifications.notifyAfterQuiet(
            userId,
            NotificationKind.EVENT_WATCH_FAILED,
            sourceTitle + " 다시 연결이 필요해요",
            NoticeBody.sentence(FAILED_BODY, FAILED_BODY_CASUAL),
            new NotificationTarget(NotificationTargetType.CONNECTIONS, null),
            null);
    }


    /** 「새 메일 3건 중 1건 확인이 필요해요」 꼴의 제목이다. 수만 싣는다. */
    static String reportTitle(String noun, int newCount, int notifyCount) {
        return "새 " + noun + " " + newCount + "건 중 " + notifyCount + "건 확인이 필요해요";
    }


    /** 그 점검 대화로 가는 갈 곳이다. 지워졌으면 갈 곳이 없다. */
    private NotificationTarget conversation(Long conversationId) {
        if (conversationId == null) {
            return null;
        }
        UUID publicId = conversations.publicIdsOf(List.of(conversationId)).get(conversationId);
        return publicId == null ? null : new NotificationTarget(NotificationTargetType.CONVERSATION, publicId);
    }
}
