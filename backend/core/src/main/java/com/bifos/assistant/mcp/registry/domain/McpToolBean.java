package com.bifos.assistant.mcp.registry.domain;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.stereotype.Component;

/** {@link McpToolMethod} 메서드를 가진 Spring bean 이다. 등록부는 이 표시가 있는 bean 만 훑는다. */
@Component
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface McpToolBean {
}
