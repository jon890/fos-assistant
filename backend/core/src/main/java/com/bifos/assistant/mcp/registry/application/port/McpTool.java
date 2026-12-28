package com.bifos.assistant.mcp.registry.application.port;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Set;

/**
 * 비서가 부르는 도구 하나다. 구현한 Spring bean 을 등록부가 생성자로 모두 받는다(ADR-20261225 / mcp-tool-registry).
 *
 * <p>도구를 더할 때는 {@link McpToolName} 에 값을 하나 더하고 이 인터페이스를 구현한 클래스 하나를 둔다. 한국어 설명과
 * 영어 요지는 DB 가 원본이고 {@code ToolInstructions} 가 선언한다. 여러 도구가 함께 쓰는 처리는 도구 클래스가 아니라 따로 둔 서비스가 갖는다.
 *
 * @param <A> 인자 record. 인자가 없으면 {@code NoArguments} 다
 */
public interface McpTool<A extends Record> {

    /** 비서가 부르는 이름이다. 도구마다 하나다. */
    McpToolName name();


    /** 모델이 받는 목록의 자리다. 작은 것이 먼저이고 같으면 이름순이다. */
    int order();


    /** 부를 수 있는 조건이다. 없으면 도구 자체의 권한만 따른다. */
    default Set<McpToolRule> rules() {
        return Set.of();
    }


    /** 인자 record 다. 등록부가 이것으로 입력 스키마를 만들고 받은 인자를 검사한다. */
    Class<A> arguments();


    /** 지금 설정에서 달라지는 정의다. 등록부는 목록을 낼 때마다 묻고, 같은 값을 돌려주면 앞서 만든 정의를 다시 쓴다. */
    default ToolVariant variant() {
        return ToolVariant.FIXED;
    }


    /** @param arguments 등록부가 검사하고 읽은 인자 */
    McpToolResult call(McpCaller caller, A arguments);
}
