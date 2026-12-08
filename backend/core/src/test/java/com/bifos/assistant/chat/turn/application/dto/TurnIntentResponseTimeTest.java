package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 어느 turn 의 응답 시간을 재는지 고정한다(응답 시간 추이 스펙 REQ1, DECISION26). */
class TurnIntentResponseTimeTest {

    @Test
    @DisplayName("사람이 보낸 새 글과 답을 받지 못한 질문의 다시 시도는 잰다")
    void personTurnsAreMeasured() {
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.Fresh())).isEqualTo(ResponseTimeMode.ANY_USER);
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.Regenerate(null, mock(ChatMessage.class)))).isEqualTo(ResponseTimeMode.ANY_USER);
    }


    @Test
    @DisplayName("이미 받은 답을 다시 만들기, 결과 전달, 살펴보기, 로그인 뒤 이어 가기, 마무리 답은 재지 않는다")
    void automaticTurnsAreNotMeasured() {
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.Regenerate(mock(ChatMessage.class), mock(ChatMessage.class))))
            .isEqualTo(ResponseTimeMode.NONE);
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.DelegationResults(null, false, List.of()))).isEqualTo(ResponseTimeMode.NONE);
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.ProactiveCheck(null))).isEqualTo(ResponseTimeMode.NONE);
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.LoginContinuation(7L))).isEqualTo(ResponseTimeMode.NONE);
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.StopReply())).isEqualTo(ResponseTimeMode.NONE);
    }


    @Test
    @DisplayName("예약 turn 은 평가 전용 사용자의 예약 문항만 잰다")
    void scheduledIsEvaluationOnly() {
        assertThat(TurnIntent.responseTimeMode(new TurnIntent.Scheduled("알림"))).isEqualTo(ResponseTimeMode.EVALUATION_ONLY);
    }
}
