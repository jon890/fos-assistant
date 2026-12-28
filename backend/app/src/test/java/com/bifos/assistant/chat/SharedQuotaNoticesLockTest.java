package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaSwitched;
import com.bifos.assistant.chat.modelchoice.application.service.SharedQuotaNotices;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.TogetherCalls;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/** 하루 하나는 DB 제약이 아니라 사용자 줄 잠금이 지킨다. 두 실행이 만나는 때를 고정하지 못해 매번 새 사용자로 되풀이한다. */
@BackendIntegrationTest
class SharedQuotaNoticesLockTest {

    private static final int ROUNDS = 40;

    @Autowired
    SharedQuotaNotices notices;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    AppUserRepository users;

    @Autowired
    Clock clock;


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("두 실행이 동시에 자기 구독으로 넘어가도 알림은 하나다")
    void announcesOnceForSimultaneousSwitches() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long userId = users.save(AppUser.of("switch-" + UUID.randomUUID() + "@example.com", "사용자A", 1L, UserRole.MEMBER)).id();
            SharedQuotaSwitched event = new SharedQuotaSwitched(userId, clock.instant().plus(Duration.ofHours(1)));

            TogetherCalls.outcomes(() -> notices.onSwitched(event), () -> notices.onSwitched(event));

            assertThat(notifications.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 10))).as("%d 번째", round)
                .extracting(Notification::kind).containsExactly(NotificationKind.SHARED_QUOTA_SWITCHED);
        }
    }
}
