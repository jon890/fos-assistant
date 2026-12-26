package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 비서 제안 한 번의 {@link CheckKind} 를 만든다. */
@Component
@RequiredArgsConstructor
public class TaskSuggestChecks {

    private final InstructionSets instructions;
    private final TaskSuggestReceiver receiver;
    private final TaskSuggestResults results;


    /** @param delegates 맡길 수 있는 전문 에이전트의 번호와 code */
    public CheckKind of(List<Delegate> delegates, SuggestContext context) {
        return new TaskSuggestCheck(instructions.current(), List.copyOf(delegates), context, receiver, results);
    }
}
