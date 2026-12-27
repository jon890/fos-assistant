package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.domain.ToolInstructions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolSchema;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;

/** 도구 하나에 만들어 둔 정의와 인자 검사를 묶은 것이다. */
final class BoundTool<A extends Record> {
    private static final String INSTRUCTIONS = "mcp/tools/";
    /** 채우지 않은 자리다. 예: {@code {statusWaitMax}} */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z][A-Za-z0-9_]*}");

    private final McpTool<A> tool;
    /** 설명을 DB 로 옮긴 도구의 선언이다. 아직 파일에 있으면 null 이다. */
    private final @Nullable InstructionDeclaration declaration;
    /** 마지막으로 만든 정의다. */
    private volatile @Nullable Built last;


    /** 정의와 그것을 만든 재료다. */
    private record Built(ToolVariant variant, InstructionSet instructions, McpToolDefinition definition) {
    }


    /**
     * 파일에 있는 설명과 스키마를 확인한다. DB 로 옮긴 설명은 서버가 뜰 때 지시문 한 벌과 함께 확인한다.
     *
     * @throws IllegalStateException 인자 record, 요지나 지시문이 맞지 않을 때. 서버가 시작하지 않는다
     */
    BoundTool(McpTool<A> tool) {
        this.tool = tool;
        this.declaration = ToolInstructions.of(tool.name()).orElse(null);
        ToolVariant current = tool.variant();
        if (declaration == null) {
            fileDescription(current);
        }
        schema(current);
    }


    /** 부를 수 있는 조건이다. 글을 읽지 않는다. */
    Set<McpToolRule> rules() {
        return tool.rules();
    }


    /** 지금 설정과 그 판의 글로 만든 정의다. 둘 다 그대로면 다시 만들지 않는다. */
    McpToolDefinition definition(InstructionSet instructions) {
        ToolVariant current = tool.variant();
        Built built = last;
        if (built == null || built.instructions() != instructions || !built.variant().equals(current)) {
            String description = declaration == null ? fileDescription(current) : storedDescription(current, declaration, instructions);
            built = new Built(current, instructions, new McpToolDefinition(tool.name(), tool.order(), description, schema(current), tool.rules()));
            last = built;
        }
        return built.definition();
    }


    private String storedDescription(ToolVariant current, InstructionDeclaration declared, InstructionSet instructions) {
        if (current.lead() != null || !current.instructions().isEmpty() || !current.fills().isEmpty()) {
            throw new IllegalStateException("DB 로 옮긴 도구 설명은 설정에 따라 바꾸지 못한다: " + tool.name());
        }
        return instructions.lead(declared) + " " + oneLine(instructions.body(declared));
    }


    private String fileDescription(ToolVariant current) {
        String lead = current.lead() == null ? tool.lead() : current.lead();
        if (lead == null || lead.isBlank()) {
            throw new IllegalStateException("도구의 영어 요지가 비었다: " + tool.name());
        }
        List<String> files = current.instructions().isEmpty() ? List.of(tool.name().wire()) : current.instructions();
        return lead + " " + files.stream().map(file -> instructionOf(file, current.fills())).collect(Collectors.joining(" "));
    }


    private ToolSchema schema(ToolVariant current) {
        return current.schema() == null ? ToolArguments.schemaOf(tool.arguments(), tool.name().wire()) : ToolArguments.schemaFile(current.schema());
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
    private static String oneLine(String text) {
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.joining(" ")).replace("\\n", "\n");
    }


    private static String instructionOf(String name, List<ToolVariant.Fill> fills) {
        ClassPathResource file = new ClassPathResource(INSTRUCTIONS + name + ".md");
        String text;
        try {
            text = oneLine(file.getContentAsString(StandardCharsets.UTF_8));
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
