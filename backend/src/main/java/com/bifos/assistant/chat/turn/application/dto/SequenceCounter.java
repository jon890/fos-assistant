package com.bifos.assistant.chat.turn.application.dto;

/** 실행 하나 안에서 사건 순서를 1부터 센다. 스트림 스레드와 막힌 도구 줄을 넣는 판정 스레드가 모두 그 turn 을 잠근 채 부른다. */
public final class SequenceCounter {
    private int next = 1;


    public int peek() {
        return next;
    }


    public void advance() {
        next++;
    }
}
