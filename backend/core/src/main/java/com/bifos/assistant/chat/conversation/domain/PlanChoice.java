package com.bifos.assistant.chat.conversation.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.stream.Collectors;

/** 계획을 고쳐 달라는 글과 함께 보낸 임시 조건이다. 사용자 메시지에는 저장하지 않는다. */
public record PlanChoice(@NotBlank @Size(max = 40) String label, @NotBlank @Size(max = 100) String value) {

    public static String section(List<PlanChoice> choices, String heading) {
        if (choices == null || choices.isEmpty()) {
            return "";
        }
        return "\n\n사용자가 계획 카드에서 고르던 조건" + heading + ":\n" + choices.stream()
            .map(choice -> "- " + choice.label() + ": " + choice.value())
            .collect(Collectors.joining("\n"));
    }
}
