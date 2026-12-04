package com.bifos.assistant.orchestration.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 차례 대기 줄의 시작 순서다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
 *
 * <p>다시 줄 선 줄({@code resumed_at} 이 있음)이 먼저이고 그 안에서는 다시 줄 선 순서다. 그다음은 처음 줄 선 순서, 같으면 번호 순이다. 사람이
 * 손댄 일이나 바빠서 밀린 일을 오래 기다리게 하지 않는다(스펙 DECISION14).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SubtaskOrder {

    public static <T> Comparator<T> of(Function<T, Instant> resumedAt, Function<T, Instant> queuedAt, Function<T, Long> id) {
        return Comparator.comparing(resumedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
            .thenComparing(queuedAt)
            .thenComparing(id);
    }
}
