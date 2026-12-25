package com.bifos.assistant.mcp.registry.domain;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 인자 전체를 {@code JsonNode} 칸 하나로 받는 인자 record 다. 칸을 빼는 것과 {@code null} 을 주는 것의 뜻이 달라 칸마다 타입을 줄 수 없는 도구에만 쓴다.
 *
 * <p>등록부는 인자가 객체인지만 본다. 나머지 모양은 record 의 생성자가 보고 {@link McpArgumentsRejected} 로 거절한다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ToolBody {
    /** 인자 전체의 JSON Schema 파일 이름이다. {@code resources/mcp/schemas/<이름>.json} 을 스키마로 그대로 쓴다. */
    String value();
}
