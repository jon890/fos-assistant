package com.bifos.assistant.proactive.check.suggest.application;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import java.util.List;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;

/** 비서 제안이다(ADR-20261208 / task-suggestions). 답 대신 그 줄의 봉인 칸에 카드를 남긴다(task-catalog 설계 「제안 결과 받기(PR3)」). */
@RequiredArgsConstructor
class TaskSuggestCheck implements CheckKind {

    private final InstructionSet set;
    private final List<Delegate> delegates;
    private final SuggestContext context;
    private final TaskSuggestReceiver receiver;
    private final TaskSuggestResults results;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.TASK_SUGGEST;
    }


    @Override
    public List<Delegate> delegates() {
        return delegates;
    }


    /** 도는 살펴보기 대신 그날 돌거나 결과를 낸 제안 줄이 있는지로 본다. */
    @Override
    public boolean busy(Long userId, BooleanSupplier running) {
        return results.taken(userId, context.dayStart());
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return TaskSuggestInstructions.taskSuggest(set, context);
    }


    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        receiver.started(check, context);
        return TaskSuggestInput.of(set.part(InstructionCatalog.TASK_SUGGESTIONS, "opening"), context, now.instant(), now.zone(), now.zoneName());
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        SuggestReceipt receipt = receiver.receive(check, output, context);
        return CheckKindAnswer.quiet(receipt.outcome(), receipt.invalid());
    }


    @Override
    public void closing(ProactiveCheck check) {
        receiver.ended(check);
    }
}
