package com.bifos.assistant.proactive.check.memoryjob.application;

import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 기억 작업({@link CheckTrigger#MEMORY_JOBS}) 한 번의 {@link CheckKind} 를 만든다. */
@Component
@RequiredArgsConstructor
public class MemoryJobChecks {

    private final FollowUpService followUps;
    private final MemoryOrganizing organizing;
    private final ProfileSeedTurns profileSeeds;


    public CheckKind of(CheckTrigger trigger) {
        return switch (trigger) {
            case KNOWLEDGE_SEED -> new KnowledgeSeedCheck(followUps);
            case MEMORY_ORGANIZE -> new MemoryOrganizeCheck(organizing);
            case PROFILE_SEED -> new ProfileSeedCheck(profileSeeds);
            default -> throw new IllegalArgumentException("기억 작업이 아닌 계기다: " + trigger);
        };
    }
}
