package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.delivery.application.dto.DeliveryAttemptRef;
import com.bifos.assistant.context.application.dto.AssembledContext;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChatTurnQuestionTest {

    @Test
    @DisplayName("새 질문과 다시 생성만 turn 글을 질문으로 넘기고 자동 turn 은 질문 없이 조립한다")
    void passesQuestionOnlyForUserTurns() {
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.Fresh(), "타이어 언제 갈았지")).isEqualTo("타이어 언제 갈았지");
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.Fresh(List.of(1L, 2L)), "합친 글")).isEqualTo("합친 글");
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.Regenerate(null, null), "다시 묻는 글")).isEqualTo("다시 묻는 글");
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.Scheduled("예약 작업"), "예약 지시")).isNull();
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.DelegationResults(new DeliveryAttemptRef(1L, 1), false, List.of()), "결과 전달")).isNull();
        assertThat(ChatTurnRunner.questionOf(new TurnIntent.ProactiveCheck(null), "살펴보기")).isNull();
    }


    @Test
    @DisplayName("관련 기억 글이 있으면 맨 앞에 두고 사용자 글 앞에 [사용자 메시지] 표지를 한 번만 둔다")
    void putsTurnMemoryBeforeUserMessageLabel() {
        String memory = "[질문과 관련된 기억]\n아래 줄들은 기억이다.\n\n- [3] 자동차: 타이어를 갈았다";
        AssembledContext withMemory = new AssembledContext("지침", 2, List.of(), null, memory);
        String label = MentionInputs.USER_MESSAGE_LABEL;

        // 앞 단락이 없으면 표지를 붙여 기억과 질문을 가른다
        assertThat(ChatTurnRunner.questionInput(withMemory, "", "타이어 언제 갈았지"))
            .isEqualTo(memory + "\n\n" + label + "타이어 언제 갈았지");
        // 앞 단락이 이미 표지로 끝나면 다시 붙이지 않는다
        assertThat(ChatTurnRunner.questionInput(withMemory, "[어제까지 요약]\n요약\n\n" + label, "질문"))
            .isEqualTo(memory + "\n\n[어제까지 요약]\n요약\n\n" + label + "질문");
        // 표지 없이 끝나는 앞 단락 뒤에도 표지를 둔다
        assertThat(ChatTurnRunner.questionInput(withMemory, "[맡긴 결과]\n결과\n\n", "질문"))
            .isEqualTo(memory + "\n\n[맡긴 결과]\n결과\n\n" + label + "질문");
        // 기억 글이 없으면 지금까지와 같은 입력이다
        assertThat(ChatTurnRunner.questionInput(new AssembledContext("지침", 2), "", "질문")).isEqualTo("질문");
    }


    @Test
    @DisplayName("예약 작업, 먼저 살펴보기, 사람이 없는 트리의 결과를 전하는 turn 만 사람이 없는 실행이다")
    void marksOnlyUnattendedIntents() {
        DeliveryAttemptRef attempt = new DeliveryAttemptRef(1L, 1);

        assertThat(TurnIntent.unattended(new TurnIntent.Scheduled("예약 작업"))).isTrue();
        assertThat(TurnIntent.unattended(new TurnIntent.ProactiveCheck(null))).isTrue();
        assertThat(TurnIntent.unattended(new TurnIntent.DelegationResults(attempt, false, List.of(), true))).isTrue();
        // 승인 결과만 전하는 turn 과 사람이 누른 다시 전달은 사람이 있는 실행이다.
        assertThat(TurnIntent.unattended(new TurnIntent.DelegationResults(attempt, false, List.of()))).isFalse();
        assertThat(TurnIntent.unattended(new TurnIntent.DelegationResults(attempt, true, List.of(), false))).isFalse();
        assertThat(TurnIntent.unattended(new TurnIntent.Fresh())).isFalse();
        assertThat(TurnIntent.unattended(new TurnIntent.Regenerate(null, null))).isFalse();
    }
}
