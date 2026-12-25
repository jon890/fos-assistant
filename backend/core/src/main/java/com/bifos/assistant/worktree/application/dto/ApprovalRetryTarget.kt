package com.bifos.assistant.worktree.application.dto

import com.bifos.assistant.shared.contract.agent.WorkTreeItem
import com.bifos.assistant.shared.contract.agent.WorkTreeStep
import java.util.UUID

/**
 * 「다시 시도」 와 「닫기」 의 대상이다. 작업 트리에서 실행하지 못한 승인 한 줄이 든 작업을 찾은 결과다(웹의 `findRetryTarget` 과 같다).
 *
 * @param item 그 줄이 든 대기나 진행 중 작업
 * @param step 승인 묶음의 그 건이나 맡긴 일의 실패가 든 단계. 승인 한 건이면 null
 * @param actionId 승인 줄의 공개 번호
 * @param refusal 실행하지 못한 까닭 코드
 * @param retry 지금 다시 시도할 수 있다. 작업 트리의 `retry` 그대로다
 */
@JvmRecord
data class ApprovalRetryTarget(
    val item: WorkTreeItem,
    val step: WorkTreeStep?,
    val actionId: UUID,
    val refusal: String,
    val retry: Boolean,
)
