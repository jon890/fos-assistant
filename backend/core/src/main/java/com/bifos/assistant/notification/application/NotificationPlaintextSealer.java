package com.bifos.assistant.notification.application;

import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.infra.NotificationContents;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이미 있는 알림 한 줄의 제목과 본문을 암호화하거나 평문으로 되돌린다(ADR-20261008 / data-encryption).
 *
 * <p>줄마다 새 트랜잭션에서 알림 줄을 쓰기 잠금으로 다시 읽고 조건을 다시 본다. 그 사이 다른 차례가 먼저 고쳤거나 줄이 지워졌으면
 * 건너뛴다. 읽음 표시와 겹쳐도 잠금 순서대로 하나씩 고치므로 서로 덮지 않는다. 암호화한 줄은 같은 트랜잭션에서 풀어 봐서 평문과 다르면
 * 되돌린다. AAD 는 {@link NotificationContents} 가 정한 그대로 쓴다.
 */
@Component
@RequiredArgsConstructor
public class NotificationPlaintextSealer {

    private final NotificationRepository notifications;
    private final NotificationContents contents;


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean seal(Long notificationId) {
        Notification notification = notifications.findByIdForUpdate(notificationId).orElse(null);
        if (notification == null || notification.contentKeyId() != null) {
            return false;
        }
        String title = notification.title();
        String body = notification.body();
        contents.seal(notification);
        notifications.flush();
        if (!contents.opensTo(notification, title, body)) {
            throw new IllegalStateException("the sealed notification does not open to the original");
        }
        return true;
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean unseal(Long notificationId) {
        Notification notification = notifications.findByIdForUpdate(notificationId).orElse(null);
        if (notification == null || notification.contentKeyId() == null || !contents.unseal(notification)) {
            return false;
        }
        notifications.flush();
        return true;
    }
}
