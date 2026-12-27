package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;

/** 사건 감지가 새 항목으로 연 사건 실행이다(ADR-20261105 / event-watch). 알림은 {@link CheckResultMessages} 가 결과 메시지와 함께 정한다. */
class EventCheck implements CheckKind {

    private final InstructionSet set;
    private final CurrentUser owner;
    private final Long agentId;
    private final EventBatch batch;
    private final ProactiveCheckRun.Deps deps;
    private final ProactiveCheckResults results;


    EventCheck(InstructionSet set, CurrentUser owner, Long agentId, EventBatch batch, ProactiveCheckRun.Deps deps) {
        this.set = set;
        this.owner = owner;
        this.agentId = agentId;
        this.batch = batch;
        this.deps = deps;
        this.results = new ProactiveCheckResults(batch, deps);
    }


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.EVENT;
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return ProactiveCheckInstructions.event(set, trigger().viewOnly());
    }


    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        return new ProactiveCheckInput(set, owner, agentId, check, batch, deps).buildInput(now);
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        return results.answer(check, executionId, output);
    }


    @Override
    public void answerSaved(ProactiveCheck check) {
        results.saveSuggestions(check);
    }
}
