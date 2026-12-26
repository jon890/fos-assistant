package com.bifos.assistant.mcp.registry.domain;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 이 칸들이나 묶음들 가운데 꼭 하나만 받는 인자 record 다. 모델이 받는 스키마의 {@code oneOf} 와 인자 검사가 함께 읽는다. 칸은 모두 {@code @Nullable} 이어야 한다. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolOneOf {
    /** 모델이 보내는 칸 이름이다. */
    String[] value() default {};


    /** 함께 주는 칸의 묶음이다. 한 묶음의 칸을 모두 주고 다른 묶음의 칸은 하나도 주지 않아야 한다. {@link #value} 와 함께 쓰지 않는다. */
    Group[] groups() default {};


    @interface Group {
        String[] value();
    }
}
