package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NoticeVoice;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class BriefingFinishNoticeBodyTest {

    @Test
    @DisplayName("아침 브리핑 푸시 본문은 두 벌 문장이라 반말과 부를 이름을 고른 사람에게 「지수, 오늘 아침 브리핑 왔어」 로 간다")
    @SuppressWarnings("unchecked")
    void briefingBodyIsSentence() {
        ProactiveCheck check = mock(ProactiveCheck.class);
        when(check.trigger()).thenReturn(CheckTrigger.BRIEFING);
        when(check.outcome()).thenReturn(CheckOutcome.FINDINGS);
        when(check.userId()).thenReturn(7L);
        when(check.conversationId()).thenReturn(3L);
        when(check.id()).thenReturn(11L);
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        when(checks.existsByUserIdAndTriggerAndOutcomeAndIdNot(anyLong(), any(), any(), anyLong())).thenReturn(true);
        ConversationNotices notices = mock(ConversationNotices.class);
        when(notices.publicIdOf(3L)).thenReturn(Optional.of(UUID.randomUUID()));
        CheckNotificationPolicy policy = mock(CheckNotificationPolicy.class);
        when(policy.briefingPushAllowed(eq(7L), any())).thenReturn(true);
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>)invocation.getArgument(0)).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        NotificationService notifications = mock(NotificationService.class);

        new BriefingFinish(checks, notices, notifications, policy, transactions, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)).answered(check);

        ArgumentCaptor<NoticeBody> body = ArgumentCaptor.forClass(NoticeBody.class);
        verify(notifications).notify(eq(7L), eq(NotificationKind.MORNING_BRIEFING), any(), body.capture(), any());
        assertThat(body.getValue().kind()).isEqualTo(NoticeBody.Kind.SENTENCE);
        assertThat(body.getValue().textFor(new NoticeVoice(true, "지수"))).isEqualTo("지수, 오늘 아침 브리핑 왔어");
        assertThat(body.getValue().textFor(NoticeVoice.DEFAULT)).isEqualTo("오늘 아침 브리핑이 도착했어요");
    }
}
