package com.bifos.assistant.mcp.registry.domain;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 도구 인자 record 의 칸 하나에 다는 이름과 한도다. 모델이 받는 스키마와 인자 검사가 함께 읽는다.
 *
 * <p>필수가 아닌 칸은 {@code org.jspecify.annotations.Nullable} 을 붙인다. 그 칸의 {@code null} 은 주지 않은 것으로 본다. 글은 앞뒤 공백을 떼고 길이를 센다.
 */
@Target(ElementType.RECORD_COMPONENT)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolField {
    /** 모델이 읽는 칸 설명이다. 비우면 스키마에 넣지 않는다. */
    String value() default "";


    /** 모델이 보내는 칸 이름이다. 비우면 record 의 칸 이름을 쓴다. */
    String name() default "";


    /** 글의 가장 짧은 길이다. 글의 목록이면 항목마다 본다. 0 이면 스키마에 넣지 않는다. */
    int minLength() default 0;


    /** 글의 가장 긴 길이다. 글의 목록이면 항목마다 본다. 0 이면 한도가 없다. */
    int maxLength() default 0;


    /** 정수의 가장 작은 값이다. 기본값이면 한도가 없고 스키마에 넣지 않는다. */
    long min() default Long.MIN_VALUE;


    /** 정수의 가장 큰 값이다. 기본값이면 한도가 없고 스키마에 넣지 않는다. */
    long max() default Long.MAX_VALUE;


    /** 글이나 UUID 전체가 맞아야 하는 정규식이다. 앞뒤 공백을 떼기 전의 글로 본다. 비우면 보지 않고 스키마에 넣지 않는다. */
    String pattern() default "";


    /**
     * {@code JsonNode} 칸의 JSON Schema 파일 이름이다. {@code resources/mcp/schemas/<이름>.json} 을 스키마에 그대로 넣는다. 본문을 읽고 검사하는 클래스가 따로
     * 있는 칸에만 쓴다. 등록부는 칸이 있는지만 본다.
     */
    String schema() default "";


    /** 필수가 아닌 칸이 받은 {@code null} 을 다루는 법이다. */
    Nulls nulls() default Nulls.ABSENT;


    /** 목록의 가장 적은 개수다. 0 이면 한도가 없다. */
    int minItems() default 0;


    /** 목록의 가장 많은 개수다. 0 이면 한도가 없다. */
    int maxItems() default 0;


    /** 목록에 같은 값을 두 번 적으면 인자 오류로 볼까. */
    boolean uniqueItems() default false;


    /**
     * 주지 않았을 때 쓸 값이다. JSON 으로 적고 스키마의 {@code default} 에도 나온다. {@code @Nullable} 이 아닌 칸을 필수가 아니게 만든다. {@code null} 을 주면 인자
     * 오류다. 비우면 기본값이 없다.
     */
    String defaults() default "";


    /** 스키마에 알리지 않고 받기만 할까. 옛 도구 정의를 기억하는 모델이 보내도 인자 오류로 보지 않을 옛 칸에 쓴다. 필수가 아닌 칸에만 쓴다. */
    boolean hidden() default false;


    /** enum 칸의 글자를 대소문자를 가리지 않고 받을까. 스키마에는 enum 의 글자만 나온다. */
    boolean ignoreCase() default false;


    /** 빈 글을 주지 않은 것으로 볼까. 아니면 빈 글은 인자 오류다. 필수가 아닌 칸에만 쓴다. */
    boolean blankAsAbsent() default false;


    /**
     * 모델에게 알리는 값 목록이다. 다른 값은 도구가 결과로 거절하므로 {@link #asGiven} 과 함께 쓴다. 다른 값이 인자 오류여도 되면 enum 칸을 쓴다.
     */
    String[] values() default {};


    /**
     * 글을 다듬거나 길이를 세지 않고 받은 그대로 도구에 넘길까. 빈 글과 한도 밖의 글을 도구가 제 까닭으로 거절하거나 버릴 때 쓴다. 한도와 {@link #values} 는
     * 스키마에만 나온다.
     */
    boolean asGiven() default false;


    /** 소문자로 적은 UUID 만 받는 {@link #pattern} 이다. */
    String LOWER_UUID = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";


    enum Nulls {
        /** 주지 않은 것으로 본다. 스키마에는 알리지 않는다. */
        ABSENT,
        /** 주지 않은 것으로 보고 스키마의 타입에도 {@code null} 을 적는다. */
        SHOWN,
        /** 인자 오류다. */
        REJECTED
    }
}
