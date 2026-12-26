package com.bifos.assistant.proactive.check.briefing.application;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 아침 브리핑 한 번의 {@link CheckKind} 를 만든다. */
@Component
@RequiredArgsConstructor
public class BriefingChecks {

    private final InstructionSets instructions;
    private final BriefingFinish finish;
    private final BriefingWebOutcomes webOutcomes;
    private final BriefingWebServices webServices;


    /** @param delegates 맡길 수 있는 전문 에이전트의 번호와 code */
    public CheckKind of(List<Delegate> delegates, BriefingContext context) {
        return new BriefingCheck(instructions.current(), List.copyOf(delegates), context, finish, webOutcomes, webServices);
    }
}
