package com.bifos.assistant.chat.conversation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 어떤 시각 뒤에 사용자가 직접 쓴 글이 있는지 세는 규칙이다. */
class TypedMessagesTest {

    private static final Instant AT = Instant.parse("2026-12-03T00:00:00Z");
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final TypedMessages typed = new TypedMessages(messages, mock(ConversationRepository.class));


    private static ChatMessage message(Long id, String text, Instant at) {
        ChatMessage message = ChatMessage.fromUser(40L, 7L, text, at);
        ReflectionTestUtils.setField(message, "id", id);
        return message;
    }


    /** 최근 것부터 준다. */
    private void saved(ChatMessage... newestFirst) {
        when(messages.findByConversationIdAndRoleAndSenderUserIdAndCreatedAtGreaterThanEqualOrderByIdDesc(eq(40L), eq(MessageRole.USER), eq(7L), eq(AT), any()))
            .thenReturn(List.of(newestFirst));
    }


    @Test
    @DisplayName("예약 작업의 지시처럼 서버가 대신 남긴 글과 바로 그 시각의 글은 뒤에 쓴 글로 세지 않는다")
    void countsOnlyTypedMessagesAfter() {
        saved(message(2L, "매일 뉴스 요약", AT.plusSeconds(5)).withSentParts(SentParts.ofSchedule("매일 뉴스 요약", AT.plusSeconds(5))), message(1L, "연결해 줘", AT));

        assertThat(typed.writtenAfter(7L, 40L, AT, Set.of())).isFalse();
    }


    @Test
    @DisplayName("지금 답하려는 글이 이미 저장돼 있으면 그 글은 빼고 세고, 앞서 쓴 다른 글이 있으면 센다")
    void leavesOutCurrentMessage() {
        saved(message(3L, "오늘 날씨는?", AT.plusSeconds(9)));
        assertThat(typed.writtenAfter(7L, 40L, AT, Set.of(3L))).isFalse();
        assertThat(typed.writtenAfter(7L, 40L, AT, Set.of())).isTrue();

        saved(message(3L, "오늘 날씨는?", AT.plusSeconds(9)), message(2L, "내일은?", AT.plusSeconds(5)));
        assertThat(typed.writtenAfter(7L, 40L, AT, Set.of(3L))).isTrue();
        assertThat(typed.since(7L, 40L, AT)).extracting(ChatMessage::id).as("보낸 순서").containsExactly(2L, 3L);
    }
}
