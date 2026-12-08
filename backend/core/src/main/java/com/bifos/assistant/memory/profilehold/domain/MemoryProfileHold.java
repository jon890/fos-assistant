package com.bifos.assistant.memory.profilehold.domain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 기억 하나를 사용자 프로필 칸별 조각으로 나눈 결과(가림)다. 모양과 뜻은 {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」 와
 * 「가린 글로 읽기(PR2)」 가 갖는다.
 *
 * <p>조각을 차례대로 이으면 나눌 때의 원문이다. 칸이 없는({@code field == null}) 조각이 나머지 조각이고, 실행에는 나머지 조각만 간다. 칸 키는
 * {@code memory.userprofile} 의 다섯 키({@code name}, {@code tone}, {@code place}, {@code dates}, {@code work})이고, {@code memory} 가
 * {@code memory.userprofile} 을 부르지 않으려고 글로 둔다.
 *
 * @param revision 나눌 때의 기억 revision. 기억의 지금 값과 다르면 낡은 가림이다
 * @param segments 조각. {@code unsplit} 이면 비어 있다
 * @param title 칸 구절을 뺀 뒤의 제목. {@code unsplit} 이면 null
 * @param summary 칸 구절을 뺀 뒤의 요약. 없으면 null
 * @param resolved 가림이 낡은 동안 확인이나 고침으로 지우기로 정해진 칸. 다시 나누기가 적용한다
 * @param unsplit 세 번 나누지 못해 기억 전체를 실행에서 빼는 가림이다
 */
public record MemoryProfileHold(int revision, List<Segment> segments, String title, String summary, List<String> resolved, boolean unsplit) {

    public MemoryProfileHold {
        segments = segments == null ? List.of() : List.copyOf(segments);
        resolved = resolved == null ? List.of() : List.copyOf(resolved);
    }


    /** 나눈 가림이다. */
    public static MemoryProfileHold split(int revision, List<Segment> segments, String title, String summary) {
        return new MemoryProfileHold(revision, segments, title, summary, List.of(), false);
    }


    /** 세 번 나누지 못한 기억의 가림이다. 기억 전체를 실행에서 뺀다. */
    public static MemoryProfileHold unsplitAt(int revision) {
        return new MemoryProfileHold(revision, List.of(), null, null, List.of(), true);
    }


    /** 나눈 뒤 기억이 바뀌었는가. */
    public boolean stale(int currentRevision) {
        return revision != currentRevision;
    }


    /** 가린 칸의 키다. 조각 차례대로다. */
    public Set<String> heldFields() {
        return segments.stream().map(Segment::field).filter(field -> field != null)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }


    /** 실행에 가는 본문이다. 나머지 조각을 차례대로 이은 글이다. */
    public String visibleText() {
        return segments.stream().filter(segment -> segment.field() == null).map(Segment::text).collect(Collectors.joining());
    }


    /** 그 칸 조각을 이은 글이다. 비서가 고친 글 뒤에 다시 붙인다. */
    public List<String> quotesOf(String field) {
        return segments.stream().filter(segment -> field.equals(segment.field())).map(Segment::text).toList();
    }


    /** 가린 칸 조각을 모두 차례대로 낸다. */
    public List<Segment> heldSegments() {
        return segments.stream().filter(segment -> segment.field() != null).toList();
    }


    /** 나머지 조각에 공백과 문장 부호 밖의 글자가 없다. 기억 전체가 칸 내용이다. {@code unsplit} 도 참이다. */
    public boolean whole() {
        return unsplit || !meaningful(visibleText());
    }


    /** 그 칸 조각을 뺀 새 가림이다. 칸 조각은 지워지고 나머지는 그대로다. */
    public MemoryProfileHold withoutField(String field, int newRevision) {
        List<Segment> kept = segments.stream().filter(segment -> !field.equals(segment.field())).toList();
        List<String> keptResolved = resolved.stream().filter(key -> !key.equals(field)).toList();
        return new MemoryProfileHold(newRevision, kept, title, summary, keptResolved, false);
    }


    /** 그 칸 조각을 나머지 조각으로 바꾼 새 가림이다. 가리지 않게 된 칸이다. */
    public MemoryProfileHold releasing(String field) {
        List<Segment> next = segments.stream()
            .map(segment -> field.equals(segment.field()) ? new Segment(null, segment.text()) : segment)
            .toList();
        return new MemoryProfileHold(revision, next, title, summary, resolved, unsplit);
    }


    /** 가림이 낡은 동안 지우기로 정한 칸을 더한 새 가림이다. */
    public MemoryProfileHold withResolved(String field) {
        if (resolved.contains(field)) {
            return this;
        }
        List<String> next = new ArrayList<>(resolved);
        next.add(field);
        return new MemoryProfileHold(revision, segments, title, summary, next, unsplit);
    }


    /** 공백과 문장 부호 밖의 글자가 있는가. */
    public static boolean meaningful(String text) {
        return text != null && text.codePoints().anyMatch(Character::isLetterOrDigit);
    }


    /**
     * 조각 하나다.
     *
     * @param field 칸 키. 나머지 조각이면 null
     * @param text 본문에서 그대로 자른 글
     */
    public record Segment(String field, String text) {

        public Segment {
            text = text == null ? "" : text;
        }
    }
}
