package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import java.time.Instant;
import java.util.List;

/**
 * 카드에 보일 질문 하나다(docs/features/agent/delegated-ask/design.md 의 「카드 응답」).
 *
 * @param askId 물은 실행 번호
 * @param subtaskId 물은 실행이 속한 하위 작업
 * @param agentId 물은 에이전트. 손자의 질문이면 줄의 맡은 에이전트와 다르다
 * @param closedReason 닫힘일 때만 있다
 * @param answers 답한 뒤의 답. 그 밖은 null
 */
public record DelegatedAskView(
    Long askId,
    Long subtaskId,
    Long agentId,
    List<AskContent.Question> questions,
    AskState state,
    AskClosedReason closedReason,
    List<List<String>> answers,
    Instant askedAt) {

    public DelegatedAskView {
        questions = List.copyOf(questions);
        answers = answers == null ? null : answers.stream().map(List::copyOf).toList();
    }


    public boolean open() {
        return state == AskState.OPEN;
    }
}
