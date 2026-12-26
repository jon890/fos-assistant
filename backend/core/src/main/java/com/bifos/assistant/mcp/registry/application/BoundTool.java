package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.UndeclaredThrowableException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

/** 도구 메서드 하나에 정의와 호출을 묶은 것이다. */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class BoundTool {
    private static final String INSTRUCTIONS = "mcp/tools/";
    /** 채우지 않은 자리다. 예: {@code {statusWaitMax}} */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z][A-Za-z0-9_]*}");

    private final Object bean;
    private final Method method;
    /** 인자가 없는 도구면 null 이다. */
    private final Class<?> arguments;
    private final McpToolMethod tool;
    /** 설정에 따라 정의가 달라지지 않으면 늘 같은 값을 준다. */
    private final Supplier<ToolVariant> variant;
    private final Map<ToolVariant, McpToolDefinition> definitions = new ConcurrentHashMap<>();


    /**
     * @param method 대상 클래스의 메서드. 호출은 {@code bean} 의 프록시를 거친다
     * @throws IllegalStateException 메서드의 모양, 인자 record, 요지나 지시문이 맞지 않을 때. 서버가 시작하지 않는다
     */
    static BoundTool of(Object bean, Method method, McpToolMethod tool) {
        Class<?>[] parameters = method.getParameterTypes();
        boolean shaped = Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
            && method.getReturnType() == McpToolResult.class
            && (parameters.length == 1 || parameters.length == 2 && parameters[1].isRecord())
            && parameters[0] == McpCaller.class;
        if (!shaped) {
            throw new IllegalStateException("도구 메서드는 public 이고 McpCaller 와 인자 record 하나까지 받아 McpToolResult 를 돌려준다: " + method);
        }
        if (tool.lead().isBlank()) {
            throw new IllegalStateException("도구의 영어 요지가 비었다: " + method);
        }
        Class<?> arguments = parameters.length == 2 ? parameters[1] : null;
        ToolVariant fixed = ToolVariant.builder().build();
        BoundTool bound = new BoundTool(bean, AopUtils.selectInvocableMethod(method, bean.getClass()), arguments, tool,
            bean instanceof VariableTools variable ? () -> variable.variantOf(tool.name()) : () -> fixed);
        bound.definition();
        return bound;
    }


    /** 지금 설정의 정의다. 같은 설정이면 다시 만들지 않는다. */
    McpToolDefinition definition() {
        return definitions.computeIfAbsent(variant.get(), this::build);
    }


    private McpToolDefinition build(ToolVariant current) {
        String lead = current.lead() == null ? tool.lead() : current.lead();
        List<String> files = current.instructions().isEmpty() ? List.of(tool.name().wire()) : current.instructions();
        String instruction = files.stream().map(file -> instructionOf(file, current.fills())).collect(Collectors.joining(" "));
        return new McpToolDefinition(tool.name(), tool.order(), lead + " " + instruction,
            current.schema() == null ? ToolArguments.schemaOf(arguments, tool.name().wire()) : ToolArguments.schemaFile(current.schema()), Set.of(tool.rules()));
    }


    /** @throws McpArgumentsRejected 인자를 받지 않을 때 */
    McpToolResult call(McpCaller caller, JsonNode received) {
        if (arguments == null && !received.isEmpty()) {
            throw new McpArgumentsRejected();
        }
        try {
            return (McpToolResult)(arguments == null ? method.invoke(bean, caller) : method.invoke(bean, caller, ToolArguments.read(arguments, received)));
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof Error error) {
                throw error;
            }
            throw ex.getCause() instanceof RuntimeException cause ? cause : new UndeclaredThrowableException(ex.getCause());
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("도구 메서드를 부르지 못했다: " + tool.name().wire(), ex);
        }
    }


    /** 한 문장마다 줄을 바꿔 적은 지시문을 빈칸 하나로 이어 한 줄로 만든다. 모델에게 줄바꿈으로 보일 곳은 글자 {@code \n} 으로 적는다. */
    private static String instructionOf(String name, List<ToolVariant.Fill> fills) {
        ClassPathResource file = new ClassPathResource(INSTRUCTIONS + name + ".md");
        String text;
        try {
            text = file.getContentAsString(StandardCharsets.UTF_8).lines().map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.joining(" "))
                .replace("\\n", "\n");
        } catch (IOException ex) {
            throw new IllegalStateException("도구 지시문 파일이 없다: " + file.getPath(), ex);
        }
        if (text.isEmpty()) {
            throw new IllegalStateException("도구 지시문이 비었다: " + file.getPath());
        }
        for (ToolVariant.Fill fill : fills) {
            text = text.replace("{" + fill.name() + "}", fill.value());
        }
        Matcher placeholder = PLACEHOLDER.matcher(text);
        if (placeholder.find()) {
            throw new IllegalStateException("도구 지시문에 채우지 않은 자리 " + placeholder.group() + " 가 남았다: " + file.getPath());
        }
        return text;
    }
}
