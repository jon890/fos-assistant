package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import java.time.Instant;
import java.util.List;

/**
 * 일 카드와 하위 작업 줄 안의 질문 카드 하나다(docs/features/agent/delegated-ask/design.md 의 「카드 응답」).
 *
 * @param askId 물은 실행 번호. 답 API 의 주소에 쓴다
 * @param agent 물은 에이전트. 손자의 질문이면 줄의 맡은 에이전트와 달라 화면이 이름표로 보인다
 * @param closedReason 닫힘일 때만 있다
 * @param answers 답한 뒤의 답. 그 밖은 null
 */
public record WorkAskView(
    Long askId,
    AgentLabel agent,
    List<AskContent.Question> questions,
    AskState state,
    AskClosedReason closedReason,
    List<List<String>> answers,
    Instant askedAt) {

    public WorkAskView {
        questions = List.copyOf(questions);
        answers = answers == null ? null : answers.stream().map(List::copyOf).toList();
    }
}
