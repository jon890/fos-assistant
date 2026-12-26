package com.bifos.assistant.proactive.check.watch.application;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.CheckKindAnswer;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.application.port.CheckKind;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;

/** 조건 지켜보기다. 답 대신 봉인 칸에 결과를 남기고, 알림은 예약 작업이 회차를 닫을 때 정한다. */
@RequiredArgsConstructor
class WatchCheck implements CheckKind {

    private final InstructionSet set;
    private final WatchContext context;
    private final WatchResults results;


    @Override
    public CheckTrigger trigger() {
        return CheckTrigger.WATCH;
    }


    /** 회차 줄이 겹치지 않게 묶고 동시에 도는 수는 백그라운드 자리가 막는다. */
    @Override
    public boolean busy(Long userId, BooleanSupplier running) {
        return false;
    }


    @Override
    public InstructionSet instructionSet() {
        return set;
    }


    @Override
    public String instructions(ProactiveCheck check) {
        return set.part(InstructionCatalog.WATCH, "rules");
    }


    @Override
    public String input(ProactiveCheck check, CheckNow now) {
        return WatchResults.input(set.part(InstructionCatalog.WATCH, "opening"), context, now);
    }


    @Override
    public CheckKindAnswer answer(ProactiveCheck check, Long executionId, String output) {
        SuggestReceipt receipt = results.receive(check, output);
        return CheckKindAnswer.quiet(receipt.outcome(), receipt.invalid());
    }
}
