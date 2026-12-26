package com.bifos.assistant.quality.expect.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 문항 하나에 적은 기대다. 적은 칸의 값만 갖는다. 칸의 뜻은 {@link ExpectKeys}, 검사와 판정은 칸마다의 {@link ExpectItem} 이 갖는다.
 */
@EqualsAndHashCode
@JsonDeserialize(using = EvalExpectReader.class)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalExpect {

    /** 아무것도 적지 않은 기대다. */
    public static final EvalExpect NONE = new EvalExpect(Map.of());

    private final Map<ExpectKey<?>, Object> values;


    /** 그 칸의 값이다. 적지 않았으면 칸의 빈 값이다. */
    @SuppressWarnings("unchecked")
    public <T> T get(ExpectKey<T> key) {
        // with 만 값을 넣고, 넣을 때 칸과 값의 타입이 같다
        return values.containsKey(key) ? (T)values.get(key) : key.none();
    }


    public boolean has(ExpectKey<?> key) {
        return values.containsKey(key);
    }


    /** 적은 칸의 이름과 값이다. 적은 순서다. */
    public Map<String, Object> byName() {
        Map<String, Object> named = new LinkedHashMap<>();
        values.forEach((key, value) -> named.put(key.name(), value));
        return named;
    }


    /** 그 칸을 이 값으로 적은 기대다. null 이나 칸의 빈 값이면 적지 않은 것과 같다. */
    public <T> EvalExpect with(ExpectKey<T> key, T value) {
        Map<ExpectKey<?>, Object> next = new LinkedHashMap<>(values);
        if (value == null || Objects.equals(value, key.none())) {
            next.remove(key);
        } else {
            next.put(key, key.copy().apply(value));
        }
        return new EvalExpect(Collections.unmodifiableMap(next));
    }


    /** 칸마다 자리를 채운 기대다. */
    public EvalExpect fill(UnaryOperator<String> slot) {
        EvalExpect filled = NONE;
        for (ExpectKey<?> key : values.keySet()) {
            filled = fill(filled, key, slot);
        }
        return filled;
    }


    private <T> EvalExpect fill(EvalExpect filled, ExpectKey<T> key, UnaryOperator<String> slot) {
        return filled.with(key, key.fill().apply(get(key), slot));
    }


    @Override
    public String toString() {
        return values.toString();
    }
}
