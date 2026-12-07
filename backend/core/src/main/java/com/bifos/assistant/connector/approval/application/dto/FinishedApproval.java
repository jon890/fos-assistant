package com.bifos.assistant.connector.approval.application.dto;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.time.Instant;
import java.util.UUID;

/**
 * 사람이 승인이나 거절을 눌렀거나 기한이 지나 끝난 승인 줄 하나다. 완료한 일이 읽는다. 인자와 결과 본문은 담지 않는다.
 *
 * @param rowId 줄 번호. 승인 묶음의 열쇠를 묶음에서 가장 먼저 만든 줄로 정할 때 쓴다
 * @param originExecutionId 승인 카드를 띄운 실행
 * @param conversationId 그 카드가 있던 대화. 없으면 null
 * @param pluginName 플러그인 manifest 의 이름. 카탈로그를 읽지 못했거나 비었으면 {@code connectorId}
 * @param toolName 원래 도구 이름. 확인하지 못한 호출은 null
 * @param title 승인 카드의 제목과 같은 글
 * @param status {@code SUCCEEDED}, {@code FAILED}, 주인이 확인한 {@code UNKNOWN}, {@code REJECTED}, {@code EXPIRED} 가운데 하나
 * @param errorCode 시스템이 거절한 줄의 까닭. 사람이 거절했거나 실행한 줄은 null 일 수 있다
 * @param endedAt 끝난 시각. 실행 시각, 확인 시각, 넘기기를 닫은 시각, 결정 시각 가운데 가장 늦은 것이다
 * @param contentDraft 원고 저장 job 이 연결된 줄인가
 * @param label 승인 묶음에서 이 건을 가리키는 이름({@code ApprovalItemLabel}). 보일 인자가 없으면 null
 */
public record FinishedApproval(
    Long rowId,
    UUID publicId,
    Long originExecutionId,
    Long conversationId,
    String connectorId,
    String pluginName,
    String toolName,
    String title,
    ToolRisk risk,
    ActionStatus status,
    String errorCode,
    Instant endedAt,
    boolean contentDraft,
    String label) {

    /** 사람이 승인해 실행까지 간 줄인가. */
    public boolean executed() {
        return status == ActionStatus.SUCCEEDED || status == ActionStatus.FAILED || status == ActionStatus.UNKNOWN;
    }
}
