package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@link McpTool} 을 구현한 bean 을 모두 받아 정의와 호출을 묶는다(ADR-20261225 / mcp-tool-registry).
 *
 * <p>아직 옮기지 않은 {@link McpToolBean} 의 도구는 모든 bean 이 만들어진 뒤에 훑어 더한다. 모두 옮기면 훑는 부분을 지운다.
 */
@Component
public class McpToolRegistry implements SmartInitializingSingleton {
    private final ListableBeanFactory beans;
    private final InstructionSets instructions;
    private Map<McpToolName, BoundTool<?>> tools;


    /** @throws IllegalStateException 이름이 겹치거나 정의가 맞지 않을 때. 서버가 시작하지 않는다 */
    public McpToolRegistry(List<McpTool<?>> tools, ListableBeanFactory beans, InstructionSets instructions) {
        this.beans = beans;
        this.instructions = instructions;
        this.tools = joined(Map.of(), tools);
    }


    @Override
    public void afterSingletonsInstantiated() {
        tools = joined(tools, beans.getBeansWithAnnotation(McpToolBean.class).values().stream().flatMap(bean -> AnnotatedTool.of(bean).stream()).toList());
    }


    private static Map<McpToolName, BoundTool<?>> joined(Map<McpToolName, BoundTool<?>> before, List<? extends McpTool<?>> added) {
        Map<McpToolName, BoundTool<?>> found = new EnumMap<>(McpToolName.class);
        found.putAll(before);
        for (McpTool<?> tool : added) {
            if (found.put(tool.name(), new BoundTool<>(tool)) != null) {
                throw new IllegalStateException("도구 이름이 겹친다: " + tool.name().wire());
            }
        }
        return Map.copyOf(found);
    }


    /** 지금 판의 글로 만든, 모델이 받는 도구와 순서다. {@link McpToolRule#OFF} 인 도구는 뺀다. */
    public List<McpToolDefinition> definitions() {
        InstructionSet current = instructions.current();
        return tools.values().stream().map(tool -> tool.definition(current)).filter(McpToolRegistry::given)
            .sorted(Comparator.comparingInt(McpToolDefinition::order).thenComparing(tool -> tool.name().wire())).toList();
    }


    /** 이름이 없거나 {@link McpToolRule#OFF} 이면 빈 값이다. */
    public Optional<McpToolDefinition> find(McpToolName name) {
        return Optional.ofNullable(tools.get(name)).map(tool -> tool.definition(instructions.current())).filter(McpToolRegistry::given);
    }


    /**
     * 그 도구를 부를 수 있는 조건이다. 이름이 없거나 {@link McpToolRule#OFF} 이면 빈 값이다.
     *
     * <p>지시문을 읽지 않는다. DB 를 읽지 못해 도구가 실패했을 때도 그 실패를 비서에게 알리는 데 쓴다.
     */
    public Optional<Set<McpToolRule>> rulesOf(McpToolName name) {
        return Optional.ofNullable(tools.get(name)).map(BoundTool::rules).filter(rules -> !rules.contains(McpToolRule.OFF));
    }


    private static boolean given(McpToolDefinition tool) {
        return !tool.rules().contains(McpToolRule.OFF);
    }


    /**
     * 등록한 도구를 부른다. 도구가 던진 예외는 그대로 나온다.
     *
     * @param arguments {@code _fos_ctx} 를 뗀 인자
     * @throws McpArgumentsRejected 인자를 받지 않을 때
     */
    public McpToolResult call(McpToolName name, McpCaller caller, JsonNode arguments) {
        return tools.get(name).call(caller, arguments);
    }
}
