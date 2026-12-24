package com.bifos.assistant.chat.turn.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 일 카드에서 사람의 답을 기다리는 질문 카드 하나다. 맡은 에이전트가 쓴 글이라 지시에 넣을 때 감싼다.
 *
 * @param workId 그 질문이 든 일 번호
 * @param askId 질문 번호. 물은 실행 번호다
 * @param lineName 그 하위 작업 줄의 이름
 * @param agentName 물은 에이전트 이름
 * @param askedAt 질문을 올린 시각
 */
public record WaitingAsk(Long workId, Long askId, String lineName, String agentName, Instant askedAt, List<Question> questions) {

    public WaitingAsk {
        questions = List.copyOf(questions);
    }


    /** 질문 하나의 이름표, 묻는 문장, 선택지 이름이다. 이름표는 없을 수 있고 선택지가 없으면 직접 쓰는 질문이다. */
    public record Question(String header, String text, List<String> options) {

        public Question {
            options = List.copyOf(options);
        }


        /** 대기 질문 구역의 한 줄이다. 비서가 사용자의 말을 선택지에 맞추도록 선택지를 함께 적는다. */
        public String line() {
            String title = header == null || header.isBlank() ? text : header + ": " + text;
            return options.isEmpty() ? title : title + " (선택지: " + String.join(" / ", options) + ")";
        }
    }
}
