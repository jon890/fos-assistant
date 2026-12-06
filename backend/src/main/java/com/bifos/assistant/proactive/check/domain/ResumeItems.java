package com.bifos.assistant.proactive.check.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * 아침 브리핑이 답 맨 앞에 짚은 멈춘 일이다({@code proactive_check.resume_items}, resume-yesterday 설계 "짚은 일 기록").
 *
 * <p>번호와 열쇠, 시각만 담고 사용자 글(이름, 질문)은 담지 않는다. 이름은 암호화한 답 글의 결과 블록에 있다. 답을 남긴 브리핑만 적으므로
 * 실패하거나 멈춘 날의 일은 다음 날 다시 짚힌다. 엔티티 저장이 덮지 않게 {@code ProactiveCheckRepository.recordResumeItems} 로만
 * 적는다.
 *
 * @param version 형식 버전. 지금은 {@link #VERSION} 이다
 * @param items 답의 항목 순서다
 */
public record ResumeItems(int version, List<Item> items) {

    public static final int VERSION = 1;


    public ResumeItems {
        items = List.copyOf(items);
    }


    /**
     * 짚은 일 하나다.
     *
     * @param id 답의 결과 블록 항목 {@code resume} 속성 값({@code r1} 부터)
     * @param stops 그 일의 멈춤 열쇠({@code action:<공개 번호>}, {@code ask:<메시지 번호>}, {@code question:<물은 실행 번호>})
     * @param lead 대표 멈춤의 열쇠. 가장 이른 멈춤이다
     * @param conversationId 대표 멈춤의 대화
     * @param work 일 열쇠({@code answer:<실행 번호>}, {@code task:<번호>}, {@code work:<번호>})
     * @param stoppedAt 대표 멈춤이 멈춘 때
     * @param resumedAt 이어 하기로 다시 시킨 때. 대기 글을 취소하거나 넣기 전에 실패하면 비운다
     * @param released 이어 하려고 닫거나 그만둔 멈춤의 열쇠. 다시 누르면 그만둔 일로 세지 않고 다시 시킬 멈춤으로 센다
     */
    public record Item(String id, List<String> stops, String lead, Long conversationId, String work, Instant stoppedAt,
        Instant resumedAt, List<String> released) {

        public Item {
            stops = List.copyOf(stops);
            released = released == null ? List.of() : List.copyOf(released);
        }


        /** 다시 시킨 때와, 이번에 닫거나 그만둔 멈춤을 더한 값이다. */
        public Item resumed(Instant at, Collection<String> closed) {
            Set<String> all = new LinkedHashSet<>(released);
            all.addAll(closed);
            return new Item(id, stops, lead, conversationId, work, stoppedAt, at, List.copyOf(all));
        }


        /** 다시 시킨 때를 비운 값이다. 닫거나 그만둔 멈춤은 남긴다. */
        public Item cleared() {
            return new Item(id, stops, lead, conversationId, work, stoppedAt, null, released);
        }
    }


    public static ResumeItems of(List<Item> items) {
        return new ResumeItems(VERSION, items);
    }


    /** 그 번호의 항목만 바꾼 새 값이다. 그 번호가 없으면 그대로다. */
    public ResumeItems withItem(String id, UnaryOperator<Item> change) {
        return new ResumeItems(version, items.stream().map(item -> item.id().equals(id) ? change.apply(item) : item).toList());
    }


    /** 그 번호의 항목이다. */
    public Optional<Item> item(String id) {
        return items.stream().filter(item -> item.id().equals(id)).findFirst();
    }


    /** 모든 항목의 멈춤 열쇠다. */
    public Set<String> keys() {
        Set<String> keys = new LinkedHashSet<>();
        items.forEach(item -> keys.addAll(item.stops()));
        return keys;
    }
}
