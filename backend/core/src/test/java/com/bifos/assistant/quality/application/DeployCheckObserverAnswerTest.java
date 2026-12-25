package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.application.dto.MessageSlice;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 품질 문항의 마지막 실행이 답을 남겼는지 대화 기록에서 읽는 것을 본다. */
class DeployCheckObserverAnswerTest {

    private static final Long CONVERSATION = 31L;
    private static final CurrentUser EVALUATION = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final ChatService chat = mock(ChatService.class);
    private final DeployCheckObserver observer = new DeployCheckObserver(null, null, null, chat, null, null, null, null, null, null, null, null);


    @Test
    @DisplayName("다른 실행의 답이나 사용자 글이 아니라 그 실행 번호의 비서 답만 보고, 글이 비었거나 답이 없으면 없는 것으로 본다")
    void looksOnlyAtAnswerOfThatExecution() {
        when(chat.history(EVALUATION, CONVERSATION, MessageCursor.ALL)).thenReturn(new MessageSlice(List.of(
            answer("앞 답", 501L), answer("  ", 502L), ChatMessage.fromSystem(CONVERSATION, "알림", Instant.EPOCH), answer("마지막 답", 503L)),
            false, false));

        assertThat(observer.answerMissing(EVALUATION, CONVERSATION, 501L)).as("답이 있는 실행").isFalse();
        assertThat(observer.answerMissing(EVALUATION, CONVERSATION, 502L)).as("앞뒤 실행만 답했고 이 실행의 글은 비었다").isTrue();
        assertThat(observer.answerMissing(EVALUATION, CONVERSATION, 503L)).as("빈 답 뒤에 답한 실행").isFalse();
        assertThat(observer.answerMissing(EVALUATION, CONVERSATION, 504L)).as("답 메시지가 없는 실행").isTrue();
    }


    private static ChatMessage answer(String text, Long executionId) {
        return ChatMessage.fromAssistant(CONVERSATION, text, executionId, Instant.EPOCH);
    }
}
