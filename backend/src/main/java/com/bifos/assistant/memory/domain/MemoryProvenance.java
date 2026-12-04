package com.bifos.assistant.memory.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 문서를 어디서 알았는지의 표시다(ADR-20261204 / memory-auto-save). 바깥 글을 읽은 대화나 사람의 질문 없는 실행에서 저장하거나 고친 문서에 붙는다.
 * 실행에는 넣지 않고 {@code /memory} 에만 보인다. 칸의 뜻은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「출처 표시」 가 갖는다.
 *
 * @param marks 표시. 종류와 대화가 같은 표시는 하나이고, 종류마다 최근 대화 {@link #PER_KIND_MAX} 개까지다
 */
public record MemoryProvenance(List<Mark> marks) {

    /** 종류마다 남기는 대화 수의 상한이다. */
    public static final int PER_KIND_MAX = 5;
    public static final MemoryProvenance NONE = new MemoryProvenance(List.of());


    public MemoryProvenance {
        marks = marks == null ? List.of() : List.copyOf(marks);
    }


    /** 표시의 종류다. */
    public enum Kind {
        /** 그 대화가 메일이나 웹 같은 바깥 글을 읽었거나, 사람의 질문 없는 실행의 결과가 대화에 섞였다. */
        EXTERNAL,
        /** 저장한 실행 자신이 사람이 보낸 turn 의 루트가 아니다(맡긴 실행, 예약 작업 turn, 결과 전달 turn). */
        UNATTENDED,
        /** 하루 정리가 쓰거나 고쳤다. */
        CLEANUP
    }

    /**
     * 표시 하나다.
     *
     * @param conversationId 그 실행의 대화 번호. 대화 밖 실행이면 null
     * @param executionId 그 실행 번호
     * @param at 표시를 남긴 때
     */
    public record Mark(Kind kind, Long conversationId, Long executionId, Instant at) {
        public Mark {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(at, "at");
        }
    }


    public boolean isEmpty() {
        return marks.isEmpty();
    }


    /** 표시를 더한다. 종류와 대화가 같으면 늦은 쪽 하나만 두고, 종류마다 늦은 순으로 {@link #PER_KIND_MAX} 개까지 둔다. */
    public MemoryProvenance with(List<Mark> added) {
        if (added == null || added.isEmpty()) {
            return this;
        }
        Map<String, Mark> latest = new LinkedHashMap<>();
        List<Mark> all = new ArrayList<>(marks);
        all.addAll(added);
        for (Mark mark : all) {
            latest.merge(mark.kind() + ":" + mark.conversationId(), mark, (left, right) -> right.at().isAfter(left.at()) ? right : left);
        }
        Map<Kind, Integer> counts = new LinkedHashMap<>();
        List<Mark> kept = new ArrayList<>();
        latest.values().stream()
            .sorted(Comparator.comparing(Mark::at).reversed())
            .forEach(mark -> {
                if (counts.merge(mark.kind(), 1, Integer::sum) <= PER_KIND_MAX) {
                    kept.add(mark);
                }
            });
        kept.sort(Comparator.comparing(Mark::at));
        return new MemoryProvenance(kept);
    }
}
