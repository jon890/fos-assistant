package com.bifos.assistant.orchestration.subtask.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubtaskWaitStateTest {


    @Test
    @DisplayName("마치지 못한 지시만 남으면 다시 실행하지 않고, 질문의 답이 생기면 그 지시를 앞에 붙여 함께 넘긴다")
    void joinsPendingInstructionWithAnswer() {
        var alone = new SubtaskWaitState(false, false, List.of(), false, false, null, "[결제 확인]");
        assertThat(alone.resumable()).isFalse();
        assertThat(alone.blocked()).isTrue();

        var answered = new SubtaskWaitState(false, false, List.of("질문의 답"), false, false, null, alone.pending());
        assertThat(answered.resumable()).isTrue();
        assertThat(answered.inputs()).containsExactly("[결제 확인]", "질문의 답");
    }
}
