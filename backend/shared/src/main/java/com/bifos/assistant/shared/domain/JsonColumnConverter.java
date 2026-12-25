package com.bifos.assistant.shared.domain;

import jakarta.persistence.AttributeConverter;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 글을 담은 문자열 칸과 타입을 왕복시키는 변환기의 공통 바탕이다. 칸마다 {@link #read} 를 채우고, 쓰는 모양이 다르면 {@link #write} 를 바꾼다.
 *
 * <p>Hibernate 는 칸의 값을 이 변환기로 한 번 왕복시켜 떠 두고 {@code equals} 로 바뀌었는지 본다. 그래서 값은 같은 내용이면 같아야 하고, 읽은 값을
 * 다시 쓰고 읽어도 같아야 한다.
 *
 * <p>변환기는 암호문을 풀지 않는다. 예외와 로그에 칸의 글을 싣지 않는다.
 *
 * @param <T> 엔티티가 갖는 값의 타입
 */
public abstract class JsonColumnConverter<T> implements AttributeConverter<T, String> {

    /** 모르는 칸은 넘긴다. */
    protected static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public final String convertToDatabaseColumn(T value) {
        return value == null ? null : write(value);
    }


    @Override
    public final T convertToEntityAttribute(String column) {
        return column == null ? absent() : read(column);
    }


    /** 저장할 글이다. {@code NULL} 로 둘 값이면 null 을 돌려준다. */
    protected String write(T value) {
        return JSON.writeValueAsString(value);
    }


    /** 저장된 글을 읽는다. 읽지 못할 때 실패할지 기본값을 쓸지는 칸이 정한다. */
    protected abstract T read(String column);


    /** 칸이 {@code NULL} 일 때의 값이다. */
    protected T absent() {
        return null;
    }
}
