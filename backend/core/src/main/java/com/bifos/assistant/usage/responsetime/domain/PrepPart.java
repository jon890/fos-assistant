package com.bifos.assistant.usage.responsetime.domain;

/**
 * 질문을 보낸 때부터 Hermes 에 제출하기까지의 준비 시간을 겹치지 않게 나눈 칸이다(응답 시간 추이 스펙 DECISION31).
 *
 * <p>{@link #key} 는 {@code response_prep_json} 의 칸 이름이다. 그 밖({@code other})은 전체에서 나머지를 뺀 값이라 여기 없다.
 */
public enum PrepPart {

    /** 앞 turn 이 대화 자리를 놓기를 기다린 시간. */
    WAIT("wait"),
    /** 하루 첫 메시지에서 앞 대화를 요약한 시간. 요약하지 않은 turn 은 0 이다. */
    SUMMARY("summary"),
    /** 질문 저장. */
    SAVE("save"),
    /** 입력과 지침 조립. 기억 검색은 뺀다. */
    CONTEXT("context"),
    /** 기억 검색. */
    MEMORY("memory"),
    /** 모델 단계 정하기. */
    TIER("tier");


    private final String key;


    PrepPart(String key) {
        this.key = key;
    }


    public String key() {
        return key;
    }
}
