package com.bifos.assistant.orchestration.subtask.domain;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.HashMap;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 차례 대기 줄의 시작 순서다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
 *
 * <p>다시 줄 선 줄({@code resumed_at} 이 있음)이 먼저이고 그 안에서는 다시 줄 선 순서다. 그다음은 처음 줄 선 순서, 같으면 번호 순이다. 사람이
 * 손댄 일이나 바빠서 밀린 일을 오래 기다리게 하지 않는다(스펙 DECISION14). 그만두기가 함께 그만둘 뒤 줄도 여기서 고른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SubtaskOrder {

    public static <T> Comparator<T> of(Function<T, Instant> resumedAt, Function<T, Instant> queuedAt, Function<T, Long> id) {
        return Comparator.comparing(resumedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
            .thenComparing(queuedAt)
            .thenComparing(id);
    }


    /** 그 줄과, {@code depends_on} 을 따라 그 뒤에 이어지는 같은 일의 줄이다. 줄 그만두기가 함께 그만둔다(설계 「그만두기」). */
    public static Set<Long> withDependents(List<DelegatedSubtask> rows, Long subtaskId) {
        Set<Long> found = new LinkedHashSet<>();
        Deque<Long> next = new ArrayDeque<>(List.of(subtaskId));
        while (!next.isEmpty()) {
            Long id = next.poll();
            if (found.add(id)) {
                rows.stream().filter(row -> row.dependsOn().contains(id)).map(DelegatedSubtask::id).forEach(next::add);
            }
        }
        return found;
    }


    /** 앞뒤 관계(줄 이름에서 먼저 끝나야 하는 줄 이름들)에 순환이 있는가. 비서가 넘긴 목록과 그 일의 줄을 함께 본다. */
    public static boolean hasCycle(Map<String, List<String>> edges) {
        Map<String, Integer> state = new HashMap<>();
        for (String node : edges.keySet()) {
            if (cycleFrom(node, edges, state)) {
                return true;
            }
        }
        return false;
    }


    /** 깊이 우선으로 돌며 지금 길 위의 줄을 다시 만나면 순환이다. 1 은 길 위, 2 는 다 본 줄이다. */
    private static boolean cycleFrom(String node, Map<String, List<String>> edges, Map<String, Integer> state) {
        Integer seen = state.get(node);
        if (seen != null) {
            return seen == 1;
        }
        state.put(node, 1);
        for (String next : edges.getOrDefault(node, List.of())) {
            if (cycleFrom(next, edges, state)) {
                return true;
            }
        }
        state.put(node, 2);
        return false;
    }
}
