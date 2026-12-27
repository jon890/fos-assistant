package com.bifos.assistant.proactive.check.briefing.application;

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
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class BriefingFinishNoticeBodyTest {

    private final NotificationService notifications = mock(NotificationService.class);


    @Test
    @DisplayName("요약 줄이 없으면 아침 브리핑 푸시 본문은 두 벌 문장이라 반말과 부를 이름을 고른 사람에게 「지수, 오늘 아침 브리핑 왔어」 로 간다")
    void briefingBodyIsSentence() {
        NoticeBody body = answered(null);

        assertThat(body.kind()).isEqualTo(NoticeBody.Kind.SENTENCE);
        assertThat(body.textFor(new NoticeVoice(true, "지수"))).isEqualTo("지수, 오늘 아침 브리핑 왔어");
        assertThat(body.textFor(NoticeVoice.DEFAULT)).isEqualTo("오늘 아침 브리핑이 도착했어요");
    }


    @Test
    @DisplayName("모델이 쓴 요약 줄이 있으면 그 한 줄이 아침 브리핑 푸시 본문이다")
    void briefingBodyIsSummary() {
        NoticeBody body = answered("회의 2건, 답장할 메일 1건");

        assertThat(body.textFor(new NoticeVoice(true, "지수"))).isEqualTo("회의 2건, 답장할 메일 1건");
    }


    @SuppressWarnings("unchecked")
    private NoticeBody answered(String summary) {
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
        TransactionTemplate transactions = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>)invocation.getArgument(0)).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());

        new BriefingFinish(checks, notices, notifications, transactions).answered(check, summary);

        ArgumentCaptor<NoticeBody> body = ArgumentCaptor.forClass(NoticeBody.class);
        verify(notifications).notifyAfterQuiet(eq(7L), eq(NotificationKind.MORNING_BRIEFING), any(), body.capture(), any(), any());
        return body.getValue();
    }
}
