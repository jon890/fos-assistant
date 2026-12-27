package com.bifos.assistant.chat.modelchoice.application.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaSwitched;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class SharedQuotaNoticesTest {

    @Test
    @DisplayName("넘어간 알림을 만들지 못해도 넘어간 실행에 오류를 던지지 않는다")
    void swallowsFailure() {
        NotificationService notifications = mock(NotificationService.class);
        AppUserRepository users = mock(AppUserRepository.class);
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(mock(AppUser.class)));
        doThrow(new IllegalStateException("db")).when(notifications)
            .notifyOnce(eq(1L), eq(NotificationKind.SHARED_QUOTA_SWITCHED), any(), any(), any(), any());
        SharedQuotaNotices notices = new SharedQuotaNotices(notifications, users, new ServiceTimeProperties("Asia/Seoul"),
            Clock.fixed(Instant.parse("2026-12-27T01:00:00Z"), ZoneOffset.UTC), mock(PlatformTransactionManager.class));

        assertThatCode(() -> notices.onSwitched(new SharedQuotaSwitched(1L))).doesNotThrowAnyException();

        verify(notifications).notifyOnce(eq(1L), eq(NotificationKind.SHARED_QUOTA_SWITCHED), any(), any(), any(), any());
    }
}
