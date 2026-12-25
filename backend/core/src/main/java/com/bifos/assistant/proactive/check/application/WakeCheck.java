package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;

/** 단추나 매일 깨우기가 연 살펴보기다({@link CheckTrigger#WAKE_TRIGGERS}). */
class WakeCheck implements CheckKind {

    static final String OPENING = "먼저 살펴보기를 시작한다. 아래 맥락을 보고 이번에 살펴볼 것을 골라 Control Plane 지시대로 살펴본다.";

    private final CurrentUser owner;
    private final Long agentId;
    private final CheckTrigger trigger;
    private final ProactiveCheckRun.Deps deps;
    private final ProactiveCheckResults results;


    WakeCheck(CurrentUser owner, Long agentId, CheckTrigger trigger, ProactiveCheckRun.Deps deps) {
        this.owner = owner;
        this.agentId = agentId;
        this.trigger = trigger;
        this.deps = deps;
        this.results = new ProactiveCheckResults(null, deps);
    }


    @Override
    public CheckTrigger trigger() {
        return trigger;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return ProactiveCheckInstructions.instructions(trigger.viewOnly());
    }


    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        return new ProactiveCheckInput(owner, agentId, check, null, deps).buildInput(now.instant());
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
