package com.bifos.assistant.admin.instruction.presentation;

import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 지시문 API 의 요청이다. 응답은 계약에서 만든 record 를 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InstructionAdminDtos {

    /** 저장 요청이다. {@code revision} 은 화면이 읽은 버전이다. {@code confirmed} 를 빼면 아무것도 확인하지 않은 것이다. */
    public record InstructionSaveRequest(String body, @NotNull Integer revision, @Valid InstructionConfirmation confirmed) {

        public InstructionSaveRequest {
            confirmed = confirmed == null ? InstructionConfirmation.NONE : confirmed;
        }
    }

    /** 이력의 버전으로 되돌리는 요청이다. */
    public record InstructionRestoreRequest(@NotNull Integer toRevision, @NotNull Integer revision, @Valid InstructionConfirmation confirmed) {

        public InstructionRestoreRequest {
            confirmed = confirmed == null ? InstructionConfirmation.NONE : confirmed;
        }
    }
}
