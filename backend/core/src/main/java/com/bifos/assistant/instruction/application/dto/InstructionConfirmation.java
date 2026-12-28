package com.bifos.assistant.instruction.application.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Optional;

/**
 * 관리자가 읽고 확인한 것이다. 확인할 것이 여기 빠졌으면 저장하지 않는다. "모두 확인" 같은 값은 없다.
 *
 * @param guards 바뀌거나 빠진 보호 문장마다의 답
 */
public record InstructionConfirmation(List<@Valid Guard> guards) {

    /** 아무것도 확인하지 않았다. */
    public static final InstructionConfirmation NONE = new InstructionConfirmation(null);


    /**
     * 보호 문장 하나의 답이다.
     *
     * @param text 바뀌거나 빠진 보호 문장
     * @param newText 새 보호 문장으로 지정할 본문의 문장. null 이면 보호 문장 없이 저장한다
     */
    public record Guard(@NotBlank String text, String newText) {
    }


    public InstructionConfirmation {
        guards = guards == null ? List.of() : List.copyOf(guards);
    }


    /** 그 보호 문장에 한 답이다. 답하지 않았으면 빈 값이다. */
    public Optional<Guard> of(String guard) {
        return guards.stream().filter(answer -> answer.text().equals(guard)).findFirst();
    }
}
