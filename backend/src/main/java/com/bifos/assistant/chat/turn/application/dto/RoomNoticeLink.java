package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.notification.domain.Notification;

/**
 * 기본 대화의 알림 줄이 가리키는 알림이다(single-chat-ui 설계 「할 일과 알림의 새 자리(PR1)」). 메시지 응답과 흐르는 {@code system} 사건이
 * 함께 싣고, 화면이 알림 목록과 같은 해석으로 링크를 그리며 그 줄을 끼어든 줄로 알아본다.
 *
 * @param kind 알림 종류. 알림이 지워졌으면 null
 * @param targetType 갈 곳 종류. 없으면 null
 * @param targetId 갈 곳의 공개 식별자. 목록 화면이 갈 곳이면 null
 */
public record RoomNoticeLink(String kind, String targetType, String targetId) {


    /** 알림이 보관 기간으로 지워진 알림 줄이다. 줄은 알림 줄로 남고 갈 곳이 없어 링크를 그리지 않는다. */
    public static final RoomNoticeLink GONE = new RoomNoticeLink(null, null, null);

    public static RoomNoticeLink of(Notification notification) {
        return new RoomNoticeLink(
            notification.kind().name(),
            notification.targetType() == null ? null : notification.targetType().name(),
            notification.targetPublicId() != null ? notification.targetPublicId().toString()
                : notification.targetExecutionId() == null ? null : notification.targetExecutionId().toString());
    }
}
