package com.bifos.assistant.quality.expect.domain;

import java.lang.reflect.Type;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import tools.jackson.core.type.TypeReference;

/**
 * 묶음 파일의 {@code expect} 에 적는 칸 하나의 이름과 값의 모양이다. 칸의 목록과 뜻은 {@link ExpectKeys} 가 갖는다.
 *
 * @param <T> 읽은 값의 타입
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ExpectKey<T> {

    private final String name;
    /** JSON 값을 읽을 타입이다. */
    private final Type type;
    /** 칸을 적지 않은 것과 같은 값이다. */
    private final T none;
    /** 바깥에서 바꾸지 못하는 값으로 옮긴다. */
    private final UnaryOperator<T> copy;
    /** 값 안의 자리({@code {otherAgentName}} 등)를 채운다. */
    private final BiFunction<T, UnaryOperator<String>, T> fill;


    /** 글 목록이다. 항목마다 자리를 쓸 수 있다. */
    static ExpectKey<List<String>> texts(String name) {
        return new ExpectKey<>(name, new TypeReference<List<String>>() {
        }.getType(), List.of(), List::copyOf, (values, slot) -> values.stream().map(slot).toList());
    }


    /** 자리를 쓸 수 있는 글 하나다. */
    static ExpectKey<String> sentence(String name) {
        return new ExpectKey<>(name, String.class, null, UnaryOperator.identity(), (value, slot) -> slot.apply(value));
    }


    /** 정한 이름 가운데 하나를 적는 글이다. 자리를 채우지 않는다. */
    static ExpectKey<String> word(String name) {
        return value(name, String.class, null, UnaryOperator.identity());
    }


    /** 참이면 보고 거짓이면 보지 않는 칸이다. */
    static ExpectKey<Boolean> flag(String name) {
        return value(name, Boolean.class, false, UnaryOperator.identity());
    }


    /** 자리를 채우지 않는 값이다. */
    static <T> ExpectKey<T> value(String name, Type type, T none, UnaryOperator<T> copy) {
        return new ExpectKey<>(name, type, none, copy, (value, slot) -> value);
    }


    @Override
    public String toString() {
        return name;
    }
}
