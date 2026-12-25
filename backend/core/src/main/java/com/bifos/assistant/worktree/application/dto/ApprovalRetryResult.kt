package com.bifos.assistant.worktree.application.dto

import com.bifos.assistant.connector.action.application.dto.ConnectorActionView

/**
 * 「다시 시도」 의 결과다.
 *
 * @param pendingId 대기 줄에 더한 다시 시도 글의 번호
 * @param action 확인한 승인 줄
 */
@JvmRecord
data class ApprovalRetryResult(val pendingId: Long, val action: ConnectorActionView)
