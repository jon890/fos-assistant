package com.bifos.assistant.chat.turn.application.dto;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.TASK_STEPS;

import com.bifos.assistant.chat.conversation.domain.SuggestionStartText;
import com.bifos.assistant.instruction.domain.InstructionSet;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사람이 목표와 번호 단계를 함께 보낸 부탁을 따르는 법이다. 할 일 화면 추천 탭의 「시작하기」 가 목표 글 아래 「이렇게 해 줘」 와 번호 단계를 붙여 보낸다
 * (docs/features/agent/task-catalog/design.md 의 「시작 글과 비서의 지시」). 글은 {@code task-steps} 지시문이 갖는다. 이 기능만의 규칙이라
 * 지침 지문을 뜬 뒤 사람이 보낸 대화 turn 에만 붙인다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TaskStepsGuide {

    /** instructions 뒤에 안내를 붙인다. */
    public static String appendTo(String instructions, InstructionSet set) {
        String guide = TASK_STEPS.heading() + "\n\n" + set.part(TASK_STEPS, "rules", Map.of("head", SuggestionStartText.HEAD));
        return instructions == null || instructions.isBlank() ? guide : instructions + "\n\n" + guide;
    }
}
