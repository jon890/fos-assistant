package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.contract.common.InstructionConfirmGuard;
import com.bifos.assistant.shared.contract.common.InstructionConfirmView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;

/** 관리자가 확인하지 않은 보호 문장이 있어 저장하지 않았다. 응답에 그것을 담는다. 메시지에는 글을 담지 않는다. */
public class InstructionConfirmRequired extends ApiException {

    private final InstructionConfirmView view;


    public InstructionConfirmRequired(List<InstructionGuard> guards) {
        super(ErrorCode.INSTRUCTION_CONFIRM_REQUIRED, guards.size() + " guard sentences need confirmation");
        view = new InstructionConfirmView(guards.stream().map(guard -> new InstructionConfirmGuard(guard.text(), guard.keeps())).toList());
    }


    @Override
    public InstructionConfirmView instructionConfirm() {
        return view;
    }
}
