package com.bifos.assistant.proactive.check.memoryjob.application;

import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import lombok.RequiredArgsConstructor;

/** 프로필 처음 나누기와 다시 나누기다. 입력과 결과는 {@link ProfileSeedTurns} 가 든 묶음으로 만든다. */
@RequiredArgsConstructor
class ProfileSeedCheck implements CheckKind {

    private final ProfileSeedTurns turns;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.PROFILE_SEED;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return MemoryJobInstructions.PROFILE_SEED_RULES;
    }


    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        return turns.input(check);
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        SuggestReceipt receipt = turns.receive(check, output);
        return CheckKindAnswer.quiet(receipt.outcome(), receipt.invalid());
    }
}
