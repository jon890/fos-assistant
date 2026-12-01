package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 대화의 맡긴 일 카드 하나다. 저장하지 않고 실행 줄과 판정 줄에서 만든다(docs/features/chat/mobile-default-chat/design.md 의 「맡긴 일 카드의
 * 상태 모델」).
 *
 * @param taskId 카드의 기준 실행 번호. 맡긴 자식 실행이거나, 비서가 플러그인을 바로 불러 멈춘 turn 의 루트 실행이다
 * @param answerExecutionId 카드를 그 아래에 그릴 답의 실행 번호. 이어 가도 바뀌지 않는다
 * @param agent 맡은 에이전트의 이름표. 루트 실행이 기준이면 그 대화의 에이전트다
 * @param handoffIds 카드 안에 보일 열린 넘기기의 공개 번호
 * @param approvalIds 카드 안에 보일 승인 줄의 공개 번호. 기다리거나 도는 줄이고, 그만둔 카드면 거절된 줄도 든다
 * @param resultMessageId 끝난 카드의 「결과 보기」 가 갈 메시지. 결과 도착 알림 줄로 왔을 때만 찬다
 * @param resultExecutionId 끝난 카드의 「결과 보기」 가 갈 답의 실행 번호. {@code resultMessageId} 가 없을 때 찬다
 * @param progress 진행 중이거나 확인 필요인 카드의 한 줄. 끝난 카드이거나 안내도 도구도 없으면 null
 */
public record TaskCardView(
    Long taskId,
    Long answerExecutionId,
    TaskCardState state,
    AgentLabel agent,
    Instant startedAt,
    List<UUID> handoffIds,
    List<UUID> approvalIds,
    Long resultMessageId,
    Long resultExecutionId,
    TaskCardProgress progress) {
}
