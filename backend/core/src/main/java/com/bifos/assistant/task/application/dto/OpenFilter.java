package com.bifos.assistant.task.application.dto;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 맡길 일 탭이 하다 만 일을 모을 때 바깥에서 주는 빼고 넣을 멈춤이다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」).
 *
 * @param hidden 빼는 멈춤 열쇠. 탭에서 숨기거나 다시 시킨 것과 브리핑에서 다시 시킨 것이다. 한 일의 열쇠가 모두 빠지면 그 일이 빠진다
 * @param released 다시 넣을 멈춤 열쇠와 놓은 시각. 다시 시키려고 닫았지만 다시 시키지 못한 넘기기다. 닫혔어도 멈춤으로 넣되, 놓은 뒤 같은 일에 새 판정 줄이
 * 생겼으면 넣지 않는다
 */
public record OpenFilter(Set<String> hidden, Map<String, Instant> released) {

    public OpenFilter {
        hidden = Set.copyOf(hidden);
        released = Map.copyOf(released);
    }
}
