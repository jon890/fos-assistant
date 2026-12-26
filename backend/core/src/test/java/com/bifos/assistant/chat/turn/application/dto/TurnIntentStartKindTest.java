package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** turn 의 의도마다 하루 한도를 볼 시작 종류가 설계의 "시작 종류" 표와 같은지 본다. */
class TurnIntentStartKindTest {

    @Test
    @DisplayName("보내기와 다시 시도, 단추로 연 살펴보기는 새 요청이다")
    void newRequests() {
        assertThat(TurnIntent.startKind(new TurnIntent.Fresh())).isEqualTo(StartKind.NEW_REQUEST);
        assertThat(TurnIntent.startKind(new TurnIntent.RetryQuestion(null))).isEqualTo(StartKind.NEW_REQUEST);
        assertThat(TurnIntent.startKind(new TurnIntent.ProactiveCheck(check(true)))).isEqualTo(StartKind.NEW_REQUEST);
    }


    @Test
    @DisplayName("예약 작업과 스스로 연 살펴보기는 사람 없는 새 실행이다")
    void unattended() {
        assertThat(TurnIntent.startKind(new TurnIntent.Scheduled("알림"))).isEqualTo(StartKind.UNATTENDED);
        assertThat(TurnIntent.startKind(new TurnIntent.ProactiveCheck(check(false)))).isEqualTo(StartKind.UNATTENDED);
    }


    @Test
    @DisplayName("확인한 카드의 답과 맡긴 일의 결과 전하기는 이어 하기다")
    void continuations() {
        assertThat(TurnIntent.startKind(new TurnIntent.Fresh().withFollowed(List.of(7L)))).isEqualTo(StartKind.CONTINUATION);
        assertThat(TurnIntent.startKind(new TurnIntent.DelegationResults(null, false, List.of()))).isEqualTo(StartKind.CONTINUATION);
    }


    private static CheckTurn check(boolean startedByPerson) {
        CheckTurn check = mock(CheckTurn.class);
        when(check.startedByPerson()).thenReturn(startedByPerson);
        return check;
    }
}
