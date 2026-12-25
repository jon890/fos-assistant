package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import java.util.stream.Collectors;
import java.util.Arrays;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;

/** 작업 지식 쓰기의 인자다. 남기는 것마다 함께 줄 칸이 달라 인자 전체를 받는다. overlay 의 줄마다의 한도는 까닭을 알려 거절하므로 저장이 본다. */
@ToolBody("task_knowledge_write")
public record TaskKnowledgeWriteArguments(JsonNode body) {
    /** 사이트 이름과 주제 칸의 길이 상한이다. 평가 묶음의 준비 검사도 이 값을 쓴다. */
    public static final int SELECTOR_MAX = 512;
    /** 구역 이름 칸의 길이 상한이다. */
    public static final int SECTION_MAX = 32;
    /** 구역 이름의 모양이다. 평가 묶음의 준비 검사도 이 값을 쓴다. */
    public static final Pattern SECTION = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /** 제안에 화면에서 직접 확인하지 않은 내용이 들어 있는지를 비서가 알리는 칸이다. */
    private static final String UNVERIFIED = "includes_unverified";
    private static final Set<String> WRITE_FIELDS = Set.of("site", "topic", "section", "title", "content", "overlay", "proposal", UNVERIFIED,
        "item_id", "expected_revision");
    private static final Set<String> LINE_FIELDS = Set.of("kind", "mode", "about", "text");
    private static final Set<String> KINDS = Arrays.stream(OverlayKind.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    private static final Set<String> MODES = Arrays.stream(OverlayMode.values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    /** 걸린 줄과 까닭을 알려 줄 수 있게 인자 검사는 정한 상한보다 넉넉히 받는다. */
    private static final int LINES_ACCEPTED = 50;
    private static final int LINE_TEXT_ACCEPTED = 2000;


    /** @throws McpArgumentsRejected 함께 줄 수 없는 칸이 있거나 칸의 모양이 틀렸을 때 */
    public TaskKnowledgeWriteArguments {
        if (!accepts(body)) {
            throw new McpArgumentsRejected();
        }
    }


    public TaskKnowledgeWrite write() {
        if (body.has("item_id")) {
            return new TaskKnowledgeWrite.Revision(body.get("item_id").longValue(), body.get("expected_revision").intValue(), body.get("content").stringValue().strip());
        }
        if (body.has("topic")) {
            return new TaskKnowledgeWrite.Topic(body.get("topic").stringValue(), body.get("title").stringValue().strip(), body.get("content").stringValue().strip());
        }
        return new TaskKnowledgeWrite.Site(body.get("site").stringValue(), body.get("section").stringValue(), body.has("overlay") ? lines() : null,
            body.has("proposal") ? body.get("proposal").stringValue() : null, body.has(UNVERIFIED) ? body.get(UNVERIFIED).booleanValue() : null,
            body.has("expected_revision") ? body.get("expected_revision").intValue() : null);
    }


    private List<TaskOverlay.Line> lines() {
        return body.get("overlay").valueStream()
            .map(line -> new TaskOverlay.Line(OverlayKind.valueOf(line.get("kind").stringValue()), OverlayMode.valueOf(line.get("mode").stringValue()),
                line.get("about").stringValue(), line.get("text").stringValue()))
            .toList();
    }


    private static boolean accepts(JsonNode args) {
        if (!args.isObject() || args.properties().stream().anyMatch(entry -> !WRITE_FIELDS.contains(entry.getKey()))) {
            return false;
        }
        if (args.has("item_id")) {
            JsonNode id = args.path("item_id");
            return args.size() == 3 && id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0
                && positiveInt(args.path("expected_revision")) && validText(args.path("content"), TaskKnowledge.CONTENT_MAX);
        }
        if (args.has("topic")) {
            return args.size() == 3 && validText(args.path("topic"), SELECTOR_MAX) && validText(args.path("title"), TaskKnowledge.TITLE_MAX)
                && validText(args.path("content"), TaskKnowledge.CONTENT_MAX);
        }
        return !args.has("title") && !args.has("content")
            && validText(args.path("site"), SELECTOR_MAX)
            && validText(args.path("section"), SECTION_MAX) && SECTION.matcher(args.path("section").asString()).matches()
            && (args.has("overlay") || args.has("proposal"))
            && (!args.has("overlay") || acceptsLines(args.path("overlay")))
            && (!args.has("proposal") || validText(args.path("proposal"), TaskKnowledge.CONTENT_MAX))
            && (!args.has(UNVERIFIED) || args.has("proposal") && args.path(UNVERIFIED).isBoolean())
            && (!args.has("expected_revision") || args.has("overlay") && positiveInt(args.path("expected_revision")));
    }


    private static boolean acceptsLines(JsonNode lines) {
        return lines.isArray() && lines.size() <= LINES_ACCEPTED && StreamSupport.stream(lines.spliterator(), false)
            .allMatch(line -> line.isObject() && line.size() == LINE_FIELDS.size() && LINE_FIELDS.stream().allMatch(line::has)
                && KINDS.contains(line.path("kind").asString("")) && MODES.contains(line.path("mode").asString(""))
                && validText(line.path("about"), LINE_TEXT_ACCEPTED) && validText(line.path("text"), LINE_TEXT_ACCEPTED));
    }


    private static boolean positiveInt(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() > 0;
    }


    private static boolean validText(JsonNode value, int max) {
        return value.isString() && !value.asString().isBlank() && value.asString().length() <= max;
    }


    /** 받은 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "TaskKnowledgeWriteArguments[]";
    }
}
