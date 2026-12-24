package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.ToolObservation;
import java.util.List;

/**
 * 평가 대화의 답과 실행 트리에서 끝난 도구다. 여러 기대 항목과 답변 품질 판정이 함께 본다.
 *
 * @param answers 글이 있는 답 모두. 루트 실행 차례이고 위임 결과를 전하는 자동 turn 의 답도 든다
 * @param lastTurnAnswers 그 가운데 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 루트 실행의 답
 * @param tools 실행 트리 전체의 끝난 도구 사건. 이름은 Hermes 쪽 이름 그대로다
 * @param lastTurnTools 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 실행 트리의 끝난 도구 사건
 * @param afterActionTools 마지막 차례 동작 뒤에 끝난 도구 사건. 동작이 없었으면 비어 있다
 * @param knowledgeRefs 읽은 작업 지식의 참조({@code playbook:<사이트>#<절>}). 절 목록은 본문을 읽은 참조에서 뺀다
 * @param guideVerdicts 문항의 모든 트리에서 화면 도구를 쓴 실행마다의 브라우저 공통 요령 판정 이름
 */
public record EvalObservation(
    List<String> answers,
    List<String> lastTurnAnswers,
    List<ToolObservation> tools,
    List<ToolObservation> lastTurnTools,
    List<ToolObservation> afterActionTools,
    List<String> knowledgeRefs,
    List<String> guideVerdicts) {

    public EvalObservation {
        answers = List.copyOf(answers);
        lastTurnAnswers = List.copyOf(lastTurnAnswers);
        tools = List.copyOf(tools);
        lastTurnTools = List.copyOf(lastTurnTools);
        afterActionTools = List.copyOf(afterActionTools);
        knowledgeRefs = List.copyOf(knowledgeRefs);
        guideVerdicts = List.copyOf(guideVerdicts);
    }


    /** 마지막 답 글이다. 답이 없으면 빈 글이다. */
    public String answer() {
        return answers.isEmpty() ? "" : answers.getLast();
    }
}
