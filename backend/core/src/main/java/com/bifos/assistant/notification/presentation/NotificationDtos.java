package com.bifos.assistant.notification.presentation;

import com.bifos.assistant.notification.application.dto.NotificationPage;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class NotificationDtos {

    /**
     * 알림 한 줄이다.
     *
     * @param id 알림의 공개 식별자
     * @param targetType 누르면 갈 곳의 종류. 갈 곳이 없으면 null
     * @param targetId 갈 곳의 공개 식별자. 대화면 대화의, 계좌 카드면 카드의 공개 식별자이고, 실행 기록이면 루트 실행 번호다. 목록 화면이거나 갈 곳이 없으면 null
     * @param createdInQuietHours 생긴 때가 그때의 설정으로 받는 사람의 조용한 시간이었는가
     * @param readAt 읽음으로 표시한 시각. 읽지 않았으면 null
     */
    public record NotificationView(
        UUID id,
        NotificationKind kind,
        String title,
        String body,
        NotificationTargetType targetType,
        String targetId,
        Instant createdAt,
        boolean createdInQuietHours,
        Instant readAt) {

        /** 대화 같은 곳은 공개 식별자, 실행 기록은 루트 실행 번호의 십진수 글이다. */
        private static String targetIdOf(Notification notification) {
            if (notification.targetPublicId() != null) {
                return notification.targetPublicId().toString();
            }
            return notification.targetExecutionId() == null ? null : notification.targetExecutionId().toString();
        }


        public static NotificationView from(Notification notification) {
            return new NotificationView(
                notification.publicId(),
                notification.kind(),
                notification.title(),
                notification.body(),
                notification.targetType(),
                targetIdOf(notification),
                notification.createdAt(),
                notification.createdInQuietHours(),
                notification.readAt());
        }
    }

    /**
     * @param nextCursor 다음 쪽을 읽을 때 {@code cursor} 로 넘긴다. 마지막 쪽이면 null
     * @param unreadCount 그 사용자의 읽지 않은 알림 수
     */
    public record NotificationPageView(List<NotificationView> items, String nextCursor, long unreadCount) {

        public static NotificationPageView from(NotificationPage page) {
            return new NotificationPageView(
                page.items().stream().map(NotificationView::from).toList(), page.nextCursor(), page.unreadCount());
        }
    }

    public record UnreadCountView(long unreadCount) {
    }
}
