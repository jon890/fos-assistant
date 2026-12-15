package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskStepsGuideTest {

    @Test
    @DisplayName("단계가 붙은 부탁의 안내는 단계 순서, 모르는 조건만 묻고 묻기 전에 찾지 않기, 출처 다시 읽기를 담는다")
    void guideCarriesTheThreeRules() {
        assertThat(TaskStepsGuide.GUIDE)
            .contains("이렇게 해 줘", "그 단계 순서대로", "같은 순서로")
            .contains("이 대화와 기억에 없는 조건만 묻는다", "찾기나 맡기기를 시작하지 않는다", "묻지 않고 그 단계를 넘긴다")
            .contains("출처를 다시 읽어", "되묻지 않는다");
    }


    @Test
    @DisplayName("비서 제안으로 시작한 글은 머리 글과 근거 한 줄로 알아보고, 그 근거를 출처로 다시 읽으며 되묻지 않는다")
    void guideReadsSuggestionHead() {
        assertThat(TaskStepsGuide.SUGGESTION_HEAD).isEqualTo("비서의 제안");
        assertThat(TaskStepsGuide.GUIDE).contains("「" + TaskStepsGuide.SUGGESTION_HEAD + "」 줄과 근거 한 줄로 시작하면", "근거를 출처로 다시 읽어");
    }


    @Test
    @DisplayName("안내는 지시 뒤에 빈 줄을 두고 붙고, 지시가 비었으면 안내만 남는다")
    void appendsAfterInstructions() {
        assertThat(TaskStepsGuide.appendTo("공통")).isEqualTo("공통\n\n" + TaskStepsGuide.GUIDE);
        assertThat(TaskStepsGuide.appendTo(null)).isEqualTo(TaskStepsGuide.GUIDE);
        assertThat(TaskStepsGuide.appendTo(" ")).isEqualTo(TaskStepsGuide.GUIDE);
    }
}
