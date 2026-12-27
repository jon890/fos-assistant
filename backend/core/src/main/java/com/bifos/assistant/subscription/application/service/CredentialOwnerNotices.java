package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.subscription.application.port.CredentialNotice;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 토큰 칸을 바꾼 트랜잭션 안에서 주인에게 보낼 알림을 고른다.
 *
 * <p>저장은 {@code user} 모듈에 있어 알림 종류를 모른다. 거절과 만료는 여기서 종류와 가는 곳을 정하고 {@link CredentialNotice} 로 넘긴다.
 */
@Component
@RequiredArgsConstructor
public class CredentialOwnerNotices {

    private final NotificationService notifications;


    /** 토큰이 거절됐을 때 주인에게 보내는 알림이다. */
    public CredentialNotice rejected(String title, NoticeBody body) {
        return userId -> notifications.notify(userId, NotificationKind.SUBSCRIPTION_TOKEN_REJECTED, title, body,
            new NotificationTarget(NotificationTargetType.AI_SUBSCRIPTION, null));
    }


    /** 토큰이 끝나기 전에 주인에게 보내는 알림이다. */
    public CredentialNotice expiring(String title, NoticeBody body) {
        return userId -> notifications.notify(userId, NotificationKind.SUBSCRIPTION_TOKEN_EXPIRING, title, body,
            new NotificationTarget(NotificationTargetType.AI_SUBSCRIPTION, null));
    }
}
