package com.bifos.assistant.worktree.presentation

import jakarta.validation.constraints.NotNull
import java.util.UUID

/** 작업 보드 경로의 요청과 응답 모양이다. 계약은 `contracts/control-plane/agent.yaml` 이 갖는다. */
object WorkTreeDtos {

    /** @param conversationId 다시 시도 글을 보낼 대화의 공개 번호. 본문에 없으면 null 로 들어와 `@Valid` 가 거절한다 */
    @JvmRecord
    data class ApprovalRetryRequest(@field:NotNull val conversationId: UUID?)
}
