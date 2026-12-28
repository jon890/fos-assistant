package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.dto.WaitingNotice;
import com.bifos.assistant.chat.turn.application.port.OpenWorksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.util.List;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 연결 준비를 기다리던 일을 새 글의 turn 입력에 알리는 자리다. */
class OpenWorksInputConnectionsTest {

    private static final CurrentUser DAD = new CurrentUser(7L, "dad@example.com", "dad", 1L, UserRole.MEMBER);
    private static final TurnIntent FRESH = new TurnIntent.Fresh(List.of(), List.of(), "질문", null, null, null);
    private static final WaitingNotice NOTICE = new WaitingNotice("기다리던 일", List.of(new UUID(0, 1)), List.of(new UUID(0, 1)));
    private final WaitingConnectionsSource source = mock(WaitingConnectionsSource.class);
    private final ExecutionQuestions questions = mock(ExecutionQuestions.class);
    private final OpenWorksInput input = input();


    private OpenWorksInput input() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("connections", source);
        return new OpenWorksInput(mock(MidTurnSwitch.class), new StaticListableBeanFactory().getBeanProvider(OpenWorksSource.class), mock(WaitingAsksSource.class),
            beans.getBeanProvider(WaitingConnectionsSource.class), questions);
    }


    @Test
    @DisplayName("기다리던 일이 있으면 다른 단락 앞에 붙이고, 다른 단락이 없으면 사용자 메시지 머리를 붙인다. 알릴 것이 없으면 그대로다")
    void prependsNotice() {
        assertThat(OpenWorksInput.prepend(Optional.of(NOTICE), "앞 단락")).isEqualTo("기다리던 일\n\n앞 단락");
        assertThat(OpenWorksInput.prepend(Optional.of(NOTICE), "")).isEqualTo("기다리던 일\n\n" + MentionInputs.USER_MESSAGE_LABEL);
        assertThat(OpenWorksInput.prepend(Optional.empty(), "앞 단락")).isEqualTo("앞 단락");
    }


    @Test
    @DisplayName("사용자가 직접 쓴 글, 다음 차례로 넘어온 글, 답하지 못한 글의 다시 시도에는 기다리던 일을 알린다")
    void tellsForTypedMessages() {
        when(source.notice(DAD, 3L)).thenReturn(Optional.of(NOTICE));

        assertThat(told("질문", FRESH)).contains(NOTICE);
        assertThat(told("끼운 글", new TurnIntent.Fresh(List.of(), List.of(51L), ""))).contains(NOTICE);
        assertThat(told("질문", new TurnIntent.RetryQuestion(ChatMessage.fromUser(3L, 7L, "질문", Instant.EPOCH)))).contains(NOTICE);
    }


    @Test
    @DisplayName("상품 고르기 카드처럼 서버가 대신 남긴 글이나 사용자의 글이 아닌 답에는 알리지 않는다")
    void doesNotTellForOtherTurns() {
        when(source.notice(DAD, 3L)).thenReturn(Optional.of(NOTICE));

        assertThat(told("1번으로 해 줘", new TurnIntent.Fresh(List.of(), List.of(), null, null, 51L, "지시"))).isEmpty();
        assertThat(told("1번으로 해 줘", new TurnIntent.Fresh(List.of(), List.of(), "1번으로 해 줘", SentParts.ofServer("1번으로 해 줘", Instant.EPOCH)))).isEmpty();
        assertThat(told("결과", new TurnIntent.LoginContinuation(5L))).isEmpty();
    }


    @Test
    @DisplayName("기다리던 일을 읽지 못하거나 끝내지 못해도 사용자의 답은 막지 않는다")
    void failureDoesNotBlockAnswer() {
        when(source.notice(DAD, 3L)).thenThrow(new IllegalStateException("db"));
        doThrow(new IllegalStateException("db")).when(source).told(NOTICE, 9L);

        assertThat(told("질문", FRESH)).isEmpty();
        assertThatCode(() -> input.told(Optional.of(NOTICE), 9L)).doesNotThrowAnyException();
        doThrow(new IllegalStateException("db")).when(source).failedAfterTold(NOTICE);
        assertThatCode(() -> input.failedAfterTold(Optional.of(NOTICE))).doesNotThrowAnyException();
        doThrow(new IllegalStateException("db")).when(source).finished(9L, true);
        assertThatCode(() -> input.finished(Optional.of(NOTICE), 9L, true)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("기다리던 일을 안내받은 실행만 적어 둔다. 알릴 것이 없던 실행은 적지 않는다")
    void recordsToldRun() {
        input.told(Optional.empty(), 8L);
        input.told(Optional.of(NOTICE), 9L);

        verify(source).told(NOTICE, 9L);
        verify(questions).toldWaiting(9L);
        verify(questions, never()).toldWaiting(8L);
    }


    @Test
    @DisplayName("기다림을 끝내지 못해도 안내받은 실행은 적어 두고, 적지 못해도 답을 막지 않는다")
    void recordsToldRunApartFromWaiting() {
        doThrow(new IllegalStateException("db")).when(source).told(NOTICE, 9L);
        doThrow(new IllegalStateException("db")).when(questions).toldWaiting(9L);

        assertThatCode(() -> input.told(Optional.of(NOTICE), 9L)).doesNotThrowAnyException();

        verify(questions).toldWaiting(9L);
    }


    private Optional<WaitingNotice> told(String text, TurnIntent intent) {
        return input.waitingConnections(DAD, 3L, text, intent);
    }
}
