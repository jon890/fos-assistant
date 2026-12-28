package com.bifos.assistant.proactive.check.memoryjob.application.service;

import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.memoryjob.application.service.MemoryOrganizeProgress;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 기억 작업({@link CheckTrigger#MEMORY_JOBS}) 한 번의 {@link CheckKind} 를 만든다. */
@Component
@RequiredArgsConstructor
public class MemoryJobChecks {

    private final InstructionSets instructions;
    private final FollowUpService followUps;
    private final MemoryOrganizing organizing;
    private final MemoryOrganizeProgress organizeProgress;
    private final ProfileSeedTurns profileSeeds;


    public CheckKind of(CheckTrigger trigger) {
        return switch (trigger) {
            case KNOWLEDGE_SEED -> new KnowledgeSeedCheck(instructions.current(), followUps);
            case MEMORY_ORGANIZE -> new MemoryOrganizeCheck(instructions.current(), organizing, organizeProgress);
            case PROFILE_SEED -> new ProfileSeedCheck(instructions.current(), profileSeeds);
            default -> throw new IllegalArgumentException("기억 작업이 아닌 계기다: " + trigger);
        };
    }
}
