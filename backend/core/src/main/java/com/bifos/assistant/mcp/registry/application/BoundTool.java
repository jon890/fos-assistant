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
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** 도구 하나에 만들어 둔 정의와 인자 검사를 묶은 것이다. */
final class BoundTool<A extends Record> {
    private final McpTool<A> tool;
    private final InstructionDeclaration declaration;
    /** 마지막으로 만든 정의다. */
    private volatile @Nullable Built last;


    /** 정의와 그것을 만든 재료다. */
    private record Built(ToolVariant variant, InstructionSet instructions, McpToolDefinition definition) {
    }


    /**
     * 인자 스키마와 설명에 넣을 값이 선언과 맞는지 본다. 글은 서버가 뜰 때 지시문 한 벌과 함께 확인한다.
     *
     * @throws IllegalStateException 인자 record 나 지시문 선언이 맞지 않을 때. 서버가 시작하지 않는다
     */
    BoundTool(McpTool<A> tool) {
        this.tool = tool;
        this.declaration = ToolInstructions.of(tool.name())
            .orElseThrow(() -> new IllegalStateException("도구 설명의 선언이 없다: " + tool.name()));
        ToolVariant current = tool.variant();
        storedSlots(current);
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
            String description = storedDescription(current, instructions);
            built = new Built(current, instructions, new McpToolDefinition(tool.name(), tool.order(), description, schema(current), tool.rules()));
            last = built;
        }
        return built.definition();
    }


    private String storedDescription(ToolVariant current, InstructionSet instructions) {
        storedSlots(current);
        Map<String, String> values = new HashMap<>();
        current.fills().forEach(fill -> values.put(fill.name(), fill.value()));
        // 함께 쓰는 글을 먼저 채운다. 도구의 글에 넣은 뒤에는 그 안의 자리를 다시 읽지 않는다
        Map<String, String> sharedTexts = new HashMap<>();
        current.shared().forEach(shared -> sharedTexts.put(shared.name(), shared.declaration().fill(instructions.body(shared.declaration()), values)));
        values.putAll(sharedTexts);
        String lead = current.leadPart() == null ? instructions.lead(declaration) : oneLine(instructions.part(declaration, current.leadPart(), values));
        String text = current.parts().isEmpty()
            ? declaration.fill(instructions.body(declaration), values)
            : current.parts().stream().map(part -> instructions.part(declaration, part, values)).collect(Collectors.joining("\n"));
        return lead + " " + oneLine(text);
    }


    /**
     * 도구가 주는 값이 도구의 글과 함께 쓰는 글의 자리와 꼭 맞는지, 고른 문장이 선언에 있는지 본다.
     *
     * @throws IllegalStateException 남거나 모자란 값이 있거나 고른 문장이 선언과 어긋날 때
     */
    private void storedSlots(ToolVariant current) {
        Set<String> given = Stream.concat(current.fills().stream().map(ToolVariant.Fill::name), current.shared().stream().map(ToolVariant.Shared::name))
            .collect(Collectors.toSet());
        Set<String> needed = Stream.concat(Stream.of(declaration), current.shared().stream().map(ToolVariant.Shared::declaration))
            .flatMap(text -> text.slots().stream()).collect(Collectors.toSet());
        if (!given.equals(needed)) {
            throw new IllegalStateException("도구 설명의 자리와 넣을 값이 다르다: " + tool.name() + " 자리 " + new TreeSet<>(needed) + " 값 " + new TreeSet<>(given));
        }
        Stream<String> chosen = Stream.concat(current.parts().stream(), Stream.ofNullable(current.leadPart()));
        if (current.parts().isEmpty() != declaration.parts().isEmpty() || !chosen.allMatch(declaration.parts()::contains)) {
            throw new IllegalStateException("도구 설명에서 고른 문장이 선언과 다르다: " + tool.name() + " 고른 문장 " + current.parts() + " 선언 "
                + new TreeSet<>(declaration.parts()));
        }
    }


    private ToolSchema schema(ToolVariant current) {
        return current.schema() == null ? ToolArguments.schemaOf(tool.arguments(), tool.name().wire()) : ToolArguments.schemaFile(current.schema());
    }


    /** @throws McpArgumentsRejected 인자를 받지 않을 때 */
    McpToolResult call(McpCaller caller, JsonNode received) {
        return tool.call(caller, ToolArguments.read(tool.arguments(), received));
    }


    /** 한 문장마다 줄을 바꿔 적은 지시문을 빈칸 하나로 이어 한 줄로 만든다. 모델에게 줄바꿈으로 보일 곳은 글자 {@code \n} 으로 적는다. */
    private static String oneLine(String text) {
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.joining(" ")).replace("\\n", "\n");
    }
}
