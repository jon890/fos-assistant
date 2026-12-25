package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.RoomNoticeLink;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.dto.NotificationCreated;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import java.time.Clock;
import java.time.Instant;
import org.springframework.data.domain.PageRequest;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 없을 때 생긴 결과와 새 알림을 기본 대화에 줄 하나로 남긴다(ADR-20261130 / room-results). 규칙은 single-chat-ui 설계의
 * 「사람이 없을 때 생긴 결과의 자리」 와 「할 일과 알림의 새 자리」 가 갖는다.
 *
 * <p>두 줄 모두 {@code SYSTEM} 메시지라 Hermes session 에 들어가지 않는다. 원본(보관함 대화의 답, 알림)이 커밋된 뒤 새 트랜잭션에서
 * turn 잠금 없이 적는다. 쓰다 실패하면 로그만 남긴다. 원본은 그대로 남는다. 기본 대화가 없으면 만들고, 기본 비서가 없어 만들 수 없으면
 * 적지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoomNotices {

    /**
     * 기본 대화에 같은 일이 이미 보이는 알림 종류다. 승인과 넘기기, 맡은 실행의 질문은 카드가, 예약 결과는 예약 turn 이, 사건 감지 보고는 옮긴 줄이, 아침 브리핑은
     * 기본 대화에 남은 그 답이 보인다.
     * {@code APPROVAL_EXPIRED} 와 {@code TASK_FAILED} 는 갈 곳을 보고 따로 정한다.
     */
    private static final Set<NotificationKind> SHOWN_IN_ROOM = Set.of(
        NotificationKind.APPROVAL_REQUESTED,
        NotificationKind.HANDOFF_REQUESTED,
        NotificationKind.DELEGATED_QUESTION,
        NotificationKind.TASK_SUCCEEDED,
        NotificationKind.EVENT_CHECK_REPORTED,
        NotificationKind.MORNING_BRIEFING);

    /** 사람이 대화에서 할 일이 없어 줄을 적지 않는 알림 종류다. 배포 뒤 확인과 시나리오 확인의 실패는 관리자 품질 화면과 웹 푸시가 알린다. */
    private static final Set<NotificationKind> NOT_FOR_ROOM = Set.of(NotificationKind.QUALITY_CHECK_FAILED);

    /** 같은 알림 줄을 찾을 때 보는 최근 알림 줄의 수다. */
    private static final int RECENT_LINES = 50;

    private final RoomConversations rooms;
    private final ChatMessageRepository messages;
    private final ConversationEventHub hub;
    private final NotificationService notifications;
    private final PlatformTransactionManager transactionManager;
    private final BackgroundTasks background;
    private final Clock clock;


    /**
     * 기본 대화 밖에서 사람 없이 끝난 결과를 기본 대화에 옮긴 줄로 적는다. 보관함 대화와 점검 자리에 남은 사람 없는 turn 의 답이 쓴다. 살펴보기 결과는 {@link #result} 가 적는다.
     *
     * @param firstLine 접힌 줄의 제목으로 보이는 첫 줄
     * @param answer 펼치면 보이는 본문
     */
    public void transfer(Long userId, String firstLine, String answer) {
        // 답에 남은 Hermes 쪽 그림 경로는 답 메시지처럼 가린다. 옮긴 줄은 SYSTEM 이라 응답이 따로 가리지 않는다
        write(userId, RoomLines.transferred(firstLine, MediaPathMask.strip(answer)), null, null, null);
    }


    /**
     * 살펴보기의 결과 메시지를 기본 대화에 적는다(check-result-message 설계 「결과 메시지의 저장 모양」). 자세히 보기에 남은 Hermes 쪽 그림
     * 경로는 답 메시지처럼 가린다.
     */
    public void result(Long userId, RoomResult result) {
        String detail = result.detail() == null ? null : MediaPathMask.strip(result.detail());
        write(userId, RoomResults.content(result.withDetail(detail)), null, null, null);
    }


    /**
     * 지켜보기의 결과 메시지를 기본 대화에 적는다. 알림이 루트 실행 번호로 그 메시지를 찾는다. 이 메시지는 부르는 쪽보다 먼저
     * 커밋되므로, 부르는 쪽이 되돌아가 다시 부르면 이미 있는 메시지를 두고 다시 쓰지 않는다.
     *
     * @return 적었거나 이미 있으면 참. 기본 비서가 없거나 쓰지 못했으면 거짓이다
     */
    public boolean watchResult(Long userId, RoomResult result) {
        boolean exists = rooms.find(userId).flatMap(room -> messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(
            room.id(), result.rootExecutionId(), MessageRole.SYSTEM)).isPresent();
        return exists || write(userId, RoomResults.content(result), null, null, result.rootExecutionId());
    }


    /** 알림(알림 표의 줄) 없이 기본 대화에 알림 줄 하나를 남긴다. 웹 푸시는 가지 않는다. 처음 채우기가 검토할 지식 제안을 알린다. */
    public void post(Long userId, String content) {
        write(userId, content, null, null, null);
    }


    /** 그 시각부터 기본 대화에 그 끝맺음의 알림 줄을 남겼는가. 하루 정리가 그날 알림 줄을 한 번만 남긴다. 최근 알림 줄 몇 개만 본다. */
    public boolean postedSince(Long userId, String ending, Instant since) {
        return rooms.find(userId)
            .map(room -> messages.findByConversationIdAndRoleOrderByIdDesc(room.id(), MessageRole.SYSTEM, PageRequest.of(0, RECENT_LINES)).stream()
                .anyMatch(message -> !message.createdAt().isBefore(since) && message.content().endsWith(ending)))
            .orElse(false);
    }


    /**
     * 알림을 저장한 트랜잭션이 커밋된 뒤 기본 대화에 알림 줄을 적을지 정한다. 표는 이 클래스 머리의 설계 절이 갖는다.
     *
     * <p>알림을 만든 흐름(예약 발화, 평가, 승인)을 늦추지 않게 가상 스레드에서 적는다. 웹 푸시와 같은 방식이다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNotification(NotificationCreated event) {
        try {
            background.start("room-notice-" + event.notificationId(), () -> writeNotice(event));
        } catch (RuntimeException ex) {
            log.warn("알림 줄 쓰기를 띄우지 못했다 notificationId={}", event.notificationId(), ex);
        }
    }


    private void writeNotice(NotificationCreated event) {
        try {
            Notification notification = notifications.byIds(Set.of(event.notificationId())).get(event.notificationId());
            if (notification == null || !needsLine(notification)) {
                return;
            }
            String body = notification.body() == null || notification.body().isBlank()
                ? notification.title()
                : notification.title() + "\n" + notification.body();
            write(notification.userId(), body, notification.id(), RoomNoticeLink.of(notification), null);
        } catch (RuntimeException ex) {
            log.warn("알림을 기본 대화에 줄로 남기지 못했다 notificationId={}", event.notificationId(), ex);
        }
    }


    private boolean needsLine(Notification notification) {
        NotificationKind kind = notification.kind();
        if (SHOWN_IN_ROOM.contains(kind) || NOT_FOR_ROOM.contains(kind)) {
            return false;
        }
        boolean toConversation = notification.targetType() == NotificationTargetType.CONVERSATION
            || notification.targetType() == NotificationTargetType.RESULT_MESSAGE;
        if (kind == NotificationKind.TASK_FAILED) {
            // 대화가 갈 곳이면 예약 turn 이 기본 대화에 있다. 메시지를 남기기 전에 실패한 발화만 작업이 갈 곳이다(설계 DECISION28)
            return !toConversation;
        }
        if (kind == NotificationKind.APPROVAL_EXPIRED && toConversation) {
            // 기본 대화의 승인이면 만료 알림 줄이 이미 그 대화에 남는다
            return rooms.find(notification.userId())
                .map(room -> !room.publicId().equals(notification.targetPublicId()))
                .orElse(true);
        }
        return true;
    }


    /** 줄의 {@code system} 사건이다. 알림 줄이면 그 알림의 갈 곳을 함께 실어 화면이 이력을 다시 읽지 않고도 링크를 그린다. */
    private static ChatEvent lineEvent(Conversation room, ChatMessage message, RoomNoticeLink notice) {
        if (notice == null) {
            return ChatEvent.system(room.publicId(), message.id(), message.content());
        }
        return new ChatEvent("system", message.content(), null, null, room.publicId(), message.id(), null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, notice);
    }


    /** @param resultExecutionId 지켜보기 결과 메시지의 루트 실행. 다른 줄은 null */
    private boolean write(Long userId, String content, Long notificationId, RoomNoticeLink notice, Long resultExecutionId) {
        try {
            TransactionTemplate fresh = new TransactionTemplate(transactionManager);
            fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            Optional<ChatMessage> saved = fresh.execute(status -> roomOf(userId).map(room -> messages.save(
                notificationId == null
                    ? ChatMessage.fromResult(room.id(), content, resultExecutionId, clock.instant())
                    : ChatMessage.fromNotification(room.id(), content, notificationId, clock.instant()))));
            saved.ifPresent(message -> rooms.find(userId).ifPresent(room -> hub.publish(room.id(), lineEvent(room, message, notice))));
            return saved.isPresent();
        } catch (RuntimeException ex) {
            log.warn("기본 대화에 줄을 남기지 못했다 userId={} notificationId={}", userId, notificationId, ex);
            return false;
        }
    }


    private Optional<Conversation> roomOf(Long userId) {
        return rooms.findOrCreateOf(userId);
    }
}
