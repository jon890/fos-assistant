package com.bifos.assistant.proactive.check.suggest.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.TASK_SUGGESTIONS;

import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 비서 제안의 Control Plane 지시를 조립한다. 글은 {@code task-suggestions} 지시문이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskSuggestInstructions {

    /** 비서 제안의 지시다. 예약 카드의 재료가 있을 때만 그 지시를 더한다. */
    static String taskSuggest(InstructionSet set, SuggestContext context) {
        String rules = set.part(TASK_SUGGESTIONS, "rules");
        return context.repeats().present() ? rules + "\n\n" + set.part(TASK_SUGGESTIONS, "repeat") : rules;
    }
}
