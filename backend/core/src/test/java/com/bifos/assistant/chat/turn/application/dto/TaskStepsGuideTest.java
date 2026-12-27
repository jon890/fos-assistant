package com.bifos.assistant.chat.turn.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskStepsGuideTest {

    private static final InstructionSet SET = InstructionTestSupport.sets().current();
    private static final String GUIDE = "# 단계가 붙은 부탁\n\n" + SET.part(InstructionCatalog.TASK_STEPS, "rules", Map.of("head", SuggestionStartText.HEAD));


    @Test
    @DisplayName("단계가 붙은 부탁의 안내는 단계 순서, 모르는 조건만 묻기, 출처 다시 읽기를 담는다")
    void guideCarriesTheThreeRules() {
        assertThat(GUIDE)
            .contains("이렇게 해 줘", "그 단계 순서대로", "같은 순서로")
            .contains("이 대화와 기억에 없는 조건만 묻는다", "먼저 찾아볼 수 있는 것은 찾아보고", "묻지 않고 그 단계를 넘긴다")
            .contains("출처를 다시 읽어", "되묻지 않는다");
    }


    @Test
    @DisplayName("단계 안내는 비서 제안으로 시작한 글의 머리 글을 담는다")
    void guideReadsSuggestionHead() {
        assertThat(GUIDE).contains(SuggestionStartText.HEAD);
    }


    @Test
    @DisplayName("안내는 지시 뒤에 빈 줄을 두고 붙고, 지시가 비었으면 안내만 남는다")
    void appendsAfterInstructions() {
        assertThat(TaskStepsGuide.appendTo("공통", SET)).isEqualTo("공통\n\n" + GUIDE);
        assertThat(TaskStepsGuide.appendTo(null, SET)).isEqualTo(GUIDE);
        assertThat(TaskStepsGuide.appendTo(" ", SET)).isEqualTo(GUIDE);
    }
}
