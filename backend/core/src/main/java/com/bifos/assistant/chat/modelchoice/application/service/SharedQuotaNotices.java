package com.bifos.assistant.chat.modelchoice.application.service;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaSwitched;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공용 한도를 다 써 자기 구독으로 넘어간 것을 하루에 한 번 알린다(docs/features/admin/usage-daily-quota/design.md 의 "하루 한 번").
 *
 * <p>사람의 대화든 사람 없는 실행이든 같은 알림 하나다. 기본 대화의 알림 줄과 웹 푸시는 알림 기능이 만든다. 알리지 못해도 실행은 그대로 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SharedQuotaNotices {

    private static final String TITLE = "오늘은 내 AI 구독으로 이어 가요";
    private static final NoticeBody BODY = NoticeBody.sentence(
        "오늘 공용 사용량을 다 썼어요. 한국 시간 0시부터 다시 공용으로 돌아가요.",
        "오늘 공용 사용량을 다 썼어. 한국 시간 0시부터 다시 공용으로 돌아가.");

    private final NotificationService notifications;
    private final AppUserRepository users;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;


    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onSwitched(SharedQuotaSwitched event) {
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> announce(event.userId()));
        } catch (RuntimeException ex) {
            log.warn("자기 구독으로 이어 간다는 알림을 남기지 못했다 userId={}", event.userId(), ex);
        }
    }


    /** 사용자 줄을 먼저 잠근다. 함께 넘어간 실행이 앞 알림을 보지 못하고 하나 더 만들지 않게 한다. */
    private void announce(Long userId) {
        if (users.findByIdForUpdate(userId).isEmpty()) {
            return;
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        notifications.notifyOnce(userId, NotificationKind.SHARED_QUOTA_SWITCHED, TITLE, BODY,
            new NotificationTarget(NotificationTargetType.AI_SUBSCRIPTION, null),
            UUID.nameUUIDFromBytes(("shared-quota-switched:" + today).getBytes(StandardCharsets.UTF_8)));
    }
}
