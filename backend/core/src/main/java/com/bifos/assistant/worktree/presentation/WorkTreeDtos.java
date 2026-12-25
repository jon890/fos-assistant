package com.bifos.assistant.worktree.presentation;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 작업 보드 경로의 요청과 응답 모양이다. 계약은 {@code contracts/control-plane/agent/work-tree.yaml} 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WorkTreeDtos {

    /** @param conversationId 다시 시도 글을 보낼 대화의 공개 번호 */
    public record ApprovalRetryRequest(@NotNull UUID conversationId) {
    }
}
