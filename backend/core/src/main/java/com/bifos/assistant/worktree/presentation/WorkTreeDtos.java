package com.bifos.assistant.worktree.presentation;

import com.bifos.assistant.shared.contract.common.ActionView;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 작업 보드 경로의 요청과 응답 모양이다. 계약은 {@code contracts/control-plane/agent.yaml} 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WorkTreeDtos {

    /** @param conversationId 다시 시도 글을 보낼 대화의 공개 번호 */
    public record ApprovalRetryRequest(@NotNull UUID conversationId) {
    }

    /**
     * @param pendingId 대기 줄에 더한 다시 시도 글의 번호
     * @param action 확인한 승인 줄
     */
    public record ApprovalRetryView(Long pendingId, ActionView action) {
    }
}
