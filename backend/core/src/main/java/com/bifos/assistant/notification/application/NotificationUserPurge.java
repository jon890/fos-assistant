package com.bifos.assistant.notification.application;

import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정리 때 그 사용자의 알림을 지운다(ADR-20261101 / user-purge). 부르는 쪽의 정리 트랜잭션 안에서만 돈다.
 */
@Component
@Order(30)
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationUserPurge implements UserPurgeParticipant {

    private final NotificationRepository notifications;


    /** 그 사용자의 알림을 모두 지운다. 없으면 아무것도 하지 않고 다시 불러도 같다. */
    @Override
    public void purgeUser(Long userId) {
        notifications.deleteAllOfUser(userId);
    }
}
