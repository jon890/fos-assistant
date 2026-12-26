package com.bifos.assistant.proactive.check.watch.application;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 조건 지켜보기 한 번의 {@link CheckKind} 를 만든다. */
@Component
@RequiredArgsConstructor
public class WatchChecks {

    private final InstructionSets instructions;
    private final WatchResults results;


    public CheckKind of(WatchContext context) {
        return new WatchCheck(instructions.current(), context, results);
    }
}
