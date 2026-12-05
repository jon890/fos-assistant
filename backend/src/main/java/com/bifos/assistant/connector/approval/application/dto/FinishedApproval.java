package com.bifos.assistant.connector.approval.application.dto;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.time.Instant;
import java.util.UUID;

/**
 * 사람이 승인을 눌러 실행이 끝난 승인 줄 하나다. 완료한 일이 읽는다. 인자와 결과 본문은 담지 않는다.
 *
 * @param originExecutionId 승인 카드를 띄운 실행
 * @param conversationId 그 카드가 있던 대화. 없으면 null
 * @param pluginName 플러그인 manifest 의 이름. 카탈로그를 읽지 못했거나 비었으면 {@code connectorId}
 * @param toolName 원래 도구 이름. 확인하지 못한 호출은 null
 * @param title 승인 카드의 제목과 같은 글
 * @param status {@code SUCCEEDED}, {@code FAILED}, {@code UNKNOWN} 가운데 하나
 * @param contentDraft 원고 저장 job 이 연결된 줄인가
 * @param label 승인 묶음에서 이 건을 가리키는 이름({@code ApprovalItemLabel}). 보일 인자가 없으면 null
 */
public record FinishedApproval(
    UUID publicId,
    Long originExecutionId,
    Long conversationId,
    String connectorId,
    String pluginName,
    String toolName,
    String title,
    ToolRisk risk,
    ActionStatus status,
    Instant executedAt,
    boolean contentDraft,
    String label) {
}
