package com.bifos.assistant.memory.domain;

import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

/**
 * 문서 하나에 붙은 종류들이다({@code docs/features/memory/career-doc-types/design.md} 의 「종류 목록」). 준 순서와 상관없이 {@link MemoryKind} 의 순서로 겹치지 않게 갖는다.
 */
public record MemoryKinds(List<MemoryKind> values) {

    public static final MemoryKinds NONE = new MemoryKinds(List.of());


    public MemoryKinds {
        values = values.stream().distinct().sorted().toList();
    }


    /** 두 목록의 종류를 모두 갖는다. */
    public MemoryKinds with(MemoryKinds other) {
        return new MemoryKinds(Stream.concat(values.stream(), other.values.stream()).toList());
    }


    public boolean overlaps(MemoryKinds other) {
        return values.stream().anyMatch(other.values::contains);
    }


    public boolean isEmpty() {
        return values.isEmpty();
    }


    public List<String> keys() {
        return values.stream().map(MemoryKind::key).toList();
    }


    /** 모르는 key 는 버린다. 저장된 값을 읽을 때 쓴다. */
    public static MemoryKinds ofKnownKeys(Collection<String> keys) {
        return new MemoryKinds(keys.stream().flatMap(key -> MemoryKind.ofKey(key).stream()).toList());
    }


    /** 종류는 그 사람이 무슨 문서를 가졌는지를 드러내므로 로그에 key 를 남기지 않고 개수만 낸다. */
    @Override
    public String toString() {
        return "MemoryKinds[count=" + values.size() + "]";
    }
}
