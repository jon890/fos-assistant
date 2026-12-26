package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@link McpTool} 을 붙인 메서드를 서버가 시작할 때 모아 정의와 호출을 묶는다(ADR-20261225 / mcp-tool-registry).
 *
 * <p>도구가 쓰는 서비스와 순환하지 않게 생성자로 받지 않고 모든 bean 이 만들어진 뒤에 훑는다. 정의가 하나라도 맞지 않으면 예외로 시작을 멈춘다.
 */
@Component
@RequiredArgsConstructor
public class McpToolRegistry implements SmartInitializingSingleton {
    private final ListableBeanFactory beans;
    private Map<McpToolName, BoundTool> tools = Map.of();


    @Override
    public void afterSingletonsInstantiated() {
        Map<McpToolName, BoundTool> found = new EnumMap<>(McpToolName.class);
        for (Object bean : beans.getBeansWithAnnotation(McpToolBean.class).values()) {
            Map<Method, McpTool> methods = MethodIntrospector.selectMethods(AopUtils.getTargetClass(bean),
                (MethodIntrospector.MetadataLookup<McpTool>)method -> AnnotatedElementUtils.findMergedAnnotation(method, McpTool.class));
            methods.forEach((method, tool) -> {
                if (found.put(tool.name(), BoundTool.of(bean, method, tool)) != null) {
                    throw new IllegalStateException("도구 이름이 겹친다: " + tool.name().wire());
                }
            });
        }
        tools = Map.copyOf(found);
    }


    /** 모델이 받는 도구와 순서다. {@link McpToolRule#OFF} 인 도구는 뺀다. */
    public List<McpToolDefinition> definitions() {
        return tools.values().stream().map(BoundTool::definition).filter(McpToolRegistry::given)
            .sorted(Comparator.comparingInt(McpToolDefinition::order).thenComparing(tool -> tool.name().wire())).toList();
    }


    /** 이름이 없거나 {@link McpToolRule#OFF} 이면 빈 값이다. */
    public Optional<McpToolDefinition> find(McpToolName name) {
        return Optional.ofNullable(tools.get(name)).map(BoundTool::definition).filter(McpToolRegistry::given);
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
