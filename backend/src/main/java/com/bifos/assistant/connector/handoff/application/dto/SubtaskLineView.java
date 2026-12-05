package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import java.util.List;
import java.util.UUID;

/**
 * 일 카드의 하위 작업 줄 하나다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」). 화면은 큰 작업 카드 단계가 그린다.
 *
 * @param progress 진행 중이거나 확인 필요인 줄의 한 줄. 없으면 null
 * @param handoffIds 이 줄의 열린 넘기기 공개 번호
 * @param approvalIds 이 줄의 승인 카드 공개 번호
 * @param asks 이 줄의 하위 작업 실행(자신과 손자)이 올린 질문. 올린 순서다
 */
public record SubtaskLineView(
    Long subtaskId,
    String name,
    AgentLabel agent,
    SubtaskLineState state,
    TaskCardProgress progress,
    List<UUID> handoffIds,
    List<UUID> approvalIds,
    List<WorkAskView> asks) {

    public SubtaskLineView {
        handoffIds = List.copyOf(handoffIds);
        approvalIds = List.copyOf(approvalIds);
        asks = asks == null ? List.of() : List.copyOf(asks);
    }
}
