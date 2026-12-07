package com.bifos.assistant.context.application.dto;

import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 질문과 관련된 기억 구역을 고른 결과다.
 *
 * <p>구역 글은 지침이 아니라 이번 turn 의 입력 앞에 붙는다. 색인은 질문과 상관없이 번호 순이라 지침이 질문마다 바뀌지 않는다.
 *
 * @param placed 구역에 실은 항목 번호
 * @param section 구역 글. 실은 항목이 없으면 null 이다
 * @param items 구역에 실은 항목. 실은 차례다
 * @param indexOrder 색인에 놓을 항목. 번호 순이다
 * @param indexSelections 점수가 있고 구역에 싣지 않은 색인 항목의 선택 근거. 점수가 없는 항목은 맵에 없다
 */
public record MemorySearchPlacement(
    Set<Long> placed,
    String section,
    List<ContextItem> items,
    List<Memory> indexOrder,
    Map<Long, ContextSelection> indexSelections) {

    public MemorySearchPlacement {
        placed = Set.copyOf(placed);
        items = List.copyOf(items);
        indexOrder = List.copyOf(indexOrder);
        indexSelections = Map.copyOf(indexSelections);
    }


    /** 구역을 싣지 않고 색인을 번호 순으로 둔다. */
    public static MemorySearchPlacement byId(List<Memory> candidates) {
        return new MemorySearchPlacement(Set.of(), null, List.of(), byIdOrder(candidates), Map.of());
    }


    /** 색인에 놓을 번호 순 차례다. */
    public static List<Memory> byIdOrder(List<Memory> candidates) {
        return candidates.stream().sorted(Comparator.comparing(Memory::id)).toList();
    }
}
