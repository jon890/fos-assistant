package com.bifos.assistant.connector.handoff.presentation;

import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 맡은 실행의 질문 카드에 답하는 경로의 요청과 응답이다(docs/features/agent/delegated-ask/design.md 의 「답하기」). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DelegatedAskDtos {

    /**
     * 질문 카드의 답이다.
     *
     * @param answers 질문마다 고른 선택지 이름이나 직접 입력한 글.
     * @param selectedOptionIndexes 질문마다 실제로 고른 선택지의 번호. 직접 입력만 했으면 생략한다
     */
    public record AskAnswerRequest(List<List<String>> answers, List<List<Integer>> selectedOptionIndexes) {
    }

    /** 답한 뒤의 그 질문 상태다. 화면은 카드 조회로 카드를 다시 읽는다. */
    public record AskAnswerResponse(Long askId, AskState state, List<List<String>> answers) {

        static AskAnswerResponse from(DelegatedAskView view) {
            return new AskAnswerResponse(view.askId(), view.state(), view.answers());
        }
    }
}
