package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

/** 도구 하나에 만들어 둔 정의와 인자 검사를 묶은 것이다. */
final class BoundTool<A extends Record> {
    private static final String INSTRUCTIONS = "mcp/tools/";
    /** 채우지 않은 자리다. 예: {@code {statusWaitMax}} */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z][A-Za-z0-9_]*}");

    private final McpTool<A> tool;
    private final Map<ToolVariant, McpToolDefinition> definitions = new ConcurrentHashMap<>();


    /** @throws IllegalStateException 인자 record, 요지나 지시문이 맞지 않을 때. 서버가 시작하지 않는다 */
    BoundTool(McpTool<A> tool) {
        if (tool.lead().isBlank()) {
            throw new IllegalStateException("도구의 영어 요지가 비었다: " + tool.name());
        }
        this.tool = tool;
        definition();
    }


    /** 지금 설정의 정의다. 같은 설정이면 다시 만들지 않는다. */
    McpToolDefinition definition() {
        return definitions.computeIfAbsent(tool.variant(), this::build);
    }


    private McpToolDefinition build(ToolVariant current) {
        String lead = current.lead() == null ? tool.lead() : current.lead();
        List<String> files = current.instructions().isEmpty() ? List.of(tool.name().wire()) : current.instructions();
        String instruction = files.stream().map(file -> instructionOf(file, current.fills())).collect(Collectors.joining(" "));
        return new McpToolDefinition(tool.name(), tool.order(), lead + " " + instruction,
            current.schema() == null ? ToolArguments.schemaOf(tool.arguments(), tool.name().wire()) : ToolArguments.schemaFile(current.schema()), tool.rules());
    }


    /** @throws McpArgumentsRejected 인자를 받지 않을 때 */
    McpToolResult call(McpCaller caller, JsonNode received) {
        return tool.call(caller, read(received));
    }


    private A read(JsonNode received) {
        if (tool.arguments() != NoArguments.class) {
            return ToolArguments.read(tool.arguments(), received);
        }
        if (!received.isEmpty()) {
            throw new McpArgumentsRejected();
        }
        return tool.arguments().cast(NoArguments.NONE);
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
