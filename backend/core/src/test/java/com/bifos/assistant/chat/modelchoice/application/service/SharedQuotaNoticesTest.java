package com.bifos.assistant.chat.modelchoice.application.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaSwitched;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class SharedQuotaNoticesTest {

    /** 2026-12-28 00:00 (Asia/Seoul) 이다. */
    private static final Instant MIDNIGHT = Instant.parse("2026-12-27T15:00:00Z");

    private final NotificationService notifications = mock(NotificationService.class);
    private final AppUserRepository users = mock(AppUserRepository.class);


    @BeforeEach
    void setUp() {
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(mock(AppUser.class)));
    }


    @Test
    @DisplayName("넘어간 알림을 만들지 못해도 넘어간 실행에 오류를 던지지 않는다")
    void swallowsFailure() {
        doThrow(new IllegalStateException("db")).when(notifications)
            .notifyOnce(eq(1L), eq(NotificationKind.SHARED_QUOTA_SWITCHED), any(), any(), any(), any());

        assertThatCode(() -> noticesAt(MIDNIGHT.minusSeconds(1)).onSwitched(new SharedQuotaSwitched(1L, MIDNIGHT))).doesNotThrowAnyException();

        verify(notifications).notifyOnce(eq(1L), eq(NotificationKind.SHARED_QUOTA_SWITCHED), any(), any(), any(), any());
    }


    @Test
    @DisplayName("한도를 판정한 뒤 0시를 넘겨 시작한 실행은 한도가 이미 채워져 알리지 않고 새 날의 하나도 쓰지 않는다")
    void staysQuietAfterMidnight() {
        noticesAt(MIDNIGHT).onSwitched(new SharedQuotaSwitched(1L, MIDNIGHT));

        verifyNoInteractions(notifications);
    }


    private SharedQuotaNotices noticesAt(Instant now) {
        return new SharedQuotaNotices(notifications, users, Clock.fixed(now, ZoneOffset.UTC), mock(PlatformTransactionManager.class));
    }
}
