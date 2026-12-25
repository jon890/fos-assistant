package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 조건 지켜보기의 확인 한 번에 넣는 재료다(docs/features/proactive/condition-watch/design.md 의 「확인 실행」). {@code task} 가 모아 넘긴다.
 *
 * @param title 지켜보는 일의 이름
 * @param instruction 볼 곳, 조건, 등록할 때 본 상태, 조건이 맞으면 하려는 일을 적은 지시문
 * @param last 마지막으로 끝까지 본 확인. 처음이면 null
 * @param notified 마지막으로 알린 확인. 알린 적이 없으면 null
 * @param blocked 사이트가 막아 멈춘 그 사용자의 다른 지켜보기
 */
public record WatchContext(String title, String instruction, Past last, Past notified, List<Blocked> blocked) {

    public WatchContext {
        blocked = List.copyOf(blocked);
    }


    /** @param text 그때 본 상태나 알린 글. 저장한 글을 풀지 못했으면 null */
    public record Past(Instant at, String text) {
    }

    /** @param state 막힌 때 본 상태와 까닭. 풀지 못했으면 null */
    public record Blocked(String title, String state) {
    }
}
