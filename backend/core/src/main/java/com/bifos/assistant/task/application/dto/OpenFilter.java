package com.bifos.assistant.task.application.dto;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 보드 대기 카드의 이어 하기와 비서 제안 입력이 하다 만 일을 모을 때 바깥에서 주는 빼고 넣을 멈춤이다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」).
 *
 * @param hidden 빼는 멈춤 열쇠. 이어 하기로 다시 시킨 것과 브리핑에서 다시 시킨 것이다. 한 일의 열쇠가 모두 빠지면 그 일이 빠진다
 * @param released 다시 넣을 멈춤 열쇠와 놓은 시각. 다시 시키려고 닫았지만 다시 시키지 못한 넘기기다. 닫혔어도 멈춤으로 넣되, 놓은 뒤 같은 일에 새 판정 줄이
 * 생겼으면 넣지 않는다
 * @param boardKeys 남길 일의 멈춤 열쇠. 비어 있지 않으면 이 열쇠가 하나라도 든 일만 남기고, 그 뒤에 건수 상한으로 자른다. 보드 대기 항목과 이어 하기가 고른
 * 일이 상관없는 옛 일에 밀려 잘리지 않게 한다(같은 설계의 「보드 대기 카드의 이어 하기(PR7)」). 다시 보기의 {@code wanted} 와 달리 멈춤이 아닌 줄을 넣지 않는다
 */
public record OpenFilter(Set<String> hidden, Map<String, Instant> released, Set<String> boardKeys) {

    public OpenFilter {
        hidden = Set.copyOf(hidden);
        released = Map.copyOf(released);
        boardKeys = Set.copyOf(boardKeys);
    }


    /** 남길 일을 고르지 않는 조건이다. */
    public OpenFilter(Set<String> hidden, Map<String, Instant> released) {
        this(hidden, released, Set.of());
    }
}
