package com.bifos.assistant.mcp.registry.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.domain.McpToolRule;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 옛 방식으로 등록하는 도구 하나다. {@link McpToolBean} 의 public 메서드에 붙인다. 새 도구는 {@code McpTool} 인터페이스를 구현한다.
 *
 * <p>메서드는 {@code McpCaller} 와, 인자가 있으면 인자 record 하나를 받고 {@code McpToolResult} 를 돌려준다. 설명은 DB 의 지시문이 갖는다. 어긋나면 서버가 시작하지 않는다(ADR-20261225 / mcp-tool-registry).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface McpToolMethod {
    /** 비서가 부르는 이름이다. 새 도구는 이 enum 에 값을 하나 더한다. */
    McpToolName name();


    /** 모델이 받는 목록의 자리다. 작은 것이 먼저이고 같으면 이름순이다. */
    int order();


    /** 부를 수 있는 조건이다. 없으면 도구 자체의 권한만 따른다. */
    McpToolRule[] rules() default {};
}
