package com.bifos.assistant.chat.turn.application.dto;

import java.util.List;

/**
 * 일 카드에서 사람의 답을 기다리는 질문 카드 하나다. 맡은 에이전트가 쓴 글이라 지시에 넣을 때 감싼다.
 *
 * @param workId 그 질문이 든 일 번호
 * @param lineName 그 하위 작업 줄의 이름
 * @param agentName 물은 에이전트 이름
 */
public record WaitingAsk(Long workId, String lineName, String agentName, List<Question> questions) {

    public WaitingAsk {
        questions = List.copyOf(questions);
    }


    /** 질문 하나의 이름표와 묻는 문장이다. 이름표는 없을 수 있다. */
    public record Question(String header, String text) {
    }
}
