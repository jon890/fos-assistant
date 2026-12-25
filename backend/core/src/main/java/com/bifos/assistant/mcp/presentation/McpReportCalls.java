package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.mcp.tool.report.application.McpReportTool;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.orchestration.domain.SubtaskReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_report} 의 인자 모양을 확인하고 {@link McpReportTool} 로 넘긴다. 모르는 키나 틀린 타입은 JSON-RPC 인자 오류다. 값의 뜻(모르는
 * {@code state}, 칸 수)은 도구 결과의 거절로 답한다.
 */
@Component
@RequiredArgsConstructor
public class McpReportCalls {

    /** 받는 칸 수의 겉 상한이다. 보고의 상한(12개)을 넘는 목록은 도구가 "칸을 묶어" 로 거절하도록 여기서는 넉넉히 받는다. */
    private static final int FIELDS_PARSE_MAX = 50;
    private static final Set<String> REPORT_FIELDS = Set.of("kind", "basis", "summary", "fields", "next_action", "view", "steps", "achieved", "site_blocked",
        "connection_not_needed");
    private static final Set<String> FIELD_FIELDS = Set.of("name", "before", "after", "state", "wait_label", "sensitive", "stage");
    private static final Set<String> ACTION_FIELDS = Set.of("label", "url");
    private static final Set<String> VIEW_FIELDS = Set.of("site", "url");
    private final McpReportTool tool;


    Map<String, Object> report(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode steps = arguments.get("steps");
        JsonNode achieved = arguments.get("achieved");
        JsonNode siteBlocked = arguments.get("site_blocked");
        JsonNode connectionNotNeeded = arguments.get("connection_not_needed");
        if (!REPORT_FIELDS.containsAll(arguments.propertyNames()) || !McpRpc.text(arguments, "summary")
            || !optionalText(arguments, "kind") || !optionalText(arguments, "basis")
            || achieved != null && !achieved.isNull() && !achieved.isBoolean()
            || siteBlocked != null && !siteBlocked.isNull() && !siteBlocked.isBoolean()
            || connectionNotNeeded != null && !connectionNotNeeded.isNull() && !connectionNotNeeded.isBoolean()
            || steps != null && !steps.isNull() && !steps.isBoolean()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        Optional<List<SubtaskReport.Field>> fields = fieldsOf(arguments.get("fields"));
        Optional<Optional<SubtaskReport.Link>> nextAction = linkOf(arguments.get("next_action"), ACTION_FIELDS, "label");
        Optional<Optional<SubtaskReport.Link>> view = linkOf(arguments.get("view"), VIEW_FIELDS, "site");
        if (fields.isEmpty() || nextAction.isEmpty() || view.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tool.report(caller, new SubtaskReport(textOrNull(arguments, "kind"), textOrNull(arguments, "basis"),
            arguments.get("summary").asString(), fields.get(), nextAction.get().orElse(null), view.get().orElse(null), null, null,
            steps != null && steps.asBoolean(false), achieved == null || achieved.isNull() ? null : achieved.asBoolean(),
            siteBlocked != null && siteBlocked.asBoolean(false)),
            connectionNotNeeded != null && connectionNotNeeded.asBoolean(false)));
    }


    /** 칸 목록이다. 없으면 빈 목록, 틀린 모양이면 비어 있다. */
    private static Optional<List<SubtaskReport.Field>> fieldsOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return Optional.of(List.of());
        }
        if (!node.isArray() || node.size() > FIELDS_PARSE_MAX) {
            return Optional.empty();
        }
        List<SubtaskReport.Field> fields = new ArrayList<>();
        for (JsonNode item : node) {
            JsonNode sensitive = item.get("sensitive");
            if (!item.isObject() || !FIELD_FIELDS.containsAll(item.propertyNames()) || !McpRpc.text(item, "name")
                || !McpRpc.text(item, "state") || !optionalText(item, "before") || !optionalText(item, "after")
                || !optionalText(item, "wait_label") || !optionalText(item, "stage")
                || sensitive != null && !sensitive.isNull() && !sensitive.isBoolean()) {
                return Optional.empty();
            }
            fields.add(new SubtaskReport.Field(item.get("name").asString(), textOrNull(item, "before"), textOrNull(item, "after"),
                item.get("state").asString(), textOrNull(item, "wait_label"), sensitive != null && sensitive.asBoolean(false),
                textOrNull(item, "stage")));
        }
        return Optional.of(fields);
    }


    /** 단추 하나다. 없으면 안의 값이 비고, 틀린 모양이면 바깥이 비어 있다. */
    private static Optional<Optional<SubtaskReport.Link>> linkOf(JsonNode node, Set<String> keys, String labelKey) {
        if (node == null || node.isNull()) {
            return Optional.of(Optional.empty());
        }
        if (!node.isObject() || !keys.containsAll(node.propertyNames()) || !McpRpc.text(node, labelKey) || !McpRpc.text(node, "url")) {
            return Optional.empty();
        }
        return Optional.of(Optional.of(new SubtaskReport.Link(node.get(labelKey).asString(), node.get("url").asString())));
    }


    private static boolean optionalText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || value.isString();
    }


    private static String textOrNull(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }
}
