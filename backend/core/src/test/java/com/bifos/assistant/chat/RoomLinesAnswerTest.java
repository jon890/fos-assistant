package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 다시 생성과 마무리 답이 마지막 질문을 찾을 때 건너뛰는 줄을 본다(mid-turn-message 설계 「말풍선의 한 줄」). */
class RoomLinesAnswerTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");


    private static ChatMessage steered(SteerState state) {
        return ChatMessage.fromSteer(1L, 2L, "그만해", 3L, state, null, NOW);
    }


    @Test
    @DisplayName("멈췄어요와 이미 답이 끝났어요 행은 비서에게 보내지 않은 글이라 마지막 질문으로 보지 않는다")
    void unsentMidTurnRowsAreSkipped() {
        assertThat(RoomLines.skippedForAnswer(steered(SteerState.STOPPED))).isTrue();
        assertThat(RoomLines.skippedForAnswer(steered(SteerState.ALREADY_DONE))).isTrue();
    }


    @Test
    @DisplayName("보통 사용자 글과 답에 반영한 글은 건너뛰지 않는다")
    void sentRowsAreKept() {
        assertThat(RoomLines.skippedForAnswer(ChatMessage.fromUser(1L, 2L, "질문", NOW))).isFalse();
        assertThat(RoomLines.skippedForAnswer(steered(SteerState.DELIVERED))).isFalse();
        assertThat(RoomLines.skippedForAnswer(steered(SteerState.RESENT))).isFalse();
    }
}
