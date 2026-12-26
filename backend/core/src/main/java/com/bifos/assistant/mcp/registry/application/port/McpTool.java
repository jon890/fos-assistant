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
 * <p>도구를 더할 때는 {@link McpToolName} 에 값을 하나 더하고 이 인터페이스를 구현한 클래스 하나를 둔다. 긴 한국어 설명은
 * {@code resources/mcp/tools/<도구 이름>.md} 에 적는다. 어긋나면 서버가 시작하지 않는다. 여러 도구가 함께 쓰는 처리는 도구 클래스가 아니라 따로 둔 서비스가 갖는다.
 *
 * @param <A> 인자 record. 인자가 없으면 {@code NoArguments} 다
 */
public interface McpTool<A extends Record> {

    /** 비서가 부르는 이름이다. 도구마다 하나다. */
    McpToolName name();


    /** 모델이 받는 목록의 자리다. 작은 것이 먼저이고 같으면 이름순이다. */
    int order();


    /**
     * 설명 첫 문장이 되는 영어 요지다. Hermes 의 도구 검색은 영어 낱말만 색인하고 매 실행 목록에는 설명의 첫 문장만 들어가서, 무엇을 하는지와 언제 부르는지를 80자
     * 이하의 영어 한 문장으로 적는다. 서비스 이름과 사이트 이름은 넣지 않는다.
     */
    String lead();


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
