package com.bifos.assistant.chat.nextturn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.usage.execution.infra.repository.ConversationSessionExecutions;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RoomOpenEndsTest {

    private static final Instant SESSION_START = Instant.parse("2026-11-11T01:00:00Z");

    private final RoomContext roomContext = mock(RoomContext.class);
    private final HeldContinuations held = mock(HeldContinuations.class);
    private final WaitingAsksSource asks = mock(WaitingAsksSource.class);
    private final RoomCards cards = mock(RoomCards.class);
    private final Conversation room = mock(Conversation.class);
    private final RoomOpenEnds openEnds = new RoomOpenEnds(
        mock(ChatMessageRepository.class), mock(ConversationSessionExecutions.class), roomContext, List.of(held), asks, List.of(cards));


    @BeforeEach
    void setUp() {
        when(room.id()).thenReturn(2L);
        when(room.userId()).thenReturn(1L);
        when(roomContext.sessionStartedAt(any())).thenReturn(Optional.of(SESSION_START));
    }


    @ParameterizedTest(name = "session 시작 {0}초 뒤에 올린 질문이면 {1}")
    @CsvSource({"-1, false", "0, true", "60, true"})
    @DisplayName("맡은 에이전트의 답 없는 질문은 지금 session 에서 올린 것만 이어질 일로 본다")
    void onlyAsksOfCurrentSessionCount(long afterStart, boolean open) {
        when(asks.waiting(1L, 2L)).thenReturn(
            List.of(new WaitingAsk(7L, 41L, "가계부 정리", "가계부 담당", SESSION_START.plusSeconds(afterStart), List.of())));

        assertThat(openEnds.any(room)).isEqualTo(open);
    }


    @Test
    @DisplayName("카드를 갖는 기능에 지금 session 이 시작한 시각을 넘겨 묻는다")
    void cardsAreAskedFromSessionStart() {
        assertThat(openEnds.any(room)).isFalse();

        when(cards.anyOpen(1L, 2L, SESSION_START)).thenReturn(true);

        assertThat(openEnds.any(room)).isTrue();
    }


    @Test
    @DisplayName("대화가 바빠 미뤄 둔 이어 가기가 있으면 이어질 일이 남은 방이다")
    void heldContinuationCounts() {
        when(held.conversations()).thenReturn(Set.of(2L));

        assertThat(openEnds.any(room)).isTrue();
    }
}
