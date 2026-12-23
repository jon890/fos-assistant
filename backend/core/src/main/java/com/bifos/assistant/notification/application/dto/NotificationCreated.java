package com.bifos.assistant.notification.application.dto;

import com.bifos.assistant.notification.domain.type.NotificationKind;
import java.time.Instant;
import java.util.UUID;

/**
 * 알림이 저장됐다는 응용 사건이다(ADR-20261120 / web-push). 저장한 트랜잭션이 커밋된 뒤에만 받는 쪽이 돈다.
 *
 * <p>웹 푸시가 이 사건으로 같은 제목과 본문을 기기에 보낸다. 제목과 본문은 로그에 내지 않으므로 {@link #toString()} 이 빼고 적는다.
 *
 * @param notificationId 알림 줄 번호
 * @param userId 받는 사람
 * @param publicId 알림의 공개 식별자. 푸시를 누르면 여는 주소에 쓴다
 * @param quietChecked 조용한 시간이 아닌 것을 확인하고 낸 알림인가. 참이면 보내기 직전에 다시 보지 않는다. 확인한 바로 뒤에 조용한 시간이 시작돼도
 * 미룬 알림의 푸시가 사라지지 않게 한다
 */
public record NotificationCreated(
    Long notificationId,
    Long userId,
    NotificationKind kind,
    String title,
    String body,
    UUID publicId,
    Instant createdAt,
    boolean quietChecked) {

    @Override
    public String toString() {
        return "NotificationCreated[notificationId=" + notificationId + ", userId=" + userId + ", kind=" + kind + "]";
    }
}
