package com.bifos.assistant.chat.conversation.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 계획을 고쳐 달라는 글과 함께 보낸 임시 조건이다. 사용자 메시지에는 저장하지 않는다. */
public record PlanChoice(@NotBlank @Size(max = 40) String label, @NotBlank @Size(max = 100) String value) {
}
