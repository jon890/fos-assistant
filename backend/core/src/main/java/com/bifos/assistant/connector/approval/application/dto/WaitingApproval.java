package com.bifos.assistant.connector.approval.application.dto;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import java.time.Instant;
import java.util.UUID;

/**
 * 작업 보드가 읽는 판정 줄 하나다. 승인 줄과 넘기기 줄이다. 인자와 결과 본문은 담지 않는다(docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」).
 *
 * @param rowId 줄 번호. 승인 묶음의 열쇠를 묶음에서 가장 먼저 만든 줄로 정할 때 쓴다
 * @param originExecutionId 그 카드를 띄운 실행
 * @param conversationId 그 카드가 있는 대화
 * @param pluginName 플러그인 manifest 의 이름. 카탈로그를 읽지 못했거나 비었으면 {@code connectorId}
 * @param toolName 원래 도구 이름. 확인하지 못한 호출은 null
 * @param title 승인 카드의 제목과 같은 글. 승인 줄이 아니면 null
 * @param status 승인 줄의 상태. 넘기기만 있는 줄이면 null
 * @param errorCode 시스템이 거절한 줄의 까닭
 * @param need 넘기기의 단계. 넘기지 않은 줄이면 null
 * @param handoffAt 넘기기를 적은 시각. 넘기지 않은 줄이면 null
 * @param handoffClosedAt 넘기기를 닫은 시각. 열려 있거나 넘기지 않은 줄이면 null
 * @param acknowledgedAt 주인이 결과 모름이나 실행하지 못한 줄을 확인한 시각
 * @param contentDraft 원고 저장 job 이 연결된 줄인가
 * @param label 승인 묶음에서 이 건을 가리키는 이름({@code ApprovalItemLabel}). 승인 줄이 아니거나 보일 인자가 없으면 null
 */
public record WaitingApproval(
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
    HandoffNeed need,
    Instant handoffAt,
    Instant handoffClosedAt,
    Instant acknowledgedAt,
    Instant createdAt,
    Instant decidedAt,
    Instant executedAt,
    boolean contentDraft,
    String label) {

    /** 승인 줄인가. 넘기기만 있는 줄이면 거짓이다. */
    public boolean approval() {
        return status != null;
    }


    /** 닫히지 않은 넘기기가 있는가. */
    public boolean openHandoff() {
        return need != null && handoffClosedAt == null;
    }
}
